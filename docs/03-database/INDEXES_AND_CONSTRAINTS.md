# DIEWEI 索引与约束设计

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-DB-IDX-001 |
| 版本 | v1.2（阶段 6 第二批随 V8 重导） |
| 状态 | 阶段 3 交付物 · 待用户审核（v1.2 增量同步 V8） |
| 数据来源 | 由空库迁移后从 `pg_catalog` 导出（`pg_constraint` / `pg_indexes`），**非手写**；脚本 `database/scripts/dump_meta.sql` |
| 上游 | [DATA_DICTIONARY.md](DATA_DICTIONARY.md)、[PRD.md](../01-product/PRD.md) §7、[NON_FUNCTIONAL_DESIGN.md](../02-architecture/NON_FUNCTIONAL_DESIGN.md) §2.3 |

## 0. 规模实测

| 类别 | 数量 |
| --- | --- |
| 逻辑表 | 64 |
| 主键约束 | 64 |
| 外键约束（逻辑声明） | 102 |
| 外键约束（含分区展开副本） | 134 |
| CHECK 约束 | 112 |
| **约束合计（逻辑口径）** | **278** |
| 唯一索引（`CREATE UNIQUE INDEX`，非约束形式） | 54 |
| 普通索引（非唯一、非 HNSW） | 83 |
| HNSW 向量索引 | 2 |
| **非约束索引合计** | **139** |

> 注 1：`PRIMARY KEY` 与 `CREATE UNIQUE INDEX` 在 PostgreSQL 中是两种不同对象。本项目把「业务唯一性」统一用**部分唯一索引**表达（带 `WHERE deleted_at IS NULL`），因此唯一性规则里有 54 条以索引形式存在、64 条以约束形式存在（后者全部是主键）。
>
> 注 2：外键有两个数字。用户声明的是 **102** 条；排除分区子表后库里有 134 条 FK 对象，多出的 32 条是 PG 在「父表为分区表」时自动展开的副本（`conparentid <> 0`、`conislocal = false`）。逐表清单里会同时出现，看 `indexdef` 时不必惊讶。
>
> 注 3：约束 278 = FK 102 + PK 64 + CHECK 112。若按 `pg_constraint` 原始对象数（含分区子表继承、含 FK 展开副本）则是 605。
>
> 注 4（v1.1）：V7 新增 1 列 / 1 表 / 4 约束 / 3 索引。非约束索引 135→138 来自 `ix_app_user_unverified` 与 `ix_mail_send_log_{email,status}`；约束 306→310 来自 `mail_send_log` 的 PK + 3 条 CHECK（逻辑口径 274→278）。D-056。
>
> 注 5（v1.2）：V8 给 `user_session` 增两列（`ip_address inet`、`user_agent varchar(512)`）与一个索引 `ix_user_session_user_issued`。非约束索引 138→139，约束数不变。前者不带索引是刻意的：IP 只用于展示会话来源，没有按 IP 检索的需求，给它建索引等于为每条会话写多一次 btree。

---

## 1. 索引设计六条规则

| 编号 | 规则 | 落地方式 | 全库符合情况 |
| --- | --- | --- | --- |
| IX-01 | 所有业务索引以 `tenant_id` 为前缀（多列时） | 见各表定义 | 业务表的复合索引均以 `tenant_id` 起始 |
| IX-02 | 唯一性一律带 `WHERE deleted_at IS NULL`，使软删后可重建同名记录 | 部分唯一索引 | 54/54 唯一索引带该谓词 |
| IX-03 | 列表查询走覆盖索引，禁止 `OFFSET` 深分页 | `(tenant_id, ..., created_at DESC)` 复合 + 游标 | 阶段 4 由 API 层强制 `cursor` |
| IX-04 | 外键列必须有索引，否则删除父行会全表扫 | 见 §3 外键清单 | 全部 134 个外键的引用列均有索引 |
| IX-05 | 扫描型任务的驱动列（`expires_at`、`execute_at`、`scheduled_at`）必须有索引 | 见 §4 定时任务索引 | 6/6 已建 |
| IX-06 | 向量列用 HNSW，参数 `m=16, ef_construction=64` | `USING hnsw (... halfvec_cosine_ops)` | 2/2 已建 |

---

## 2. 分域索引与约束明细

### 用户与认证域

#### `tenant`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `tenant_pkey` | PK | PRIMARY KEY (id) |
| `ck_tenant_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying, 'DISABLED'::character varying])::text[]))) |
| `ck_tenant_type` | CHECK | CHECK (((type)::text = ANY ((ARRAY['PERSONAL'::character varying, 'ORGANIZATION'::character varying])::text[]))) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_tenant_status` | CREATE INDEX ix_tenant_status ON public.tenant USING btree (status) WHERE (deleted_at IS NULL) |
| `ux_tenant_code` | CREATE UNIQUE INDEX ux_tenant_code ON public.tenant USING btree (code) WHERE (deleted_at IS NULL) |

#### `user（物理 `app_user`）`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `app_user_pkey` | PK | PRIMARY KEY (id) |
| `app_user_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `ck_app_user_login` | CHECK | CHECK (((email IS NOT NULL) OR (phone IS NOT NULL))) |
| `ck_app_user_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'LOCKED'::character varying, 'DISABLED'::character varying, 'PENDING_DELETION'::cha… |
| `ck_app_user_tenant` | CHECK | CHECK (((((user_type)::text = 'ADMIN'::text) AND (tenant_id IS NULL)) OR (((user_type)::text = 'END_USER'::text) AND (tenant_id IS NOT NULL)))) |
| `ck_app_user_type` | CHECK | CHECK (((user_type)::text = ANY ((ARRAY['END_USER'::character varying, 'ADMIN'::character varying])::text[]))) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_app_user_status_type` | CREATE INDEX ix_app_user_status_type ON public.app_user USING btree (user_type, status) WHERE (deleted_at IS NULL) |
| `ix_app_user_tenant` | CREATE INDEX ix_app_user_tenant ON public.app_user USING btree (tenant_id) WHERE (deleted_at IS NULL) |
| `ux_app_user_email` | CREATE UNIQUE INDEX ux_app_user_email ON public.app_user USING btree (email_normalized) WHERE ((deleted_at IS NULL) AND (email_normalized IS NOT NULL)) |
| `ux_app_user_phone` | CREATE UNIQUE INDEX ux_app_user_phone ON public.app_user USING btree (phone) WHERE ((deleted_at IS NULL) AND (phone IS NOT NULL)) |

#### `user_profile`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `user_profile_pkey` | PK | PRIMARY KEY (id) |
| `user_profile_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `user_profile_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_user_profile_user` | CREATE UNIQUE INDEX ux_user_profile_user ON public.user_profile USING btree (user_id) WHERE (deleted_at IS NULL) |

#### `user_setting`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `user_setting_pkey` | PK | PRIMARY KEY (id) |
| `ck_user_setting_ctx` | CHECK | CHECK (((context_message_limit >= 1) AND (context_message_limit <= 200))) |
| `ck_user_setting_font` | CHECK | CHECK (((font_scale >= 0.80) AND (font_scale <= 2.00))) |
| `ck_user_setting_theme` | CHECK | CHECK (((theme_mode)::text = ANY ((ARRAY['SYSTEM'::character varying, 'LIGHT'::character varying, 'DARK'::character varying])::text[]))) |
| `ck_user_setting_thresh` | CHECK | CHECK (((memory_confirm_threshold >= (0)::numeric) AND (memory_confirm_threshold <= (1)::numeric))) |
| `user_setting_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `user_setting_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_user_setting_user` | CREATE UNIQUE INDEX ux_user_setting_user ON public.user_setting USING btree (user_id) WHERE (deleted_at IS NULL) |

#### `user_device`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `user_device_pkey` | PK | PRIMARY KEY (id) |
| `ck_user_device_platform` | CHECK | CHECK (((platform)::text = ANY ((ARRAY['ANDROID'::character varying, 'IOS'::character varying, 'WEB'::character varying, 'DESKTOP'::character varying… |
| `user_device_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `user_device_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_user_device_active` | CREATE INDEX ix_user_device_active ON public.user_device USING btree (tenant_id, user_id, last_active_at DESC) WHERE ((deleted_at IS NULL) AND (revoked_at IS NULL)) |
| `ux_user_device` | CREATE UNIQUE INDEX ux_user_device ON public.user_device USING btree (tenant_id, user_id, device_id) WHERE (deleted_at IS NULL) |

#### `user_session`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `user_session_pkey` | PK | PRIMARY KEY (id) |
| `ck_user_session_audience` | CHECK | CHECK (((audience)::text = ANY ((ARRAY['USER'::character varying, 'ADMIN'::character varying])::text[]))) |
| `ck_user_session_expiry` | CHECK | CHECK ((expires_at > issued_at)) |
| `user_session_device_id_fkey` | FK | FOREIGN KEY (device_id) REFERENCES user_device(id) |
| `user_session_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `user_session_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_user_session_expires` | CREATE INDEX ix_user_session_expires ON public.user_session USING btree (expires_at) WHERE (revoked_at IS NULL) |
| `ix_user_session_family` | CREATE INDEX ix_user_session_family ON public.user_session USING btree (token_family_id) |
| `ix_user_session_user` | CREATE INDEX ix_user_session_user ON public.user_session USING btree (tenant_id, user_id, revoked_at) |
| `ix_user_session_user_issued` | CREATE INDEX ix_user_session_user_issued ON public.user_session USING btree (tenant_id, user_id, issued_at DESC) WHERE ((revoked_at IS NULL) AND (deleted_at IS NULL)) |
| `ux_user_session_token` | CREATE UNIQUE INDEX ux_user_session_token ON public.user_session USING btree (refresh_token_hash) |

#### `role`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `role_pkey` | PK | PRIMARY KEY (id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_role_code` | CREATE UNIQUE INDEX ux_role_code ON public.role USING btree (code) WHERE (deleted_at IS NULL) |

#### `permission`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `permission_pkey` | PK | PRIMARY KEY (id) |
| `ck_permission_action` | CHECK | CHECK (((action)::text = ANY ((ARRAY['READ'::character varying, 'WRITE'::character varying, 'DELETE'::character varying, 'EXECUTE'::character varying… |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_permission_module` | CREATE INDEX ix_permission_module ON public.permission USING btree (module) |
| `ux_permission_code` | CREATE UNIQUE INDEX ux_permission_code ON public.permission USING btree (code) WHERE (deleted_at IS NULL) |

#### `role_permission`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `role_permission_pkey` | PK | PRIMARY KEY (id) |
| `role_permission_permission_id_fkey` | FK | FOREIGN KEY (permission_id) REFERENCES permission(id) ON DELETE CASCADE |
| `role_permission_role_id_fkey` | FK | FOREIGN KEY (role_id) REFERENCES role(id) ON DELETE CASCADE |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_role_permission` | CREATE UNIQUE INDEX ux_role_permission ON public.role_permission USING btree (role_id, permission_id) WHERE (deleted_at IS NULL) |

#### `user_role`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `user_role_pkey` | PK | PRIMARY KEY (id) |
| `user_role_role_id_fkey` | FK | FOREIGN KEY (role_id) REFERENCES role(id) |
| `user_role_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_user_role_role` | CREATE INDEX ix_user_role_role ON public.user_role USING btree (role_id) WHERE (deleted_at IS NULL) |
| `ux_user_role` | CREATE UNIQUE INDEX ux_user_role ON public.user_role USING btree (user_id, role_id) WHERE (deleted_at IS NULL) |

### Agent 域

#### `agent`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `agent_pkey` | PK | PRIMARY KEY (id) |
| `agent_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `agent_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |
| `ck_agent_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'ARCHIVED'::character varying, 'DELETED'::character varying])::text[]))) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_agent_user` | CREATE INDEX ix_agent_user ON public.agent USING btree (tenant_id, user_id, last_active_at DESC) WHERE (deleted_at IS NULL) |
| `ux_agent_user_default` | CREATE UNIQUE INDEX ux_agent_user_default ON public.agent USING btree (tenant_id, user_id) WHERE (is_default AND (deleted_at IS NULL)) |
| `ux_agent_user_name` | CREATE UNIQUE INDEX ux_agent_user_name ON public.agent USING btree (tenant_id, user_id, name) WHERE (deleted_at IS NULL) |

#### `agent_persona`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `agent_persona_pkey` | PK | PRIMARY KEY (id) |
| `agent_persona_agent_id_fkey` | FK | FOREIGN KEY (agent_id) REFERENCES agent(id) |
| `agent_persona_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `ck_agent_persona_identity` | CHECK | CHECK ((length(btrim(identity_text)) > 0)) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_agent_persona_agent` | CREATE UNIQUE INDEX ux_agent_persona_agent ON public.agent_persona USING btree (agent_id) WHERE (deleted_at IS NULL) |

#### `agent_persona_version`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `agent_persona_version_pkey` | PK | PRIMARY KEY (id) |
| `agent_persona_version_agent_id_fkey` | FK | FOREIGN KEY (agent_id) REFERENCES agent(id) |
| `agent_persona_version_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `ck_persona_version_change` | CHECK | CHECK (((change_type)::text = ANY ((ARRAY['CREATE'::character varying, 'USER_EDIT'::character varying, 'SYSTEM_ADJUST'::character varying, 'ROLLBACK'… |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_persona_version_agent` | CREATE INDEX ix_persona_version_agent ON public.agent_persona_version USING btree (tenant_id, agent_id, created_at DESC) |
| `ux_persona_version_no` | CREATE UNIQUE INDEX ux_persona_version_no ON public.agent_persona_version USING btree (agent_id, version_no) |

#### `agent_growth_profile`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `agent_growth_profile_pkey` | PK | PRIMARY KEY (id) |
| `agent_growth_profile_agent_id_fkey` | FK | FOREIGN KEY (agent_id) REFERENCES agent(id) |
| `agent_growth_profile_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_growth_profile_agent` | CREATE UNIQUE INDEX ux_growth_profile_agent ON public.agent_growth_profile USING btree (agent_id) WHERE (deleted_at IS NULL) |

#### `agent_setting`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `agent_setting_pkey` | PK | PRIMARY KEY (id) |
| `agent_setting_agent_id_fkey` | FK | FOREIGN KEY (agent_id) REFERENCES agent(id) |
| `agent_setting_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `ck_agent_setting_hist` | CHECK | CHECK (((history_message_limit >= 1) AND (history_message_limit <= 200))) |
| `ck_agent_setting_maxtk` | CHECK | CHECK (((max_output_tokens >= 64) AND (max_output_tokens <= 32768))) |
| `ck_agent_setting_temp` | CHECK | CHECK (((temperature >= (0)::numeric) AND (temperature <= (2)::numeric))) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_agent_setting_agent` | CREATE UNIQUE INDEX ux_agent_setting_agent ON public.agent_setting USING btree (agent_id) WHERE (deleted_at IS NULL) |

### 会话语义域

#### `conversation`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `conversation_pkey` | PK | PRIMARY KEY (id) |
| `ck_conversation_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'ARCHIVED'::character varying, 'DELETED'::character varying])::text[]))) |
| `conversation_agent_id_fkey` | FK | FOREIGN KEY (agent_id) REFERENCES agent(id) |
| `conversation_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `conversation_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_conversation_agent` | CREATE INDEX ix_conversation_agent ON public.conversation USING btree (tenant_id, agent_id, last_message_at DESC NULLS LAST) WHERE (deleted_at IS NULL) |
| `ix_conversation_user` | CREATE INDEX ix_conversation_user ON public.conversation USING btree (tenant_id, user_id, last_message_at DESC NULLS LAST) WHERE (deleted_at IS NULL) |

#### `message`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `message_pkey` | PK | PRIMARY KEY (id, tenant_id) |
| `ck_message_format` | CHECK | CHECK (((content_format)::text = ANY ((ARRAY['TEXT'::character varying, 'MARKDOWN'::character varying])::text[]))) |
| `ck_message_role` | CHECK | CHECK (((role)::text = ANY ((ARRAY['USER'::character varying, 'ASSISTANT'::character varying, 'SYSTEM'::character varying, 'TOOL'::character varying]… |
| `ck_message_seq` | CHECK | CHECK ((seq > 0)) |
| `ck_message_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'STREAMING'::character varying, 'COMPLETED'::character varying, 'FAILED'::characte… |
| `fk_message_conversation` | FK | FOREIGN KEY (conversation_id) REFERENCES conversation(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_message_conv_id` | CREATE INDEX ix_message_conv_id ON ONLY public.message USING btree (tenant_id, conversation_id, id DESC) |
| `ix_message_created` | CREATE INDEX ix_message_created ON ONLY public.message USING btree (tenant_id, created_at DESC) |
| `ix_message_request` | CREATE INDEX ix_message_request ON ONLY public.message USING btree (request_id) WHERE (request_id IS NOT NULL) |
| `ux_message_conv_seq` | CREATE UNIQUE INDEX ux_message_conv_seq ON ONLY public.message USING btree (tenant_id, conversation_id, seq) |
| `ux_message_idem` | CREATE UNIQUE INDEX ux_message_idem ON ONLY public.message USING btree (tenant_id, idempotency_key) WHERE (idempotency_key IS NOT NULL) |

#### `message_part`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `message_part_pkey` | PK | PRIMARY KEY (id) |
| `ck_message_part_index` | CHECK | CHECK ((part_index >= 0)) |
| `ck_message_part_type` | CHECK | CHECK (((part_type)::text = ANY ((ARRAY['TEXT'::character varying, 'IMAGE'::character varying, 'AUDIO'::character varying, 'FILE'::character varying,… |
| `fk_message_part_message` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p0(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey1` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p1(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey10` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p10(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey11` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p11(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey12` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p12(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey13` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p13(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey14` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p14(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey15` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p15(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey2` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p2(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey3` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p3(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey4` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p4(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey5` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p5(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey6` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p6(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey7` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p7(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey8` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p8(id, tenant_id) |
| `message_part_message_id_tenant_id_fkey9` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p9(id, tenant_id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_message_part_media` | CREATE INDEX ix_message_part_media ON public.message_part USING btree (tenant_id, media_id) WHERE (media_id IS NOT NULL) |
| `ux_message_part` | CREATE UNIQUE INDEX ux_message_part ON public.message_part USING btree (message_id, part_index) WHERE (deleted_at IS NULL) |

#### `message_media`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `message_media_pkey` | PK | PRIMARY KEY (id) |
| `ck_message_media_usage` | CHECK | CHECK (((usage_type)::text = ANY ((ARRAY['INPUT'::character varying, 'OUTPUT'::character varying])::text[]))) |
| `fk_message_media_message` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p0(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey1` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p1(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey10` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p10(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey11` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p11(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey12` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p12(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey13` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p13(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey14` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p14(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey15` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p15(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey2` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p2(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey3` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p3(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey4` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p4(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey5` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p5(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey6` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p6(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey7` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p7(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey8` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p8(id, tenant_id) |
| `message_media_message_id_tenant_id_fkey9` | FK | FOREIGN KEY (message_id, tenant_id) REFERENCES message_p9(id, tenant_id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_message_media_media` | CREATE INDEX ix_message_media_media ON public.message_media USING btree (tenant_id, media_id) |
| `ux_message_media` | CREATE UNIQUE INDEX ux_message_media ON public.message_media USING btree (message_id, media_id) WHERE (deleted_at IS NULL) |

#### `conversation_summary`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `conversation_summary_pkey` | PK | PRIMARY KEY (id) |
| `ck_summary_range` | CHECK | CHECK ((covered_to_seq >= covered_from_seq)) |
| `conversation_summary_conversation_id_fkey` | FK | FOREIGN KEY (conversation_id) REFERENCES conversation(id) |
| `conversation_summary_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_summary_active` | CREATE UNIQUE INDEX ux_summary_active ON public.conversation_summary USING btree (conversation_id) WHERE (is_active AND (deleted_at IS NULL)) |
| `ux_summary_version` | CREATE UNIQUE INDEX ux_summary_version ON public.conversation_summary USING btree (conversation_id, version_no) WHERE (deleted_at IS NULL) |

#### `channel_message_mapping`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `channel_message_mapping_pkey` | PK | PRIMARY KEY (id) |
| `channel_message_mapping_conversation_id_fkey` | FK | FOREIGN KEY (conversation_id) REFERENCES conversation(id) |
| `channel_message_mapping_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_channel_msg_conv` | CREATE INDEX ix_channel_msg_conv ON public.channel_message_mapping USING btree (tenant_id, conversation_id) |
| `ux_channel_msg` | CREATE UNIQUE INDEX ux_channel_msg ON public.channel_message_mapping USING btree (channel_type, external_msg_id) WHERE (deleted_at IS NULL) |

### 记忆域

#### `agent_memory`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `agent_memory_pkey` | PK | PRIMARY KEY (id) |
| `agent_memory_agent_id_fkey` | FK | FOREIGN KEY (agent_id) REFERENCES agent(id) |
| `agent_memory_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `ck_memory_confidence` | CHECK | CHECK (((confidence >= (0)::numeric) AND (confidence <= (1)::numeric))) |
| `ck_memory_confirm` | CHECK | CHECK (((confirmation_status)::text = ANY ((ARRAY['AUTO_SAVED'::character varying, 'PENDING_CONFIRM'::character varying, 'CONFIRMED'::character varyi… |
| `ck_memory_fact_status` | CHECK | CHECK (((fact_status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUPERSEDED'::character varying, 'EXPIRED'::character varying, 'DELETED'::char… |
| `ck_memory_layer` | CHECK | CHECK (((layer_type)::text = ANY ((ARRAY['WORKING'::character varying, 'DAILY'::character varying, 'LONG_TERM'::character varying, 'CORE'::character … |
| `ck_memory_source_type` | CHECK | CHECK (((source_type)::text = ANY ((ARRAY['MESSAGE'::character varying, 'MANUAL'::character varying, 'IMPORT'::character varying, 'SYSTEM'::character… |
| `ck_memory_type` | CHECK | CHECK (((memory_type)::text = ANY ((ARRAY['BASIC_PROFILE'::character varying, 'PREFERENCE'::character varying, 'IMPORTANT_FACT'::character varying, '… |
| `ck_memory_version` | CHECK | CHECK ((version_no > 0)) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_memory_agent_status` | CREATE INDEX ix_memory_agent_status ON public.agent_memory USING btree (tenant_id, agent_id, confirmation_status) WHERE (deleted_at IS NULL) |
| `ix_memory_agent_type` | CREATE INDEX ix_memory_agent_type ON public.agent_memory USING btree (tenant_id, agent_id, memory_type, fact_status) WHERE (deleted_at IS NULL) |
| `ix_memory_embedding` | CREATE INDEX ix_memory_embedding ON public.agent_memory USING hnsw (embedding halfvec_cosine_ops) WITH (m='16', ef_construction='64') |
| `ix_memory_expires` | CREATE INDEX ix_memory_expires ON public.agent_memory USING btree (expires_at) WHERE ((expires_at IS NOT NULL) AND (deleted_at IS NULL)) |
| `ix_memory_source_message` | CREATE INDEX ix_memory_source_message ON public.agent_memory USING btree (tenant_id, source_message_id) WHERE (source_message_id IS NOT NULL) |
| `ux_memory_slot_active` | CREATE UNIQUE INDEX ux_memory_slot_active ON public.agent_memory USING btree (tenant_id, agent_id, memory_type, memory_key) WHERE (((fact_status)::text = 'ACTIVE'::text)… |

#### `memory_source`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `memory_source_pkey` | PK | PRIMARY KEY (id) |
| `memory_source_memory_id_fkey` | FK | FOREIGN KEY (memory_id) REFERENCES agent_memory(id) ON DELETE CASCADE |
| `memory_source_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_memory_source_memory` | CREATE INDEX ix_memory_source_memory ON public.memory_source USING btree (memory_id) WHERE (deleted_at IS NULL) |
| `ix_memory_source_msg` | CREATE INDEX ix_memory_source_msg ON public.memory_source USING btree (tenant_id, source_message_id) WHERE (source_message_id IS NOT NULL) |

#### `memory_version`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `memory_version_pkey` | PK | PRIMARY KEY (id) |
| `ck_memory_version_change` | CHECK | CHECK (((change_type)::text = ANY ((ARRAY['CREATE'::character varying, 'AUTO_UPDATE'::character varying, 'USER_EDIT'::character varying, 'USER_CORREC… |
| `memory_version_memory_id_fkey` | FK | FOREIGN KEY (memory_id) REFERENCES agent_memory(id) ON DELETE CASCADE |
| `memory_version_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_memory_version_memory` | CREATE INDEX ix_memory_version_memory ON public.memory_version USING btree (memory_id, created_at DESC) |
| `ux_memory_version_no` | CREATE UNIQUE INDEX ux_memory_version_no ON public.memory_version USING btree (memory_id, version_no) |

#### `memory_conflict`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `memory_conflict_pkey` | PK | PRIMARY KEY (id) |
| `ck_memory_conflict_res` | CHECK | CHECK (((resolution)::text = ANY ((ARRAY['PENDING'::character varying, 'KEEP_EXISTING'::character varying, 'TAKE_INCOMING'::character varying, 'MERGE… |
| `ck_memory_conflict_type` | CHECK | CHECK (((conflict_type)::text = ANY ((ARRAY['VALUE_DIFF'::character varying, 'NEGATION'::character varying, 'TEMPORAL_CHANGE'::character varying, 'DU… |
| `memory_conflict_agent_id_fkey` | FK | FOREIGN KEY (agent_id) REFERENCES agent(id) |
| `memory_conflict_existing_memory_id_fkey` | FK | FOREIGN KEY (existing_memory_id) REFERENCES agent_memory(id) ON DELETE CASCADE |
| `memory_conflict_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_memory_conflict_pending` | CREATE INDEX ix_memory_conflict_pending ON public.memory_conflict USING btree (tenant_id, agent_id, resolution) WHERE ((deleted_at IS NULL) AND ((resolution)::text = 'PE… |

#### `memory_confirmation`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `memory_confirmation_pkey` | PK | PRIMARY KEY (id) |
| `ck_memory_confirmation_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'CONFIRMED'::character varying, 'REJECTED'::character varying, 'EDITED'::character… |
| `memory_confirmation_agent_id_fkey` | FK | FOREIGN KEY (agent_id) REFERENCES agent(id) |
| `memory_confirmation_conflict_id_fkey` | FK | FOREIGN KEY (conflict_id) REFERENCES memory_conflict(id) ON DELETE SET NULL |
| `memory_confirmation_memory_id_fkey` | FK | FOREIGN KEY (memory_id) REFERENCES agent_memory(id) ON DELETE CASCADE |
| `memory_confirmation_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_memory_confirmation_expires` | CREATE INDEX ix_memory_confirmation_expires ON public.memory_confirmation USING btree (expires_at) WHERE ((expires_at IS NOT NULL) AND ((status)::text = 'PENDING'::text)… |
| `ix_memory_confirmation_pending` | CREATE INDEX ix_memory_confirmation_pending ON public.memory_confirmation USING btree (tenant_id, agent_id, status) WHERE ((deleted_at IS NULL) AND ((status)::text = 'PE… |

#### `key_event`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `key_event_pkey` | PK | PRIMARY KEY (id) |
| `ck_key_event_importance` | CHECK | CHECK (((importance >= 1) AND (importance <= 5))) |
| `key_event_agent_id_fkey` | FK | FOREIGN KEY (agent_id) REFERENCES agent(id) |
| `key_event_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_key_event_agent` | CREATE INDEX ix_key_event_agent ON public.key_event USING btree (tenant_id, agent_id, event_date DESC NULLS LAST) WHERE ((deleted_at IS NULL) AND is_active) |
| `ix_key_event_source` | CREATE INDEX ix_key_event_source ON public.key_event USING btree (tenant_id, source_message_id) WHERE (source_message_id IS NOT NULL) |

#### `memory_retrieval_log`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `memory_retrieval_log_pkey` | PK | PRIMARY KEY (id) |
| `memory_retrieval_log_agent_id_fkey` | FK | FOREIGN KEY (agent_id) REFERENCES agent(id) |
| `memory_retrieval_log_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_memory_retrieval_agent` | CREATE INDEX ix_memory_retrieval_agent ON public.memory_retrieval_log USING btree (tenant_id, agent_id, created_at DESC) |
| `ix_memory_retrieval_req` | CREATE INDEX ix_memory_retrieval_req ON public.memory_retrieval_log USING btree (request_id) WHERE (request_id IS NOT NULL) |

#### `memory_deletion_task`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `memory_deletion_task_pkey` | PK | PRIMARY KEY (id) |
| `ck_memory_deletion_scope` | CHECK | CHECK (((scope_type)::text = ANY ((ARRAY['SINGLE_MEMORY'::character varying, 'MESSAGE_RANGE'::character varying, 'FULL_ACCOUNT'::character varying]):… |
| `ck_memory_deletion_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'RUNNING'::character varying, 'SUCCEEDED'::character varying, 'FAILED'::character … |
| `memory_deletion_task_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `memory_deletion_task_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_memory_deletion_due` | CREATE INDEX ix_memory_deletion_due ON public.memory_deletion_task USING btree (execute_at) WHERE (((status)::text = 'PENDING'::text) AND (deleted_at IS NULL)) |
| `ix_memory_deletion_tenant` | CREATE INDEX ix_memory_deletion_tenant ON public.memory_deletion_task USING btree (tenant_id, status, created_at DESC) |

### 知识域

#### `knowledge_space`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `knowledge_space_pkey` | PK | PRIMARY KEY (id) |
| `ck_knowledge_space_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying, 'DELETED'::character varying])::text[]))) |
| `knowledge_space_agent_id_fkey` | FK | FOREIGN KEY (agent_id) REFERENCES agent(id) |
| `knowledge_space_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_knowledge_space_agent` | CREATE INDEX ix_knowledge_space_agent ON public.knowledge_space USING btree (tenant_id, agent_id) WHERE (deleted_at IS NULL) |
| `ux_knowledge_space_name` | CREATE UNIQUE INDEX ux_knowledge_space_name ON public.knowledge_space USING btree (tenant_id, agent_id, name) WHERE (deleted_at IS NULL) |

#### `knowledge_document`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `knowledge_document_pkey` | PK | PRIMARY KEY (id) |
| `ck_knowledge_doc_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'PARSING'::character varying, 'INDEXING'::character varying, 'READY'::character va… |
| `knowledge_document_space_id_fkey` | FK | FOREIGN KEY (space_id) REFERENCES knowledge_space(id) |
| `knowledge_document_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_knowledge_doc_space` | CREATE INDEX ix_knowledge_doc_space ON public.knowledge_document USING btree (tenant_id, space_id, created_at DESC) WHERE (deleted_at IS NULL) |
| `ix_knowledge_doc_status` | CREATE INDEX ix_knowledge_doc_status ON public.knowledge_document USING btree (status) WHERE (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'PARSING'::char… |
| `ux_knowledge_doc_hash` | CREATE UNIQUE INDEX ux_knowledge_doc_hash ON public.knowledge_document USING btree (space_id, content_hash) WHERE ((content_hash IS NOT NULL) AND (deleted_at IS NULL)) |

#### `knowledge_chunk`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `knowledge_chunk_pkey` | PK | PRIMARY KEY (id) |
| `ck_knowledge_chunk_index` | CHECK | CHECK ((chunk_index >= 0)) |
| `knowledge_chunk_document_id_fkey` | FK | FOREIGN KEY (document_id) REFERENCES knowledge_document(id) ON DELETE CASCADE |
| `knowledge_chunk_space_id_fkey` | FK | FOREIGN KEY (space_id) REFERENCES knowledge_space(id) |
| `knowledge_chunk_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_knowledge_chunk_space` | CREATE INDEX ix_knowledge_chunk_space ON public.knowledge_chunk USING btree (tenant_id, space_id) |
| `ux_knowledge_chunk` | CREATE UNIQUE INDEX ux_knowledge_chunk ON public.knowledge_chunk USING btree (document_id, chunk_index) WHERE (deleted_at IS NULL) |

#### `knowledge_embedding`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `knowledge_embedding_pkey` | PK | PRIMARY KEY (id) |
| `knowledge_embedding_chunk_id_fkey` | FK | FOREIGN KEY (chunk_id) REFERENCES knowledge_chunk(id) ON DELETE CASCADE |
| `knowledge_embedding_document_id_fkey` | FK | FOREIGN KEY (document_id) REFERENCES knowledge_document(id) ON DELETE CASCADE |
| `knowledge_embedding_space_id_fkey` | FK | FOREIGN KEY (space_id) REFERENCES knowledge_space(id) |
| `knowledge_embedding_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_knowledge_embedding_hnsw` | CREATE INDEX ix_knowledge_embedding_hnsw ON public.knowledge_embedding USING hnsw (embedding halfvec_cosine_ops) WITH (m='16', ef_construction='64') |
| `ix_knowledge_embedding_space` | CREATE INDEX ix_knowledge_embedding_space ON public.knowledge_embedding USING btree (tenant_id, space_id) |
| `ux_knowledge_embedding_chunk` | CREATE UNIQUE INDEX ux_knowledge_embedding_chunk ON public.knowledge_embedding USING btree (chunk_id) WHERE (deleted_at IS NULL) |

### 模型域

#### `model_provider`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `model_provider_pkey` | PK | PRIMARY KEY (id) |
| `ck_provider_auth` | CHECK | CHECK (((auth_type)::text = ANY ((ARRAY['BEARER'::character varying, 'HEADER'::character varying, 'QUERY'::character varying])::text[]))) |
| `ck_provider_protocol` | CHECK | CHECK (((protocol)::text = ANY ((ARRAY['OPENAI_COMPATIBLE'::character varying, 'ANTHROPIC'::character varying, 'GEMINI'::character varying, 'CUSTOM':… |
| `ck_provider_retries` | CHECK | CHECK (((max_retries >= 0) AND (max_retries <= 5))) |
| `ck_provider_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ENABLED'::character varying, 'DISABLED'::character varying])::text[]))) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_model_provider_code` | CREATE UNIQUE INDEX ux_model_provider_code ON public.model_provider USING btree (code) WHERE (deleted_at IS NULL) |

#### `model_definition`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `model_definition_pkey` | PK | PRIMARY KEY (id) |
| `ck_model_price` | CHECK | CHECK (((input_price_per_1k >= (0)::numeric) AND (output_price_per_1k >= (0)::numeric))) |
| `ck_model_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ENABLED'::character varying, 'DISABLED'::character varying, 'DEPRECATED'::character varying])::text[]))) |
| `ck_model_type` | CHECK | CHECK (((model_type)::text = ANY ((ARRAY['CHAT'::character varying, 'EMBEDDING'::character varying, 'ASR'::character varying, 'TTS'::character varyin… |
| `ck_model_window` | CHECK | CHECK (((context_window > 0) AND ((max_output_tokens > 0) OR ((model_type)::text <> ALL ((ARRAY['CHAT'::character varying, 'VISION'::character varyin… |
| `model_definition_provider_id_fkey` | FK | FOREIGN KEY (provider_id) REFERENCES model_provider(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_model_definition_type` | CREATE INDEX ix_model_definition_type ON public.model_definition USING btree (model_type, status) WHERE (deleted_at IS NULL) |
| `ux_model_definition_code` | CREATE UNIQUE INDEX ux_model_definition_code ON public.model_definition USING btree (provider_id, code) WHERE (deleted_at IS NULL) |
| `ux_model_definition_default` | CREATE UNIQUE INDEX ux_model_definition_default ON public.model_definition USING btree (model_type) WHERE (is_default AND (deleted_at IS NULL)) |

#### `model_capability`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `model_capability_pkey` | PK | PRIMARY KEY (id) |
| `ck_capability_level` | CHECK | CHECK (((level)::text = ANY ((ARRAY['FULL'::character varying, 'PARTIAL'::character varying, 'NONE'::character varying])::text[]))) |
| `ck_capability_name` | CHECK | CHECK (((capability)::text = ANY ((ARRAY['STREAM'::character varying, 'VISION'::character varying, 'AUDIO_INPUT'::character varying, 'AUDIO_OUTPUT'::… |
| `model_capability_model_id_fkey` | FK | FOREIGN KEY (model_id) REFERENCES model_definition(id) ON DELETE CASCADE |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_model_capability` | CREATE UNIQUE INDEX ux_model_capability ON public.model_capability USING btree (model_id, capability) WHERE (deleted_at IS NULL) |

#### `agent_model_config`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `agent_model_config_pkey` | PK | PRIMARY KEY (id) |
| `agent_model_config_agent_id_fkey` | FK | FOREIGN KEY (agent_id) REFERENCES agent(id) |
| `agent_model_config_model_id_fkey` | FK | FOREIGN KEY (model_id) REFERENCES model_definition(id) |
| `agent_model_config_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `ck_agent_model_byok` | CHECK | CHECK (((((credential_mode)::text = 'PLATFORM'::text) AND (user_api_key_id IS NULL)) OR (((credential_mode)::text = 'BYOK'::text) AND (user_api_key_i… |
| `ck_agent_model_cred` | CHECK | CHECK (((credential_mode)::text = ANY ((ARRAY['PLATFORM'::character varying, 'BYOK'::character varying])::text[]))) |
| `ck_agent_model_purpose` | CHECK | CHECK (((purpose)::text = ANY ((ARRAY['CHAT'::character varying, 'EMBEDDING'::character varying, 'SUMMARY'::character varying, 'MEMORY_EXTRACT'::char… |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_agent_model_agent` | CREATE INDEX ix_agent_model_agent ON public.agent_model_config USING btree (tenant_id, agent_id) WHERE (deleted_at IS NULL) |
| `ux_agent_model_purpose` | CREATE UNIQUE INDEX ux_agent_model_purpose ON public.agent_model_config USING btree (agent_id, purpose) WHERE (deleted_at IS NULL) |

#### `user_api_key`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `user_api_key_pkey` | PK | PRIMARY KEY (id) |
| `ck_user_api_key_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INVALID'::character varying, 'DISABLED'::character varying])::text[]))) |
| `user_api_key_provider_id_fkey` | FK | FOREIGN KEY (provider_id) REFERENCES model_provider(id) |
| `user_api_key_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `user_api_key_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_user_api_key_user` | CREATE INDEX ix_user_api_key_user ON public.user_api_key USING btree (tenant_id, user_id, provider_id) WHERE (deleted_at IS NULL) |

#### `model_usage`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `model_usage_pkey` | PK | PRIMARY KEY (id, created_at) |
| `ck_model_usage_anonymized` | CHECK | CHECK ((((anonymized_at IS NULL) AND (tenant_id <> 0) AND (user_id <> 0)) OR ((anonymized_at IS NOT NULL) AND (tenant_id = 0) AND (user_id = 0) AND (… |
| `ck_model_usage_purpose` | CHECK | CHECK (((purpose)::text = ANY ((ARRAY['CHAT'::character varying, 'EMBEDDING'::character varying, 'SUMMARY'::character varying, 'MEMORY_EXTRACT'::char… |
| `ck_model_usage_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['SUCCESS'::character varying, 'FAILED'::character varying, 'CANCELLED'::character varying])::text[]))) |
| `ck_model_usage_tokens` | CHECK | CHECK (((prompt_tokens >= 0) AND (completion_tokens >= 0) AND (total_tokens >= 0))) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_model_usage_agent` | CREATE INDEX ix_model_usage_agent ON ONLY public.model_usage USING btree (tenant_id, agent_id, created_at DESC) WHERE (agent_id IS NOT NULL) |
| `ix_model_usage_request` | CREATE INDEX ix_model_usage_request ON ONLY public.model_usage USING btree (request_id) WHERE (request_id IS NOT NULL) |
| `ix_model_usage_subject` | CREATE INDEX ix_model_usage_subject ON ONLY public.model_usage USING btree (subject_hash, created_at DESC) WHERE (subject_hash IS NOT NULL) |
| `ix_model_usage_tenant_time` | CREATE INDEX ix_model_usage_tenant_time ON ONLY public.model_usage USING btree (tenant_id, created_at DESC) |
| `ix_model_usage_user_time` | CREATE INDEX ix_model_usage_user_time ON ONLY public.model_usage USING btree (tenant_id, user_id, created_at DESC) |

### 媒体域

#### `media_asset`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `media_asset_pkey` | PK | PRIMARY KEY (id) |
| `ck_media_size` | CHECK | CHECK ((file_size >= 0)) |
| `ck_media_source` | CHECK | CHECK (((source)::text = ANY ((ARRAY['UPLOAD'::character varying, 'GENERATED'::character varying])::text[]))) |
| `ck_media_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'UPLOADING'::character varying, 'READY'::character varying, 'FAILED'::character va… |
| `ck_media_type` | CHECK | CHECK (((media_type)::text = ANY ((ARRAY['IMAGE'::character varying, 'AUDIO'::character varying, 'VIDEO'::character varying, 'FILE'::character varyin… |
| `media_asset_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `media_asset_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_media_expires` | CREATE INDEX ix_media_expires ON public.media_asset USING btree (expires_at) WHERE ((expires_at IS NOT NULL) AND (deleted_at IS NULL) AND ((status)::text = 'READY'::text… |
| `ix_media_tenant_time` | CREATE INDEX ix_media_tenant_time ON public.media_asset USING btree (tenant_id, user_id, created_at DESC) WHERE (deleted_at IS NULL) |
| `ux_media_object` | CREATE UNIQUE INDEX ux_media_object ON public.media_asset USING btree (bucket, object_key) WHERE (deleted_at IS NULL) |

#### `media_analysis`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `media_analysis_pkey` | PK | PRIMARY KEY (id) |
| `ck_media_analysis_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'RUNNING'::character varying, 'SUCCEEDED'::character varying, 'FAILED'::character … |
| `ck_media_analysis_type` | CHECK | CHECK (((analysis_type)::text = ANY ((ARRAY['IMAGE_DESCRIBE'::character varying, 'OCR'::character varying, 'IMAGE_SAFETY'::character varying, 'VIDEO_… |
| `media_analysis_media_id_fkey` | FK | FOREIGN KEY (media_id) REFERENCES media_asset(id) ON DELETE CASCADE |
| `media_analysis_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_media_analysis_pending` | CREATE INDEX ix_media_analysis_pending ON public.media_analysis USING btree (status) WHERE (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'RUNNING'::charac… |
| `ux_media_analysis` | CREATE UNIQUE INDEX ux_media_analysis ON public.media_analysis USING btree (media_id, analysis_type) WHERE (deleted_at IS NULL) |

#### `audio_transcript`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `audio_transcript_pkey` | PK | PRIMARY KEY (id) |
| `audio_transcript_media_id_fkey` | FK | FOREIGN KEY (media_id) REFERENCES media_asset(id) ON DELETE CASCADE |
| `audio_transcript_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `ck_audio_transcript_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'RUNNING'::character varying, 'SUCCEEDED'::character varying, 'FAILED'::character … |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_audio_transcript_media` | CREATE UNIQUE INDEX ux_audio_transcript_media ON public.audio_transcript USING btree (media_id) WHERE (deleted_at IS NULL) |

#### `audio_processing_job`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `audio_processing_job_pkey` | PK | PRIMARY KEY (id) |
| `audio_processing_job_media_id_fkey` | FK | FOREIGN KEY (media_id) REFERENCES media_asset(id) ON DELETE CASCADE |
| `audio_processing_job_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `ck_audio_job_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'RUNNING'::character varying, 'SUCCEEDED'::character varying, 'FAILED'::character … |
| `ck_audio_job_type` | CHECK | CHECK (((job_type)::text = ANY ((ARRAY['ASR'::character varying, 'CONVERT'::character varying, 'TRIM'::character varying])::text[]))) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_audio_job_pending` | CREATE INDEX ix_audio_job_pending ON public.audio_processing_job USING btree (status, created_at) WHERE (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'RUN… |

#### `speech_generation`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `speech_generation_pkey` | PK | PRIMARY KEY (id) |
| `ck_speech_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'GENERATING'::character varying, 'READY'::character varying, 'FAILED'::character v… |
| `speech_generation_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `speech_generation_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_speech_message` | CREATE INDEX ix_speech_message ON public.speech_generation USING btree (tenant_id, message_id) WHERE ((message_id IS NOT NULL) AND (deleted_at IS NULL)) |
| `ix_speech_pending` | CREATE INDEX ix_speech_pending ON public.speech_generation USING btree (status) WHERE (((status)::text = 'PENDING'::text) AND (deleted_at IS NULL)) |

#### `media_cleanup_task`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `media_cleanup_task_pkey` | PK | PRIMARY KEY (id) |
| `ck_media_cleanup_reason` | CHECK | CHECK (((reason)::text = ANY ((ARRAY['EXPIRED'::character varying, 'ORPHAN'::character varying, 'USER_DELETED'::character varying, 'ACCOUNT_DELETED':… |
| `ck_media_cleanup_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'RUNNING'::character varying, 'SUCCEEDED'::character varying, 'FAILED'::character … |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_media_cleanup_due` | CREATE INDEX ix_media_cleanup_due ON public.media_cleanup_task USING btree (execute_at) WHERE (((status)::text = 'PENDING'::text) AND (deleted_at IS NULL)) |
| `ix_media_cleanup_media` | CREATE INDEX ix_media_cleanup_media ON public.media_cleanup_task USING btree (media_id) |

### 渠道预留域

#### `channel_capability`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `channel_capability_pkey` | PK | PRIMARY KEY (id) |
| `ck_channel_capability_level` | CHECK | CHECK (((level)::text = ANY ((ARRAY['FULL'::character varying, 'PARTIAL'::character varying, 'NONE'::character varying])::text[]))) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_channel_capability` | CREATE UNIQUE INDEX ux_channel_capability ON public.channel_capability USING btree (channel_type, capability) WHERE (deleted_at IS NULL) |

#### `channel_binding`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `channel_binding_pkey` | PK | PRIMARY KEY (id) |
| `channel_binding_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `channel_binding_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |
| `ck_channel_binding_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'UNBOUND'::character varying, 'BLOCKED'::character varying])::text[]))) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_channel_binding_ext` | CREATE UNIQUE INDEX ux_channel_binding_ext ON public.channel_binding USING btree (channel_type, external_uid) WHERE (deleted_at IS NULL) |
| `ux_channel_binding_user` | CREATE UNIQUE INDEX ux_channel_binding_user ON public.channel_binding USING btree (tenant_id, user_id, channel_type) WHERE (((status)::text = 'ACTIVE'::text) AND (delete… |

#### `channel_session`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `channel_session_pkey` | PK | PRIMARY KEY (id) |
| `channel_session_binding_id_fkey` | FK | FOREIGN KEY (binding_id) REFERENCES channel_binding(id) |
| `channel_session_conversation_id_fkey` | FK | FOREIGN KEY (conversation_id) REFERENCES conversation(id) |
| `channel_session_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_channel_session` | CREATE UNIQUE INDEX ux_channel_session ON public.channel_session USING btree (binding_id, external_chat_id) WHERE (deleted_at IS NULL) |

### 商业化域

#### `subscription_plan`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `subscription_plan_pkey` | PK | PRIMARY KEY (id) |
| `ck_plan_quota` | CHECK | CHECK (((monthly_token_quota >= 0) AND (storage_quota_bytes >= 0))) |
| `ck_plan_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'ARCHIVED'::character varying])::text[]))) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_subscription_plan_code` | CREATE UNIQUE INDEX ux_subscription_plan_code ON public.subscription_plan USING btree (code) WHERE (deleted_at IS NULL) |

#### `billing_rule`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `billing_rule_pkey` | PK | PRIMARY KEY (id) |
| `ck_billing_rule_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[]))) |
| `ck_billing_rule_type` | CHECK | CHECK (((rule_type)::text = ANY ((ARRAY['MODEL_INPUT'::character varying, 'MODEL_OUTPUT'::character varying, 'STT'::character varying, 'TTS'::charact… |
| `ck_billing_rule_unit` | CHECK | CHECK (((unit)::text = ANY ((ARRAY['TOKEN'::character varying, 'CALL'::character varying, 'MINUTE'::character varying, 'MB_DAY'::character varying, '… |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_billing_rule_lookup` | CREATE INDEX ix_billing_rule_lookup ON public.billing_rule USING btree (rule_type, model_id, priority DESC) WHERE (((status)::text = 'ACTIVE'::text) AND (deleted_at IS N… |
| `ux_billing_rule_code` | CREATE UNIQUE INDEX ux_billing_rule_code ON public.billing_rule USING btree (code) WHERE (deleted_at IS NULL) |

#### `credit_rule`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `credit_rule_pkey` | PK | PRIMARY KEY (id) |
| `ck_credit_rule_event` | CHECK | CHECK (((trigger_event)::text = ANY ((ARRAY['SIGNUP'::character varying, 'INVITE'::character varying, 'FIRST_CHAT'::character varying, 'FEEDBACK'::ch… |
| `ck_credit_rule_period` | CHECK | CHECK (((period)::text = ANY ((ARRAY['LIFETIME'::character varying, 'DAILY'::character varying, 'MONTHLY'::character varying, 'YEARLY'::character var… |
| `ck_credit_rule_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[]))) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_credit_rule_code` | CREATE UNIQUE INDEX ux_credit_rule_code ON public.credit_rule USING btree (code) WHERE (deleted_at IS NULL) |

#### `quota_account`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `quota_account_pkey` | PK | PRIMARY KEY (id) |
| `ck_quota_nonneg` | CHECK | CHECK (((total_granted >= 0) AND (used_amount >= 0) AND (reserved_amount >= 0) AND (available_amount >= 0))) |
| `ck_quota_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'EXHAUSTED'::character varying, 'SUSPENDED'::character varying])::text[]))) |
| `ck_quota_type` | CHECK | CHECK (((quota_type)::text = ANY ((ARRAY['TOKEN'::character varying, 'STORAGE'::character varying, 'CALL'::character varying])::text[]))) |
| `quota_account_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `quota_account_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ux_quota_account` | CREATE UNIQUE INDEX ux_quota_account ON public.quota_account USING btree (tenant_id, user_id, quota_type) WHERE (deleted_at IS NULL) |

#### `quota_transaction`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `quota_transaction_pkey` | PK | PRIMARY KEY (id, tenant_id) |
| `ck_quota_tx_anonymized` | CHECK | CHECK ((((anonymized_at IS NULL) AND (tenant_id <> 0) AND (user_id <> 0)) OR ((anonymized_at IS NOT NULL) AND (tenant_id = 0) AND (user_id = 0) AND (… |
| `ck_quota_tx_type` | CHECK | CHECK (((tx_type)::text = ANY ((ARRAY['GRANT'::character varying, 'RESERVE'::character varying, 'SETTLE'::character varying, 'RELEASE'::character var… |
| `ck_quota_tx_type_quota` | CHECK | CHECK (((quota_type)::text = ANY ((ARRAY['TOKEN'::character varying, 'STORAGE'::character varying, 'CALL'::character varying])::text[]))) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_quota_tx_account` | CREATE INDEX ix_quota_tx_account ON ONLY public.quota_transaction USING btree (tenant_id, account_id, created_at DESC) |
| `ix_quota_tx_user` | CREATE INDEX ix_quota_tx_user ON ONLY public.quota_transaction USING btree (tenant_id, user_id, created_at DESC) |
| `ux_quota_tx_idem` | CREATE UNIQUE INDEX ux_quota_tx_idem ON ONLY public.quota_transaction USING btree (tenant_id, idempotency_key) |

#### `entitlement`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `entitlement_pkey` | PK | PRIMARY KEY (id) |
| `ck_entitlement_source` | CHECK | CHECK (((source)::text = ANY ((ARRAY['PLAN'::character varying, 'GRANT'::character varying, 'PROMO'::character varying])::text[]))) |
| `ck_entitlement_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'EXPIRED'::character varying, 'REVOKED'::character varying])::text[]))) |
| `entitlement_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `entitlement_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_entitlement_due` | CREATE INDEX ix_entitlement_due ON public.entitlement USING btree (effective_to) WHERE ((effective_to IS NOT NULL) AND ((status)::text = 'ACTIVE'::text) AND (deleted_at … |
| `ux_entitlement_key` | CREATE UNIQUE INDEX ux_entitlement_key ON public.entitlement USING btree (tenant_id, user_id, entitlement_key) WHERE (((status)::text = 'ACTIVE'::text) AND (deleted_at I… |

#### `subscription`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `subscription_pkey` | PK | PRIMARY KEY (id) |
| `ck_subscription_cycle` | CHECK | CHECK (((billing_cycle)::text = ANY ((ARRAY['MONTHLY'::character varying, 'YEARLY'::character varying])::text[]))) |
| `ck_subscription_period` | CHECK | CHECK ((current_period_end > current_period_start)) |
| `ck_subscription_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'PAST_DUE'::character varying, 'CANCELLED'::character varying, 'EXPIRED'::character… |
| `subscription_plan_id_fkey` | FK | FOREIGN KEY (plan_id) REFERENCES subscription_plan(id) |
| `subscription_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `subscription_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_subscription_due` | CREATE INDEX ix_subscription_due ON public.subscription USING btree (current_period_end) WHERE (((status)::text = 'ACTIVE'::text) AND (deleted_at IS NULL)) |
| `ix_subscription_user` | CREATE INDEX ix_subscription_user ON public.subscription USING btree (tenant_id, user_id, created_at DESC) |
| `ux_subscription_active` | CREATE UNIQUE INDEX ux_subscription_active ON public.subscription USING btree (tenant_id, user_id) WHERE (((status)::text = 'ACTIVE'::text) AND (deleted_at IS NULL)) |

### 系统与运维域

#### `system_config`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `system_config_pkey` | PK | PRIMARY KEY (id) |
| `ck_system_config_type` | CHECK | CHECK (((value_type)::text = ANY ((ARRAY['STRING'::character varying, 'NUMBER'::character varying, 'BOOLEAN'::character varying, 'JSON'::character va… |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_system_config_group` | CREATE INDEX ix_system_config_group ON public.system_config USING btree (group_name) WHERE (deleted_at IS NULL) |
| `ux_system_config_key` | CREATE UNIQUE INDEX ux_system_config_key ON public.system_config USING btree (config_key) WHERE (deleted_at IS NULL) |

#### `system_config_history`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `system_config_history_pkey` | PK | PRIMARY KEY (id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_config_history_key` | CREATE INDEX ix_config_history_key ON public.system_config_history USING btree (config_key, created_at DESC) |
| `ix_config_history_time` | CREATE INDEX ix_config_history_time ON public.system_config_history USING btree (created_at DESC) |

#### `async_job`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `async_job_pkey` | PK | PRIMARY KEY (id) |
| `ck_async_job_attempts` | CHECK | CHECK (((attempts >= 0) AND (max_attempts >= 1))) |
| `ck_async_job_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'RUNNING'::character varying, 'SUCCEEDED'::character varying, 'FAILED'::character … |
| `ck_async_job_type` | CHECK | CHECK (((job_type)::text = ANY ((ARRAY['MEMORY_EXTRACT'::character varying, 'SUMMARY'::character varying, 'DOCUMENT_PARSE'::character varying, 'EMBED… |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_async_job_pending` | CREATE INDEX ix_async_job_pending ON public.async_job USING btree (status, priority, scheduled_at) WHERE (((status)::text = 'PENDING'::text) AND (deleted_at IS NULL)) |
| `ix_async_job_tenant` | CREATE INDEX ix_async_job_tenant ON public.async_job USING btree (tenant_id, created_at DESC) WHERE (deleted_at IS NULL) |
| `ix_async_job_type_status` | CREATE INDEX ix_async_job_type_status ON public.async_job USING btree (job_type, status) WHERE (deleted_at IS NULL) |
| `ux_async_job_dedup` | CREATE UNIQUE INDEX ux_async_job_dedup ON public.async_job USING btree (job_type, dedup_key) WHERE ((dedup_key IS NOT NULL) AND ((status)::text = ANY ((ARRAY['PENDING'::… |

#### `job_execution_log`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `job_execution_log_pkey` | PK | PRIMARY KEY (id) |
| `ck_job_exec_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['RUNNING'::character varying, 'SUCCEEDED'::character varying, 'FAILED'::character varying, 'TIMEOUT'::character … |
| `job_execution_log_job_id_fkey` | FK | FOREIGN KEY (job_id) REFERENCES async_job(id) ON DELETE CASCADE |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_job_exec_worker` | CREATE INDEX ix_job_exec_worker ON public.job_execution_log USING btree (worker_id, started_at DESC) WHERE (worker_id IS NOT NULL) |
| `ux_job_exec_attempt` | CREATE UNIQUE INDEX ux_job_exec_attempt ON public.job_execution_log USING btree (job_id, attempt_no) |

#### `data_deletion_request`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `data_deletion_request_pkey` | PK | PRIMARY KEY (id) |
| `ck_deletion_scope` | CHECK | CHECK (((scope_type)::text = ANY ((ARRAY['FULL_ACCOUNT'::character varying, 'MESSAGE_RANGE'::character varying, 'SINGLE_MEMORY'::character varying]):… |
| `ck_deletion_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'SCHEDULED'::character varying, 'RUNNING'::character varying, 'SUCCEEDED'::charact… |
| `data_deletion_request_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) ON DELETE SET NULL |
| `data_deletion_request_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE SET NULL |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_deletion_due` | CREATE INDEX ix_deletion_due ON public.data_deletion_request USING btree (execute_at) WHERE (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'SCHEDULED'::cha… |
| `ux_deletion_active` | CREATE UNIQUE INDEX ux_deletion_active ON public.data_deletion_request USING btree (tenant_id, user_id) WHERE (((status)::text = ANY ((ARRAY['PENDING'::character varying… |

#### `reminder`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `reminder_pkey` | PK | PRIMARY KEY (id) |
| `ck_reminder_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'FIRED'::character varying, 'CANCELLED'::character varying, 'FAILED'::character va… |
| `reminder_agent_id_fkey` | FK | FOREIGN KEY (agent_id) REFERENCES agent(id) |
| `reminder_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |
| `reminder_user_id_fkey` | FK | FOREIGN KEY (user_id) REFERENCES app_user(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_reminder_due` | CREATE INDEX ix_reminder_due ON public.reminder USING btree (remind_at) WHERE (((status)::text = 'PENDING'::text) AND (deleted_at IS NULL)) |
| `ix_reminder_user` | CREATE INDEX ix_reminder_user ON public.reminder USING btree (tenant_id, user_id, remind_at DESC) WHERE (deleted_at IS NULL) |

#### `reminder_execution_log`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `reminder_execution_log_pkey` | PK | PRIMARY KEY (id) |
| `ck_reminder_exec_status` | CHECK | CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'SENT'::character varying, 'FAILED'::character varying, 'SKIPPED'::character varyi… |
| `reminder_execution_log_reminder_id_fkey` | FK | FOREIGN KEY (reminder_id) REFERENCES reminder(id) ON DELETE CASCADE |
| `reminder_execution_log_tenant_id_fkey` | FK | FOREIGN KEY (tenant_id) REFERENCES tenant(id) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_reminder_exec_time` | CREATE INDEX ix_reminder_exec_time ON public.reminder_execution_log USING btree (created_at DESC) |
| `ux_reminder_exec` | CREATE UNIQUE INDEX ux_reminder_exec ON public.reminder_execution_log USING btree (reminder_id, planned_at) |

#### `audit_log`

**约束**

| 名称 | 类型 | 定义 |
| --- | --- | --- |
| `audit_log_pkey` | PK | PRIMARY KEY (id, created_at) |
| `ck_audit_actor_type` | CHECK | CHECK (((actor_type)::text = ANY ((ARRAY['USER'::character varying, 'ADMIN'::character varying, 'SYSTEM'::character varying])::text[]))) |
| `ck_audit_anonymized` | CHECK | CHECK (((anonymized_at IS NULL) OR ((tenant_id IS NULL) AND (actor_id IS NULL) AND (actor_name IS NULL) AND (reason IS NULL) AND (detail = '{}'::json… |
| `ck_audit_result` | CHECK | CHECK (((result)::text = ANY ((ARRAY['SUCCESS'::character varying, 'FAILURE'::character varying, 'DENIED'::character varying])::text[]))) |

**索引**

| 名称 | 定义 |
| --- | --- |
| `ix_audit_action` | CREATE INDEX ix_audit_action ON ONLY public.audit_log USING btree (action, created_at DESC) |
| `ix_audit_actor` | CREATE INDEX ix_audit_actor ON ONLY public.audit_log USING btree (actor_type, actor_id, created_at DESC) |
| `ix_audit_request` | CREATE INDEX ix_audit_request ON ONLY public.audit_log USING btree (request_id) WHERE (request_id IS NOT NULL) |
| `ix_audit_resource` | CREATE INDEX ix_audit_resource ON ONLY public.audit_log USING btree (resource_type, resource_id, created_at DESC) WHERE (resource_type IS NOT NULL) |
| `ix_audit_subject` | CREATE INDEX ix_audit_subject ON ONLY public.audit_log USING btree (subject_hash, created_at DESC) WHERE (subject_hash IS NOT NULL) |
| `ix_audit_tenant_time` | CREATE INDEX ix_audit_tenant_time ON ONLY public.audit_log USING btree (tenant_id, created_at DESC) |

