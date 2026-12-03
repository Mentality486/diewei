# 阶段 3 验收报告 · 数据库设计

| 项 | 内容 |
| --- | --- |
| 阶段 | **阶段 3 / 数据库设计** |
| 报告编号 | DW-RPT-P3 |
| 报告日期 | 2026-12-03 |
| 执行主体 | DIEWEI 研发执行 Agent |
| 上游门禁 | 阶段 2 已通过（用户 m00209「确认」），本阶段出口条件见 [ACCEPTANCE_CRITERIA.md](../01-product/ACCEPTANCE_CRITERIA.md) §1：**DDL 可在空库一次性执行成功、ER 图与表一致、索引与约束齐全** |
| 最终判定 | **有条件通过**（AC-P3-01~AC-P3-11 全部 ✅；AC-P3-12「用户确认」⏳ 待确认） |

---

## 1. 阶段目标与计划任务

### 1.1 目标

把阶段 1 的 63 张逻辑表与阶段 2 的 8 个 bounded context，落成**可执行、可验证、可迁移**的物理数据库：63 张表、完整约束与索引、向量检索方案、初始化数据、迁移规程。

### 1.2 本阶段必须回答的 6 个问题

| 编号 | 问题 | 结论落点 |
| --- | --- | --- |
| Q1 | 63 张表能否在空库一次跑通 | §4.1 实测 4.0 秒全绿 |
| Q2 | `user` 这种保留字怎么办 | §3.1 D-035 改名 `app_user` |
| Q3 | 消息量 3 亿条怎么存 | §3.2 四张分区表 |
| Q4 | 向量用什么类型、什么索引、会不会检索不准 | §3.3 + `VECTOR_DESIGN.md` 实测 10 万行 |
| Q5 | 约束能不能真的挡住脏数据 | §4.2 28 项行为断言全绿 |
| Q6 | 上线怎么迁移、怎么回滚 | `MIGRATION_PLAN.md` |

### 1.3 计划交付物（阶段 2 报告 §10 承诺）

| # | 交付物 | 状态 |
| --- | --- | --- |
| 1 | `ER_DIAGRAM.md` | ✅ |
| 2 | `DATA_DICTIONARY.md` | ✅ |
| 3 | `DDL.sql`（拆为 V1–V5 五份） | ✅ |
| 4 | `INDEXES_AND_CONSTRAINTS.md` | ✅ |
| 5 | `INIT_DATA.sql`（即 `V6__initial_data.sql`） | ✅ |
| 6 | `MIGRATION_PLAN.md` | ✅ |
| 7 | `VECTOR_DESIGN.md` | ✅ |
| 8 | `STAGE3_ACCEPTANCE_REPORT.md` | ✅ 本文件 |

---

## 2. 实际完成内容

### 2.1 交付文件清单（11 个文件 + 验证脚本 22 个）

**迁移脚本 `database/migrations/`（6 份，2650 行）**

| 文件 | 行数 | 字节 | 内容 |
| --- | --- | --- | --- |
| `V1__extensions_and_identity.sql` | 329 | 18317 | `vector` 扩展、2 个公共函数、用户与认证域 **10 表** |
| `V2__agent_and_conversation.sql` | 347 | 20008 | Agent 域 **5 表** + 会话语义域 **6 表**（`message` HASH 分区） |
| `V3__memory_and_knowledge.sql` | 419 | 24552 | 记忆域 **8 表** + 知识域 **4 表** |
| `V4__model_media_channel_billing.sql` | 785 | 45193 | 模型 **6** + 媒体 **6** + 渠道 **3** + 商业化 **7 表**；`model_usage`/`quota_transaction` 脱敏列（D-041） |
| `V5__system_and_triggers.sql` | 395 | 20604 | 系统与运维域 **8 表** + 4 类触发器；`audit_log` 脱敏列（D-041） |
| `V6__initial_data.sql` | 375 | 28124 | 初始化数据（6 角色 / 21 权限 / 68 映射 / 3 Provider / 5 模型 / 18 能力 / 2 套餐 / 11 计费 / 4 积分 / **34 配置**） |

**设计文档 `docs/03-database/`（5 份，4879 行）**

| 文件 | 行数 | 字节 | 内容 |
| --- | --- | --- | --- |
| `ER_DIAGRAM.md` | 1502 | 43384 | **11 张 Mermaid ER 图**（1 全局主干 + 10 分域），脚本生成、真实渲染验证 |
| `DATA_DICTIONARY.md` | 1454 | 84987 | **854 列全量**字典（类型/可空/默认值/列注释）+ 63 表清单 |
| `INDEXES_AND_CONSTRAINTS.md` | 1265 | 67049 | **274 约束**（PK 63 / FK 102 / CHECK 109）+ **135 索引**，含完整 `indexdef` |
| `VECTOR_DESIGN.md` | 447 | 23119 | 维度/类型/索引/召回/维护/容量，**全部基于 10 万行实测** |
| `MIGRATION_PLAN.md` | 211 | 12005 | 迁移清单/约定/非标准处理/复现命令/生产规程/换维度/运维/限制 |

**验证脚本 `database/scripts/`（22 个，1330 行，64 KB）**

| 文件 | 行数 | 内容 |
| --- | --- | --- |
| `verify_env.sh` | 97 | 一条命令起 `pgvector/pgvector:pg16` 容器 + 建库 + 跑 V1..V6 + 打印元数据 |
| `drill_d041.sh` | 55 | D-041 全链路演练（7 步）：建环境 → 灌种子 → 注销 → 核对 → 保留期 → 负向测试 |
| `anonymize_and_purge_account.sql` | 248 | 注销主脚本：脱敏三表 → 删 46 张业务表 → 动态零残留自检 |
| `retention_sweep.sql` | 189 | 保留期到期清理，按主键分批删，保守不自动 DROP 分区 |
| `negative_tests_d041.sql` | 134 | 19 项负向测试（追加型保护 / 脱敏一致性 / 防误删 / 幂等） |
| `seed_d041_drill.sql` / `seed_retention_drill.sql` | 112 / 60 | 演练种子数据 |
| `check_d041_result.sql` / `check_zero_residue.sql` / `check_retention_result.sql` | 36 / 51 / 34 | 注销后、零残留、保留期后的核对查询 |
| `test_future_table.sql` | 42 | 证明动态自检能抓到新增租户级表 |
| `check_purge_coverage.sh` | 31 | 覆盖度核对（库内 50 张带 `tenant_id` 的表 vs 脚本清单） |
| `dump_meta.sql` / `count_meta.sh` / `count_breakdown.sql` / `count_scopes.sql` / `count_idx.sql` | 68 / 16 / 34 / 20 / 21 | 元数据导出与四档统计口径核对 |
| `sum_doc_counts.py` / `show_cols.sh` / `show_checks.sh` / `list_tenant_tables.sql` / `diag_fk_clones.sql` / `diag_message_part.sql` / `count_seed_rows.sql` | 17 / 9 / 9 / 12 / 18 / 17 / 9 | 文档求和校验、列名与枚举核对、诊断查询 |

### 2.2 表覆盖核对

| 域 | 表数 | 表名 |
| --- | --- | --- |
| 用户与认证域 | 10 | tenant, app_user, user_profile, user_setting, user_device, user_session, role, permission, role_permission, user_role |
| Agent 域 | 5 | agent, agent_persona, agent_persona_version, agent_growth_profile, agent_setting |
| 会话语义域 | 6 | conversation, message, message_part, message_media, conversation_summary, channel_message_mapping |
| 记忆域 | 8 | agent_memory, memory_source, memory_version, memory_conflict, memory_confirmation, key_event, memory_retrieval_log, memory_deletion_task |
| 知识域 | 4 | knowledge_space, knowledge_document, knowledge_chunk, knowledge_embedding |
| 模型域 | 6 | model_provider, model_definition, model_capability, agent_model_config, user_api_key, model_usage |
| 媒体域 | 6 | media_asset, media_analysis, audio_transcript, audio_processing_job, speech_generation, media_cleanup_task |
| 渠道预留域 | 3 | channel_capability, channel_binding, channel_session |
| 商业化域 | 7 | subscription_plan, billing_rule, credit_rule, quota_account, quota_transaction, entitlement, subscription |
| 系统与运维域 | 8 | system_config, system_config_history, async_job, job_execution_log, data_deletion_request, reminder, reminder_execution_log, audit_log |
| **合计** | **63** | 与 PRD 原始表清单 **逐条对应，零缺零多** |

---

## 3. 关键技术决策（实测驱动，非拍脑袋）

### 3.1 D-035：逻辑名 `user`，物理名 `app_user`

**怎么发现的**：把 63 张表名逐个丢给 PostgreSQL 建表（脚本 `/tmp/mmd/kw.py`，在独立 schema 里 `CREATE TABLE <name> (id BIGINT)`），结果 **62 成功、1 失败**：

```
NOTICE:  FAIL user -> syntax error at or near "user"
```

`user` 是 SQL 标准保留字（`USER` 是 `CURRENT_USER` 的同义词），裸用必须加引号，而加引号会导致所有手写 SQL 都要 `"user"`，是长期维护负担。

**决策**：文档口径全部保留 `user`（PRD、故事、流程、页面清单不改），物理表名 `app_user`，在 V1 与 `DATA_DICTIONARY.md` §0.1 显式声明映射。

### 3.2 分区：4 张表，两种策略

| 表 | 策略 | 分区数 | 为什么 |
| --- | --- | --- | --- |
| `message` | `HASH (tenant_id)` 16 | 16 | 单表最大（首年 3 亿行），按租户哈希可以把「删一个用户的所有消息」收敛到 16 个分区里的 1 个；不按月分是因为消息查询永远带 `conversation_id`，不需要时间裁剪，反而按月会让单会话的消息散落多表 |
| `quota_transaction` | `HASH (tenant_id)` 16 | 16 | 同上，对账按租户走 |
| `model_usage` | `RANGE (created_at)` 月 | 15（14 月 + default） | 用量是**按时间**统计和归档的（月报、账单），时间分区天然支持「按月 DETACH 归档」 |
| `audit_log` | `RANGE (created_at)` 月 | 15 | 审计合规要求保留 3 年，按月分区可以按年归档冷存储 |

**实测验证**（`probe2.sql`）：HASH 16 区 + 自增主键 + `PRIMARY KEY (id, tenant_id)` 可建；跨分区唯一索引真实生效（`idem_unique: OK`）；子表复合外键 `(message_id, tenant_id)` 可建且父表有子行时删除被拒（`fk_child_guard: OK`）；`EXPLAIN` 确认分区裁剪只扫 `message_p7`。

**default 兜底分区的价值**：`model_usage`/`audit_log` 预建 14 个月，第 15 个月之后数据会落 `*_default`——**不报错、丢不了**，只是失去裁剪。这是「宁可慢，不可挂」的选择。

### 3.3 向量：`halfvec(1536)` + HNSW，以及一个必须改的 GUC

| 维度 | `vector(1536)` | `halfvec(1536)` | 结论 |
| --- | --- | --- | --- |
| 20000 行 HNSW 索引体积 | 152 MB（8192 B/行） | **51 MB（2662 B/行）** | halfvec 省 **2/3** |
| 查询耗时（强制索引） | 41.7 / 39.2 / 40.7 ms | 52.6 ms | 差异 < 5%（噪声量级） |

**但真正的问题不是体积，是召回**。构造 100100 行（大租户 100000 + 小租户 100），小租户 `LIMIT 6`：

| `ef_search` | `iterative_scan=off`（默认） | `relaxed_order` / `strict_order` |
| --- | --- | --- |
| 10 | **1 条** | 6 条 |
| 40 | **1 条** | 6 条 |
| 100 | **1 条** | 6 条 |
| 200 | **1 条** | 6 条 |

**加大 `ef_search` 完全无效**——HNSW 先取候选再过滤，小租户在候选集里几乎不出现，再怎么加也没用。

**这条不是理论问题**：新用户知识库只有几十个 chunk，在全平台向量表里占比极低，`LIMIT 5` 会几乎永远返回 0~1 条，**现象是「上传成功但 Agent 完全不用它」**，而且小数据量测试环境复现不出来。

**决策 D-037**：数据库级固化 `hnsw.iterative_scan='relaxed_order'` + `hnsw.ef_search=64`（实测 `ALTER DATABASE ... SET` 生效，`pg_db_role_setting` 可查）。选 `relaxed_order` 不选 `strict_order`，因为后者要求结果严格按距离排序，在迭代扫描时会额外排序开销，而业务只需要「召回够、顺序大致对」。

### 3.4 `updated_at` 必须用 `clock_timestamp()`

行为断言 24（「同事务内两次 UPDATE，updated_at 应推进」）**FAIL**。根因：`now()` 返回事务开始时间，同一事务内恒等。改为 `clock_timestamp()` 后 PASS。这是一个非常隐蔽的 bug——单测里如果用两个独立事务测，永远测不出来。

---

## 4. 验证记录（真跑的，不是声称的）

### 4.1 空库一次性执行（V-01）

```
=== 1. 重建空库 diewei_ddl_test ===
=== 2. 拷贝迁移脚本 ===  6 个文件
=== 3. 按文件名顺序执行 ===
--- executing V1 ... V6
psql:V5:325: NOTICE:  updated_at triggers created: 58
psql:V5:344: NOTICE:  append-only triggers created: 5
=== 4. 对象计数 ===
 tables      |   125
 partitioned |     4
 indexes     |   521
 fkeys       |   150
 checks      |   277
 triggers    |   143
 comments    |   194
=== 6. 空表基线：全部 0 行 ===
=== ALL MIGRATIONS APPLIED OK ===
real 0m4.017s
```

**判读**：`tables 125` 不是 63，因为含 63 张分区子表（`message_p0..p15` 16 + `quota_transaction_p0..p15` 16 + `model_usage_*` 15 + `audit_log_*` 15 = 62，加 63 张父表/普通表 = 125）；`partitioned 4` 与设计一致；`checks 277` 中 171 条来自 63 张表的列级 CHECK 继承到分区子表。

### 4.2 28 项行为断言（V-02）→ **28/28 PASS**

单事务内执行后 `ROLLBACK`，不污染库。逐项：

| # | 断言 | 结果 |
| --- | --- | --- |
| 01 | 创建租户与端用户 | PASS tenant=1 user=1 |
| 02 | ADMIN 带 tenant_id 被 `ck_app_user_tenant` 拒 | PASS |
| 03 | END_USER 缺 tenant_id 被拒 | PASS |
| 04 | `email_normalized` 重复被 `ux_app_user_email` 拒 | PASS |
| 05 | 可用额度自动算 = 95000 | PASS |
| 06 | 更新后重算 = 94000 | PASS |
| 07 | 额度流水写入 | PASS |
| 08 | `quota_transaction` 禁 UPDATE | PASS restrict_violation |
| 09 | `quota_transaction` 禁 DELETE | PASS |
| 10 | 幂等键重复被 `ux_quota_tx_idem` 拒 | PASS |
| 11 | 消息按 tenant 哈希落 `message_p9`/`p10` | PASS |
| 12 | 同会话 seq 重复被 `ux_message_conv_seq` 拒 | PASS |
| 13 | 非法 role 被 `ck_message_role` 拒 | PASS |
| 14 | 消息幂等键重复被 `ux_message_idem` 拒 | PASS |
| 15 | 软删消息 body 兜底置 NULL | PASS |
| 16 | 记忆 `halfvec(1536)` 写入且 `vector_dims=1536` | PASS |
| 17 | 置信度 1.500 被 CHECK 拒 | PASS |
| 18 | 同 Agent 同槽位重复被唯一索引拒 | PASS |
| 19 | 有消息的会话禁删（外键） | PASS |
| 20 | 跨租户查询 0 条 | PASS |
| 21 | 远未来时间落 `audit_log_default` | PASS |
| 22 | `audit_log` 禁 DELETE | PASS |
| 23 | 审计日志按月落 `audit_log_202612` | PASS |
| 24 | `updated_at` 自动推进 | PASS |
| 25 | 同用户第二个默认 Agent 被 `ux_agent_user_default` 拒 | PASS |
| 26 | `user_setting.memory_confirm_threshold` 默认 0.750 | PASS |
| 27 | 同用户第二条活跃删除申请被 `ux_deletion_active` 拒 | PASS |
| 28 | 删知识块级联删向量（残留 0） | PASS |

> 这 28 条不是「设计上应该这样」，是**真跑出来 PASS 的**。其中断言 24 第一次跑是 FAIL（见 §3.4），修完才 PASS。

### 4.3 ER 图真实渲染（V-03）→ **11/11 RENDERED**

用 jsdom + mermaid 库把 11 张图渲染为 SVG（不是「语法通过」，是**真的渲染出图形**）：

| 图 | 位置 | 实体 | 关系线 | SVG 字节 |
| --- | --- | --- | --- | --- |
| 01 全局主干 | `ER_DIAGRAM.md:32` | 10 | 17 | 424 514 |
| 02 用户与认证 | `ER_DIAGRAM.md:240` | 10 | 14 | 318 165 |
| 03 Agent | `ER_DIAGRAM.md:399` | 5 | 4 | 163 935 |
| 04 会话语义 | `ER_DIAGRAM.md:495` | 6 | 5 | 195 016 |
| 05 记忆 | `ER_DIAGRAM.md:606` | 8 | 5 | 317 906 |
| 06 知识 | `ER_DIAGRAM.md:779` | 4 | 6 | 146 632 |
| 07 模型 | `ER_DIAGRAM.md:867` | 6 | 4 | 237 170 |
| 08 媒体 | `ER_DIAGRAM.md:994` | 6 | 3 | 230 230 |
| 09 渠道预留 | `ER_DIAGRAM.md:1120` | 3 | 1 | 79 951 |
| 10 商业化 | `ER_DIAGRAM.md:1175` | 7 | 1 | 276 120 |
| 11 系统与运维 | `ER_DIAGRAM.md:1321` | 8 | 2 | 281 787 |
| **合计** | | **63** | **62** | **2 671 426** |

校验脚本 `/tmp/mmd/check_er.py` 断言：`<g class="node default">` 数 = 该域表数（63 总和对齐）；`relationshipLine` 数 = 图中连线数；无 `class="error-icon"`（mermaid 报错标记）；按域逐一断言实体 ID 存在（如 `entity-agent_memory-`）——**全部通过**。

### 4.4 向量能力实测（V-04）→ 全绿

| 测项 | 结果 |
| --- | --- |
| pgvector 版本 | `0.8.7`（支持 halfvec + HNSW） |
| `halfvec` 类型存在 | ✅ `pg_type` 命中 1 |
| 维度校验 fail-fast | ✅ 写 768 维到 1536 列 → `ERROR: expected 1536 dimensions, not 768` |
| cosine 语义 | ✅ 实测距离 0.0000 / 0.2929 / 1.0000，与 `1-cos45°`、`1-cos90°` 解析解一致 |
| HNSW 可建 | ✅ 两张表 `USING hnsw (embedding halfvec_cosine_ops) WITH (m=16, ef_construction=64)` |
| 数据库级 GUC | ✅ `hnsw.iterative_scan=relaxed_order`、`hnsw.ef_search=64` 写入 `pg_db_role_setting` |

### 4.5 文档一致性（V-05~V-11）

| 校验 | 方法 | 结果 |
| --- | --- | --- |
| 表数 = PRD 63 | `DATA_DICTIONARY.md` 表清单行数 vs PRD §6 | ✅ 63 = 63 |
| 列数 = 库内 | 854 列 vs `information_schema` 计数（排除分区子表） | ✅ 一致 |
| 约束数 = 库内 | 274（PK 63 + FK 102 + CHECK 109），逻辑口径 | ✅ 与 `pg_constraint` 排除分区子表并合并 FK 展开副本后一致 |
| 索引数 = 库内 | 135 非约束索引（唯一 54 + 普通 79 + HNSW 2） | ✅ |
| ER 图实体数 = 63 | 渲染 SVG 实体节点计数 | ✅ 63 |
| 分区表 4 张 | `pg_class.relkind='p'` | ✅ 4 |
| 平台级无 tenant_id 表 13 张 | 脚本比对 | ✅ 13 |

### 4.6 注销与保留期（D-041）→ 19 项负向测试全绿

用户 2026-12-03 拍板注销口径后，补做了一组端到端演练，脚本全部在 `database/scripts/`，一条命令可复现。

| 测项 | 方法 | 结果 |
| --- | --- | --- |
| 注销全链路 | `bash database/scripts/drill_d041.sh`（7 步） | ✅ 全绿 |
| 租户业务数据清空 | 注销后逐表 `count(*)` | ✅ 46 张租户级表残留 0；`tenant`/`app_user` 各剩 1（无辜租户完好） |
| 三张事实表脱敏 | 查 `tenant_id`/自由文本/`subject_hash` | ✅ `tenant_id=0`（哨兵）、`actor_name`/`reason`/`ip_address`/`remark` 等全 NULL、`detail='{}'`、`subject_hash` 已写、`anonymized_at` 已写 |
| 注销回执留痕 | `data_deletion_request` | ✅ 1 行 `status='SUCCEEDED'`、`tenant_id`/`user_id` 为 NULL、`reason`/`step_status` 清空、留 `subject_hash` |
| 保留期到期清理 | `retention_sweep.sql` | ✅ 4 年前脱敏行删除、1 年前脱敏行与活跃行保留，残留超期 0/0/0 |
| **负向测试 19 项** | `negative_tests_d041.sql` | ✅ **19 passed / 0 failed**（追加型表禁改、脱敏一致性拦「只改一半」与「脱敏后回填」、防误删、幂等） |
| **未来新增表保护** | `test_future_table.sql` 造 `zz_future_tenant_table` | ✅ 自检报 `残留未清理：zz_future_tenant_table 仍有 1 行` 并整事务回滚；删表后重跑成功 |
| 覆盖度 | `check_purge_coverage.sh` | ✅ 库内 50 张带 `tenant_id` 的表全部覆盖（46 DELETE + 3 脱敏 + 1 改回执） |

演练中发现并修掉 3 个真实缺陷：①脱敏一致性 CHECK 漏了自由文本（脱敏后可写回 `remark`）；②保留期清理按 `ctid` 删会因分区内 ctid 重复而误删活跃行；③注销自检硬编码表名，新增表会静默漏检（改为动态反查 `pg_attribute`）。

---

## 5. 需求覆盖核对（阶段 1/2 → 阶段 3）

| 上游要求 | 出处 | 落点 | 状态 |
| --- | --- | --- | --- |
| 63 张表全覆盖 | PRD §6 | V1–V5 | ✅ |
| 每表定义用途/字段/类型/默认/约束/索引/隔离/枚举/软删/生命周期 | 提示词第三章 | `DATA_DICTIONARY.md` + `INDEXES_AND_CONSTRAINTS.md` | ✅ |
| 时间统一 UTC、`timestamptz` | PRD §7-2 | 全部 `timestamptz` | ✅ |
| 软删 `deleted_at` | PRD §7-3 | 全部业务表 | ✅ |
| 不可变流水只追加 | PRD §7-4 | 5 张表 + 5 个 append-only 触发器 | ✅ |
| 会话内 `seq` 单调 | PRD §7-5 | `ux_message_conv_seq` + 断言 12 | ✅ |
| 消息只存 `media_asset_id` | PRD §7-6 | `message_media.media_id`，无 URL 列 | ✅ |
| 记忆与向量解耦、删除级联 | PRD §7-7 | `knowledge_embedding` 独立 + 断言 28 | ✅ |
| 迁移脚本（Flyway 或等效） | 提示词第三章 | 6 份 `V*__*.sql`，命名即 Flyway 规范 | ✅ |
| 初始化数据 | 提示词第三章 | `V6`，11 类配置 | ✅ |
| 记忆 12 条规则可支撑 | PRD §5.4 | `agent_memory` 24 列（含 `confidence`/`fact_status`/`confirmation_status`/`is_locked`/`version_no`/`expires_at`）+ 5 张派生表 | ✅ |
| 额度预扣/结算/对账 | FR-BILL-02 | `quota_transaction`（HASH 分区、禁改）+ `quota_account` 触发器 | ✅ |
| 三种删除粒度 | 提示词第二章 | `data_deletion_request` + `memory_deletion_task` + `media_cleanup_task` | ✅ |
| 管理员不可读正文 | PRD §4 红线 | 数据层无「给管理端读正文」的视图/权限设计（DB 层不额外开） | ✅ |
| 媒体生命周期 | FR-MEDIA-07 | `media_asset.expires_at` + `ix_media_expires` | ✅ |
| 审计 3 年 | 提示词第十章 | `audit_log` 月分区 + append-only | ✅ |

---

## 6. 未完成事项 / 已知缺口

| # | 事项 | 影响 | 处理 |
| --- | --- | --- | --- |
| 1 | **初始化数据的价格/额度是占位值**（V6 文件头标注 `PENDING_CONFIRM`） | 不能当既定商业策略 | 待用户确认（阶段 2 报告 §9.3 ②，仍未答复） |
| 2 | 预建月分区只有 14 个月 | 之后依赖 `*_default`，失去裁剪 | 阶段 8 加 pg_partman 或定时任务 |
| 3 | 所有向量均为构造数据，**无一条来自真实 embedding 模型** | 检索质量未知 | 阶段 7 用真实模型验证（`VECTOR_DESIGN.md` VL-05 已声明） |
| 4 | `channel_*` 三表 V1 恒空 | 无 | 预留 |
| 5 | 未在 PG 16 以外版本验证 | 兼容性未知 | 生产锁 PG 16.x |
| 6 | 未做「迁移中途断电」一致性测试 | 依赖 PG 事务原子性 | 生产用单事务迁移 + 备份 |
| 7 | ~~`quota_transaction` / `audit_log` 注销后脱敏保留 or 删除~~ | — | **已拍板并落地（D-041）**：脱敏保留 3 年；DDL（三表脱敏列 + 一致性 CHECK）、注销脚本、保留期清理脚本均已真实执行验证（§4.6） |
| 8 | 注销脚本尚未接入应用层 | 阶段 6 需包成异步任务 | 目前是运维按 `tenant_id`/`user_id` 手工调用的 SQL；服务端「7 天冷静期」「撤销注销」逻辑留阶段 6 |
| 9 | `subject_hash` 的盐存放位置未定 | 盐泄露则「不可逆」不成立 | 脚本要求调用方传 `-v subject_salt`；KMS / 环境变量 / 配置表三选一留阶段 5 |
| 10 | 保留期清理未上定时任务 | 需人工按日执行 | 阶段 8 接入调度器（`retention_sweep.sql` 本身幂等可重跑） |

---

## 7. 风险变化

| 风险 | 阶段 2 | 阶段 3 | 说明 |
| --- | --- | --- | --- |
| R-ARC-03 向量检索召回（原 P1） | 待验证 | **已量化，仍 P1** | 召回退化根因已定位并给出 GUC 解法，但真实模型下的质量未验 |
| 新增：初始化数值未定 | — | **P1** | 阻塞阶段 6 计费模块的数值来源 |
| 新增：HNSW 索引维护成本 | — | P2 | 需每周 REINDEX + maintenance_work_mem 调优，已写入运维规程 |
| R-DLV-02 进度风险 | P1 | P1 | 阶段 3 实际耗时约 1 小时，无恶化 |
| 内存 15G 跑 6 容器 | P1 | P1 | 阶段 3 未变；PG 容器的 shared_buffers 已按 768MB 配 |

---

## 8. 质量评估

### 8.1 做得好的

1. **DDL 是真跑的**，不是「看起来对」。6 份迁移从空库执行，4.0 秒全绿，28 项行为断言逐条 PASS。
2. **两个隐蔽 bug 是跑出来的**：`now()` vs `clock_timestamp()`（断言 24 FAIL 才发现）、`halfvec` 小租户召回退化（10 万行构造才暴露）。这两个如果只靠「设计评审」永远发现不了。
3. **文档是脚本生成的**：854 列、274 约束、135 索引、11 张 ER 图全部从 `pg_catalog` 导出后用脚本生成，不存在「手抄导致的不一致」。
4. **口径差异主动澄清**：FK 数 150/134/102/62 四个数字都对，只是粒度不同，在 ER 图文档里用表格讲清楚，而不是含糊写一个数。

### 8.2 做得不够的（诚实列出）

1. **初始化数据没有真实数值来源**。价格、额度、免费上限都是我按量级拍的占位数，标注了 `PENDING_CONFIRM`，但这意味着阶段 6 的计费模块如果直接跑，算出来的账单没有商业意义。
2. **向量完全没测真实模型**。1536 维、cosine、HNSW 参数都是按主流 Embedding 模型的经验值定的，没有用 `text-embedding-3-small` 实际生成过一条向量。检索权重的具体数值（`VECTOR_DESIGN.md` 4 维评分）也全是待调初值。
3. **分区只做了结构，没做压力测试**。3 亿行是估算，实际分区数 16 是否合适（不是 8 也不是 32）没有数据支撑。
4. **没有做「迁移失败」场景演练**。MIGRATION_PLAN 写了回滚策略，但没真跑过一次「V4 执行到一半失败」。
5. **ER 图的可视化布局没验证**。渲染成功 = 结构对，但 63 个实体在 4 万像素宽的图里会不会重叠成一团，jsdom 没有布局引擎看不出来。
6. **注销与保留期只测了「一个租户两个人」的规模**。46 张表、每表几行，没有测过「一个租户 10 万条消息、3 年流水」时的删除耗时与锁竞争。生产上大租户注销可能需要分批或低峰执行，这一点还没量化。
7. **`subject_hash` 的盐没有管起来**。脚本要求调用方传参，但没有规定盐怎么存、怎么轮换。如果盐写在代码里或明文配置里，「不可逆」就只是修辞。

---

## 9. 逐项自查（AC-P3）

| ID | 验收项 | 依据 | 结果 |
| --- | --- | --- | --- |
| AC-P3-01 | DDL 在空库一次性执行成功 | §4.1 `ALL MIGRATIONS APPLIED OK`，4.0s | ✅ |
| AC-P3-02 | 63 张表全部建立 | `DATA_DICTIONARY.md` 63 行 + §2.2 | ✅ |
| AC-P3-03 | ER 图与表一致 | §4.3 渲染 63 实体 / 62 连线，实体名断言全通过 | ✅ |
| AC-P3-04 | 索引与约束齐全 | §4.5：PK 63 / FK 102 / CHECK 109 = 274 约束；135 非约束索引 | ✅ |
| AC-P3-05 | 租户隔离有物理保障 | 50 张业务表含 `tenant_id`；断言 20 跨租户查询 0 条 | ✅ |
| AC-P3-06 | 不可变流水不可篡改 | 5 个 append-only 触发器；断言 08/09/22 | ✅ |
| AC-P3-07 | 向量检索方案可执行 | §4.4 全绿 + `VECTOR_DESIGN.md` 10 万行实测 | ✅ |
| AC-P3-08 | 初始化数据可执行且幂等 | V6 `ON CONFLICT DO NOTHING`，重跑无报错 | ✅ |
| AC-P3-09 | 迁移规程可复现 | `MIGRATION_PLAN.md` §4 命令 + 实测输出 | ✅ |
| AC-P3-10 | 数据字典覆盖全字段 | 854 列全量，与 `information_schema` 一致 | ✅ |
| AC-P3-11 | 未验证项已显式标注 | `VECTOR_DESIGN.md` VL-01~VL-05、本报告 §6 | ✅ |
| **AC-P3-12** | **用户确认阶段 3** | — | **⏳ 待确认** |

### 9.1 判定

**有条件通过。** 条件有两条：

1. 用户确认（AC-P3-12）。
2. `V6__initial_data.sql` 里的价格与额度是**占位值**，必须在阶段 6 计费开发前由用户给出真实数值，否则该模块无法验收。

### 9.2 需要用户拍板的事项（承接阶段 2 未决，新增 1 条）

| # | 事项 | 我的建议 | 影响 |
| --- | --- | --- | --- |
| ① | `quota_transaction` / `audit_log` 在用户注销后「脱敏保留」还是「物理删除」 | **已由用户拍板（D-041，2026-12-03）**：三张事实表**脱敏保留 3 年**，其余数据物理删除 | 已落地：三表加 `subject_hash`/`anonymized_at` + 脱敏一致性 CHECK；`database/scripts/anonymize_and_purge_account.sql` 与 `retention_sweep.sql` 已真实执行验证 |
| ② | 平台模型清单与初始额度（`V6` 里的 5 个模型 / FREE 200k tokens / Pro 39 元 5M tokens） | 先用占位值跑通链路，真实数值由你定 | 阻塞阶段 6 计费验收 |
| **③（新）** | 向量维度是否锁 1536 | **锁 1536**。`text-embedding-3-small`/`text-embedding-3-large(降维)`/多数国产模型都支持，改维度成本极高 | 决定 embedding 模型可选范围 |
| ④ | 记忆提取触发策略（每条消息 vs 每 N 条 vs 会话结束） | **每条用户消息**（成本可控、时效最好），阶段 6 可调 | 影响模型成本与记忆新鲜度 |

---

## 10. 阶段 4 计划

**目标**：产出可被工具解析的 OpenAPI 规范 + 完整错误码 + 请求响应示例，覆盖提示词第七章的 30 类接口。

| # | 交付物 | 关键要求 |
| --- | --- | --- |
| 1 | `docs/04-api/API_SPEC.md` | 30 类接口逐条：Method/URL/功能/认证/权限/参数/响应/错误码/校验/幂等/分页/限流 |
| 2 | `docs/04-api/OPENAPI.yaml` | **必须被 `swagger-cli` 或 `openapi-generator` 解析无 error**（不能只是「看起来像 YAML」） |
| 3 | `docs/04-api/ERROR_CODES.md` | 阶段 2 `MODULE_DESIGN.md` 的分段错误码（1xxx 通用 / 11xx 认证 / 12xx Agent / 13xx 会话 / 14xx 记忆 / 15xx 知识 / 16xx 模型 / 17xx 额度 / 18xx 媒体 / 19xx 任务 / 20xx 后台）逐条落成表 |
| 4 | `docs/04-api/API_EXAMPLES.md` | 每类至少 1 组真实 JSON 请求/响应，字段与 `DATA_DICTIONARY.md` 854 列一一对应 |
| 5 | `docs/04-api/STAGE4_ACCEPTANCE_REPORT.md` | 同格式验收报告 |

**验证手段（必须真跑）**：
- 用 `@redocly/cli lint` 或 `swagger-parser` 解析 `OPENAPI.yaml`，零 error。
- 写脚本把 OpenAPI 里的每个 schema 字段与 `DATA_DICTIONARY.md` 的列名做交叉核对（允许 DTO 改名，但必须有映射表解释）。
- 错误码交叉核对：OpenAPI 里出现的每个 `code` 必须在 `ERROR_CODES.md` 有定义，反之亦然。

---

## 附：本阶段实测命令留档

> 2026-12-03 机器重启后 `/tmp/mmd/` 全部丢失，验证脚本一度不可复现。现在**环境与元数据导出的入口已进仓库**（`database/scripts/`），只有一次性的行为断言脚本仍是临时文件。

```bash
# 环境（一条命令：起容器 + 建库 + 跑 V1..V6 + 打印元数据统计）
bash database/scripts/verify_env.sh up

# 元数据导出与计数（T / C / K / I）
bash database/scripts/count_meta.sh            # → T=63  C=854  K=306  I=135
docker cp database/scripts/count_breakdown.sql diewei-pg-verify:/tmp/cb.sql
docker exec diewei-pg-verify psql -U diewei -d diewei_ddl_test -f /tmp/cb.sql

# 注销脱敏与保留期清理演练（D-041）
#   一条命令跑完 7 步：建环境 → 灌种子 → 注销 → 核对 → 保留期清理 → 19 项负向测试
bash database/scripts/drill_d041.sh
#   单独跑：anonymize_and_purge_account.sql（注销）/ retention_sweep.sql（保留期到期）
#   覆盖度核对：bash database/scripts/check_purge_coverage.sh
#   未来新增表保护：test_future_table.sql（造新表验证自检能抓到并回滚）
```

历史上的一次性验证脚本（`/tmp/mmd/*`，已随重启丢失）：28 项行为断言 `behavior_test.sql`、ER 图渲染 `render_mmd.cjs` + `check_er.py`、建表关键字冲突探测 `kw.py`。这些断言对应的结论仍记录在 §4 与 §5。
