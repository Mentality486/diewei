# PROJECT_PROGRESS — DIEWEI 进度真相源

> 本文件是进度的**唯一真相源**。每轮工作结束必须更新：做了什么 / 没做什么 / 下一步。
> 任何 Agent 接手项目时，先读本文件恢复到当前状态，不得从零开始。

**最后更新**：2026-12-09（**个人自定义 Key（D-168）见 §五之二十七**；**阶段 6 第 10 批：后台 Web 前端 39 页见 §五之二十二**；阶段 6 收尾补丁 B1b + R-OPS-02 + R-EXT-09 见 §五之十九；第 11 批 App 补页面见 §五之十八；第 12 批 App 剩余页面见 §五之二十；账号数据导出见 §五之二十一；**阶段 8 部署上线 + 备份恢复演练见 §五之二十三**；**阶段 7 E2E 全量真跑见 §五之二十六**；**个人自定义 Key 见 §五之二十七**；**App 全局 UI/UX 收敛见 §五之二十八（D-169）**；**App 二级页 UI/UX 打磨见 §五之二十九（D-170）**；**成长页版本对比/退回入口见 §五之三十（D-171）**；**记忆冲突合并/待确认卡片信息见 §五之三十一（D-172）**）
**当前阶段**：阶段 6（模块开发）第 9 批 **已完成**（51 新增后台端点 + RBAC + 管理员会话，冒烟 319/319、门禁十组全绿）；**B1b 四路并发 `PASS=23`（D-145）**、**R-OPS-02 邮件开通闭环 `PASS=22`（D-148~D-150）**、**R-EXT-09 embedding 测试诚实化（D-151）** 均已完成；App 第 11/12 批 + 导出补批、**后台第 10 批前端 39 页** 均已完成
**下一阶段**：**第 10 批（后台 Web 前端）已完成**——26 个新视图 + 8 个 api 模块，38 文件 `+4976/−53`，`pnpm build` 0 TS 错误（D-154~D-158，见 §五之二十二；3 页因无后端端点诚实跳过、C-1~C-3 契约缺口已按用户指示补齐、C-4 待定夺）；第 12 批 App 剩余页面与账号数据导出已完成（§五之二十/二十一）；**阶段 8 部署上线 + 备份恢复演练已完成**（生产编排六服务 healthy + 备份恢复演练 18/18 + 交付文档，见 §五之二十三 / D-159）；**阶段 8 运维补强（WAL 归档 + monitor.sh + basebackup，D-164）已完成**；**阶段 7 E2E 全量真跑完成**（13/13 场景 PASS、1058 断言 0 失败，见 §五之二十六 / D-167）。**剩余**：外部依赖项（embedding 真实上游、ASR/TTS 供应商、支付真实商户、多实例 HA）待上游/商户接入后复验；**App 二级页 UI/UX 打磨已完成（记忆/成长/知识/我的，§五之二十九 / D-170）**；**成长页人格版本「对比 + 退回」入口打磨已完成（§五之三十 / D-171）**；**记忆冲突「合并」入口 + 待确认卡片可信度已完成（§五之三十一 / D-172）**；待用户确认进入下一阶段

---

## 一、阶段总览

| 阶段 | 内容 | 状态 | 出口条件 | 确认状态 |
| --- | --- | --- | --- | --- |
| 1 | 需求分析 + PRD | ✅ 完成 | docs/01-product 齐备 | ✅ 用户已确认（m00209） |
| 2 | 系统架构设计 | ✅ 完成 | Mermaid 图 + 选型理由 | ✅ 用户已确认（m00552） |
| 3 | 数据库设计 | ✅ 完成 | 空库一次性执行成功 | ⏳ 等待用户确认 |
| 4 | API 设计 | ✅ 完成 | OpenAPI 可解析 | ⏳ 等待用户审核 |
| 5 | 工程结构落地 | ✅ 完成 | 编译/构建/analyze/compose 通过 | ⏳ 等待用户审核 |
| 6 | 模块开发（11 批） | 🟡 进行中（8/11 批） | 每批 DoD 通过 | — |
| 7 | 集成测试 + 业务闭环 | ⬜ 未开始 | E2E 13 条全绿 | — |
| 8 | 部署上线 + 交付 | ⬜ 未开始 | 备份恢复演练通过 | — |

---

## 二、阶段 3 完成明细

### 2.1 产出文件（11 个，7922 行，403 KB + 验证脚本 22 个 1330 行）

**迁移脚本 `database/migrations/`（6 份 2650 行）**

| 文件 | 行数 | 内容 |
| --- | --- | --- |
| `V1__extensions_and_identity.sql` | 329 | `vector` 扩展、2 个公共函数、用户与认证域 **10 表** |
| `V2__agent_and_conversation.sql` | 347 | Agent 域 **5 表** + 会话语义域 **6 表**（`message` HASH 分区） |
| `V3__memory_and_knowledge.sql` | 419 | 记忆域 **8 表** + 知识域 **4 表**（含 `halfvec` 向量列） |
| `V4__model_media_channel_billing.sql` | 785 | 模型 **6** + 媒体 **6** + 渠道 **3** + 商业化 **7 表**（`model_usage`/`quota_transaction` 分区）+ 脱敏列与 `ck_*_anonymized`（D-041） |
| `V5__system_and_triggers.sql` | 395 | 系统与运维域 **8 表**（`audit_log` 分区）+ 4 类触发器 + `audit_log` 脱敏列（D-041） |
| `V6__initial_data.sql` | 375 | 6 角色 / 21 权限 / 68 映射 / 3 Provider / 5 模型 / 18 能力 / 2 套餐 / 11 计费 / 4 积分 / **34 配置**（含 4 个保留期键，D-041） |

**设计文档 `docs/03-database/`（6 份 5272 行）**

| 文件 | 行数 | 内容要点 |
| --- | --- | --- |
| `ER_DIAGRAM.md` | 1502 | **11 张 Mermaid ER 图**（1 全局主干 + 10 分域，63 实体 / 62 连线），脚本从 `pg_catalog` 生成、jsdom 真渲染 11/11；§0 读图约定 + 外键四口径说明（150/134/102/62）；§12 被引用超热度；§13 ER-01~ER-08 核对 |
| `DATA_DICTIONARY.md` | 1454 | **63 表 / 854 列全量**（类型 / 可空 / 默认值 / 列注释）+ §0.1 `user`→`app_user` 映射 + §0.2 通用列约定 + §0.3 **平台级 13 表无 `tenant_id`** + §0.4 分区表说明 |
| `INDEXES_AND_CONSTRAINTS.md` | 1265 | **274 约束**（PK 63 / FK 102 / CHECK 109）+ **135 索引**（唯一 54 + 普通 79 + HNSW 2），逐表含完整 `indexdef`；§1 索引六条规则 IX-01~IX-06 |
| `VECTOR_DESIGN.md` | 447 | 维度 1536 的取舍、`halfvec` vs `vector` 体积实测、**10 万行小租户召回退化**（本次最重要发现）、HNSW 参数、写入维护、容量推算 190 GB、VL-01~VL-05 |
| `MIGRATION_PLAN.md` | 211 | 迁移清单与粒度理由、MG-01~MG-10 约定、三处非标准处理、零依赖复现命令、生产迁移规程、回滚策略、换向量维度、运维日常、MG-L01~MG-L06 |
| `STAGE3_ACCEPTANCE_REPORT.md` | 393 | 阶段目标 6 问、文件清单、3 项关键决策、验证记录 4 组、需求覆盖 15 行、未完成 7 条、风险变化、质量评估（4 好 5 不足）、AC-P3-01~12 自查、阶段 4 计划、命令留档 |

**验证脚本 `database/scripts/`（22 个 1330 行）**

| 文件 | 作用 |
| --- | --- |
| `verify_env.sh` | 一条命令起 `pgvector/pgvector:pg16` 容器并跑完 V1..V6（`up`/`down`/`psql`） |
| `drill_d041.sh` | D-041 全链路演练：建环境 → 灌种子 → 注销 → 核对 → 保留期清理 → 19 项负向测试 |
| `anonymize_and_purge_account.sql` | 注销主脚本（248 行）：脱敏三表 → 删 46 张业务表 → 动态零残留自检 |
| `retention_sweep.sql` | 保留期到期清理（189 行），按主键分批删，保守不自动 DROP 分区 |
| `negative_tests_d041.sql` | 19 项负向测试（追加型保护、脱敏一致性、防误删、幂等） |
| `test_future_table.sql` | 证明动态自检能抓到「阶段 4/5 新增的租户级表」 |
| `check_purge_coverage.sh` | 覆盖度核对：库内 50 张带 `tenant_id` 的表 vs 脚本 DELETE 清单 |
| `seed_d041_drill.sql` / `seed_retention_drill.sql` | 演练种子数据 |
| `dump_meta.sql` / `count_meta.sh` / `count_breakdown.sql` / `count_scopes.sql` / `count_idx.sql` | 元数据与统计口径核对（四个约束数字的来历） |
| `sum_doc_counts.py` | 解析 `DATA_DICTIONARY.md` 逐表行求和校验 |
| `show_cols.sh` / `show_checks.sh` / `list_tenant_tables.sql` | 写种子前核对列名、枚举取值、租户级表清单 |

### 2.2 关键数据库决策（D-035~D-041，详见 DECISION_LOG）

| 编号 | 决策 | 一句话理由 |
| --- | --- | --- |
| D-035 | 逻辑名 `user`，物理名 `app_user` | `user` 是 SQL 保留字，实测裸用报语法错（63 表探针：62 成功 / 1 失败） |
| D-036 | 记忆向量内嵌 `agent_memory.embedding`，不单独建表 | PRD 63 表清单无 `memory_embedding`；记忆与 chunk 生命周期不同 |
| D-037 | `hnsw.iterative_scan='relaxed_order'` + `ef_search=64` 库级固化 | 默认 off 下小租户召回恒为 1 条，加大 `ef_search` 无效 |
| D-038 | `updated_at` 用 `clock_timestamp()` | `now()` 返回事务开始时间，同事务两次更新不变（断言 24 实测 FAIL） |
| D-039 | 消息/额度 HASH(tenant_id)，用量/审计 RANGE(created_at) | 前者按租户删，后者按时间归档 |
| D-040 | 初始化价格与额度为占位值 `PENDING_CONFIRM` | 文档从未给出具体数字，禁止编造 |
| **D-041** | **注销：业务数据物理删除，`audit_log`/`model_usage`/`quota_transaction` 脱敏保留 3 年** | 全删则攻击者注销即抹痕、对账无据；原样留则「注销了还在留全量个人信息」。归属键置哨兵 0（因列 `NOT NULL` 且 `quota_transaction` 参与主键），自由文本全清，`subject_hash` 留不可逆关联 |

### 2.3 本阶段真实执行过的验证

| 验证 | 方式 | 结果 |
| --- | --- | --- |
| **空库一次性执行** | 重建 `diewei_ddl_test` → 按序 `psql -v ON_ERROR_STOP=1 -f` | **`ALL MIGRATIONS APPLIED OK`，4.0 秒** |
| 对象计数 | `pg_class` / `pg_constraint` 统计 | tables **125**（含 62 分区子表）、partitioned **4**、indexes **521**、fkeys **150**、checks **277**、triggers **143**、comments **194** |
| 逻辑表数 | `relkind='r'` 59 + `'p'` 4 | **63**，与 PRD 清单逐条对应 |
| **28 项行为断言** | 单事务 `DO $$` + `ROLLBACK`，`RAISE NOTICE 'PASS nn'` | **28/28 PASS**（含分区路由、幂等、软删兜底、级联、跨租户、append-only） |
| 分区落位 | 子表名清点 | `message` 16、`quota_transaction` 16、`model_usage` 15、`audit_log` 15 |
| 63 张表名关键字探针 | 逐表 `CREATE TABLE <name>` | 62 成功 / **`user` 失败** → D-035 |
| 分区表可行性 | HASH 16 区 + 自增主键 + 复合外键 + `EXPLAIN` | 全通过（跨分区唯一索引生效、分区裁剪只扫 `message_p7`） |
| pgvector 能力 | `CREATE EXTENSION` / `pg_type` / 维度校验 | **0.8.7**，`halfvec` 存在，写 768 维到 1536 列报 `expected 1536 dimensions, not 768` |
| cosine 语义 | 构造正交/45° 向量测距离 | 0.0000 / 0.2929 / 1.0000，与解析解一致 |
| **HNSW 体积** | 20000 行建索引测 `pg_relation_size` | `vector(1536)` **152 MB** vs `halfvec(1536)` **51 MB**（1/3） |
| **小租户召回退化** | 100100 行（大租户 10 万 + 小租户 100），`LIMIT 6` | `iterative_scan=off`：`ef_search` 10/40/100/200 **全部只召回 1 条**；`relaxed_order`/`strict_order`：**全部 6 条** → D-037 |
| GUC 库级固化 | `ALTER DATABASE ... SET` + 查 `pg_db_role_setting` | 生效（`relaxed_order` + `ef_search=64`） |
| **ER 图真渲染** | jsdom + mermaid `render()` → SVG + 结构断言 | **RENDERED 11/11**，SVG 合计 **2,671,426 字节**；实体数 63、连线圈数逐一核对、无 `error-icon`、11 组实体名断言全通过 |
| 元数据一致性 | `pg_catalog` 导出 vs 文档 | T=63 / C=854 / K=306（逻辑口径）/ I=135，与文档逐项一致 |
| 初始化数据 | `V6` 单独验证查询 | role 6、permission 21、role_permission 68、provider 3、definition 5、capability 18、plan 2、billing_rule 11、credit_rule 4、**system_config 34**（含 4 个保留期键）、channel_capability 0 |
| V6 幂等 | 重复执行 | `ON CONFLICT DO NOTHING`，无报错 |
| **注销全链路演练（D-041）** | `bash database/scripts/drill_d041.sh` 7 步 | **全绿**：注销后 `tenant`/`app_user` 各剩 1（无辜租户完好）、46 张租户级表残留 0、三张事实表按脱敏口径保留（`tenant_id=0` / 自由文本清空 / `subject_hash` 已写） |
| **负向测试（D-041）** | `negative_tests_d041.sql` 19 项 | **19 passed / 0 failed**：追加型表禁改、脱敏一致性 CHECK 拦「只改一半」与「脱敏后回填」、防误删、幂等 |
| **保留期清理（D-041）** | `retention_sweep.sql` + 种子 | 4 年前脱敏行删除、1 年前脱敏行与活跃行保留，残留超期 0/0/0 |
| **未来新增表保护** | `test_future_table.sql` 造 `zz_future_tenant_table` | 自检报 `残留未清理：zz_future_tenant_table 仍有 1 行` 并整事务回滚（租户/用户/Agent 均还在）；删表后重跑成功 |

### 2.4 本阶段主动发现并修复的真实缺陷

1. **`V2` 语法错误**：`COMMENT ON COLUMN conversation_summary.model_id IS '...'` 行尾漏分号，导致后续 `CREATE TABLE channel_message_mapping` 报 `syntax error at or near "CREATE"`。
2. **`V3` 索引重名**：`agent_memory` 与 `memory_source` 都建了 `ix_memory_source_msg` → 后者改名 `ix_memory_source_message`。
3. **`V3` 列定义位置错**：`layer_type` 被写在 CONSTRAINT 列表之后 → 移到 `confidence` 之后。
4. **`V4` 部分唯一索引不能做外键目标**：`REFERENCES subscription_plan (code)` 报 `there is no unique constraint matching given keys`（`code` 上是带 `WHERE deleted_at IS NULL` 的部分唯一索引）→ 改为 `plan_id BIGINT REFERENCES subscription_plan (id)`，保留 `plan_code` 普通列。
5. **`V4` 误留空语句**：删掉一行 `COMMENT ON COLUMN quota_account.tier INTEGER;`。
6. **`V6` CHECK 约束过严**：embedding 模型 `max_output_tokens=0` 撞 `ck_model_window`（要求 `> 0`）→ 改为 `(max_output_tokens > 0 OR model_type NOT IN ('CHAT','VISION'))`。
7. **`now()` 返回值误解**：`diewei_set_updated_at()` 用 `now()` 导致同事务内 `updated_at` 不变（断言 24 FAIL）→ 改 `clock_timestamp()`（D-038）。
8. **`V6` 注释数字错**：`system_config` 写 28 → 实测 30，改两处。
9. **ER 图生成器自身缺陷**：初版 `indent()` 空格拼接把整图压成一行、关系未去重、分区子表名未归一化（`message_media` 出现 16 条指向 `message_p0`…`p15` 的重复关系）→ 重写为脚本驱动 + `canon()` 归一化 + `(child, cols, parent)` 去重。
10. **`fkcount` 口径混乱**：FK 有 150 / 134 / 102 / 62 四个数字，初版文档只写「134」→ 在 `ER_DIAGRAM.md` §0 用表格讲清四个粒度的区别。
11. **`refresh_meta.sh` 未更新**：`meta.txt` 里 `ck_model_window` 是修复前的旧定义，文档生成前必须先重跑导出（已固化为流程）。
12. **脱敏一致性 CHECK 漏了自由文本**（D-041 演练发现）：`ck_quota_tx_anonymized` 初版只校验归属键，脱敏后仍可写回 `remark`（负向测试 T11 未拦住）→ 把 `remark`/`ref_id`/`operator_id` 纳入约束。
13. **保留期清理按 `ctid` 删会误删活跃行**（D-041 演练发现）：分区表的 `ctid` 只在单分区内唯一，超期行（`tenant_id=0` 落 `p0`）与活跃行（`tenant_id=1` 落 `p8`）的 ctid 恰好都是 `(0,1)`，导致 `quota_transaction` 多删 1 行 → 改为按主键 `(id, created_at)` / `(id, tenant_id)` 删。
14. **注销自检硬编码表名会静默漏检**：初版是 45 张表的固定清单，阶段 4/5 新增租户级表时脚本会「成功」但数据残留 → 改为从 `pg_attribute` 动态反查所有带 `tenant_id` 的表（实测检查 46 张），并用 `test_future_table.sql` 证明能抓到新表。

---

## 三、阶段 4 完成明细

### 3.1 交付文件（`docs/04-api/` 5 份 26199 行 / 793 KB + 工具链 5 份 4212 行 / 234 KB）

| 文件 | 行数 | 字节 | 内容 |
| --- | --- | --- | --- |
| `OPENAPI.yaml` | 15809 | 453636 | OpenAPI 3.0.3；125 路径 / 155 操作 / 222 schema / 3 公共参数 / 14 错误响应 / 2 安全方案 |
| `API_SPEC.md` | 5588 | 201169 | §0 通用约定（限流 19 条 / 幂等 7 类 / SSE 5 事件）+ §1 总览 + §2~§31 三十类逐条 14 项 + §32 数据模型 |
| `ERROR_CODES.md` | 398 | 36932 | 111 个业务码（11 区段）+ 框架级/任务结果/防御性三类豁免 + 按接口索引 |
| `API_EXAMPLES.md` | 3960 | 84377 | 155 个接口的 curl / 请求体 / 成功响应 / 常见错误 |
| `STAGE4_ACCEPTANCE_REPORT.md` | 444 | 35390 | 10 项验收结构、8 条真实缺陷、AC-P4-01~10 自查 |

| 工具（`tools/api/`） | 行数 | 作用 |
| --- | --- | --- |
| `api_errors.py` | 247 | 111 个错误码单一事实源 + `EXEMPT_CODES` |
| `api_schemas.py` | 1600 | 217 个 schema（42 枚举 + 175 对象），10 个 `doc_only` |
| `api_endpoints.py` | 1303 | 155 个端点 + 19 条限流策略 + 幂等语义补全表 |
| `gen_openapi.py` | 1011 | 一次渲染四份产物；内置四条一致性断言 + `--check` |
| `check_error_codes.py` | 50 | 跨文档错误码双向核对 |

### 3.2 关键设计决定（写进报告 §3，后续阶段须遵守）

1. **单一事实源 + 生成器**，不手写四份文档——手写必然漂移，`--check` 可机械判定。
2. **错误码双向校验**：接口用了的码必须已定义，定义的码必须被至少一个接口登记（豁免项逐条说明理由）。
3. **用户端游标分页不返回 total**（会话/消息是 3 亿量级，`COUNT(*)` 是纯浪费）；后台服务端分页返 `total`。
4. **`agent_draft` 不落库**（承接阶段 3），`/agents/drafts/**` 不实现，改为 `POST /personas/generate`（SSE，不扣额度）。
5. **`Idempotency-Key` 必填仅 4 个**：发消息、重生成、变更订阅、后台调额度；其余写接口逐条写明「靠唯一索引」或「故意非幂等」。
6. **越权统一 `1004 NOT_FOUND`**，`1003` 只用于缺权限码。
7. **`1603` 统一承接上游不可达/超时**（504），`1606` 是上游返回错误（502）。

### 3.3 验证结果

| 项 | 命令 | 结果 |
| --- | --- | --- |
| 生成 | `python3 tools/api/gen_openapi.py` | 155 接口 / 111 错误码 / 217 schema |
| 一致性 | `python3 tools/api/gen_openapi.py --check` | 四份产物与源数据逐字节一致 |
| 严格 lint | `npx @redocly/cli@latest lint` | **0 error 0 warning** |
| 交叉验证 | `npx @apidevtools/swagger-cli@4 validate` | valid |
| 错误码核对 | `python3 tools/api/check_error_codes.py` | 名字不匹配 0 处、未使用 0 个 |
| 契约完整性 | `_probe4.py` / `_probe5.py` | 84 个写接口幂等语义 0 空、28 个分页接口参数 28/28 齐全 |

### 3.4 本阶段修掉的 8 个真实缺陷

1. 28 个分页接口没有一个声明 `cursor`/`limit` 或 `page`/`size` → `_e()` 集中注入。
2. 39 个写接口的幂等语义为空 → 84 个写接口逐条声明，`assert` 保证无遗漏。
3. 通用 `CursorPage` 的 `items` 是 `any` → 按元素类型合成 14 个强类型包装。
4. 8 个已定义 DTO 无端点引用 → 逐个补 `body=`。
5. 注册接口描述引用不存在的 `tenant_member` 表 → 改为实测落库清单。
6. `AgentStatus`/`ConversationStatus` 取值撞车导致孤儿组件 → `F` 支持显式 `ref=`。
7. `SEQUENCE_DIAGRAMS.md` 两处错误码写错（`1603`/`1604`）→ 与生成器对齐。
8. `API_SPEC.md` 章节撞号（§1 总览 vs §1 认证）→ §1 总览 + §2~§31 + §32 数据模型。

### 3.5 工具链经验（阶段 5 复用）

- **四份文档不要手写**：改一处就要同步四处，且 `$ref` 悬空、组件孤儿这类问题人眼看不出来。
- **`@redocly/cli` 默认规则集是必要的**：自研 `validate()` 只能查「我想到的」，`nullable-type-sibling`、`spec-ref-siblings`、`no-unused-components` 都是引入严格 linter 后才暴露的。
- **OpenAPI 3.0 不允许 `allOf` 与 `nullable` 并存**：可空引用要么裸 `$ref`（接受丢弃兄弟属性），要么把 `nullable` 放进被引用的 schema 里。
- **无 data 的成功响应也要写 `type`**：`{"nullable": true}` 单独存在会被判 `nullable-type-sibling`。
- 环境缺 `pip`，Python 侧校验器装不上 → 用 `npx` 走 Node 生态；`pip` 的缺失已记入 §五。

---

## 四、阶段 5 完成明细

### 4.1 产出文件（三端工程 + 编排 + 文档，共 108 文件 / 12956 行）

**后端 `diewei-server/`（10 pom + 46 java = 3596 行）**

| 模块 | 文件 | 行数 | 内容 |
| --- | ---: | ---: | --- |
| `diewei-common` | 20 | 1668 | `ApiResponse`/`ErrorCode`(生成 112 码)/`BizException`/`RequestIdHolder`/`CursorPage`/`OffsetPage`/`PageQuery`/`ValidationDetail`/`TenantPrincipal`/`TenantContext`/8 枚举/`PermissionCode`(21 码)/`RequirePermission` |
| `diewei-domain` | 10 | 498 | `Tenant`/`AppUser`/`UserProfile`/`UserSetting`/`QuotaAccount` + 4 Mapper + `MessageStateMachine` |
| `diewei-security` | 8 | 657 | `JwtProperties`/`JwtTokenProvider`(双 audience 双密钥)、6 环过滤器、`FilterErrorWriter`、`SecurityConfig`(Argon2id) |
| `diewei-gateway` | 4 | 342 | `ModelGateway`、`ModelProviderAdapter`(3 协议)、`ChatChunk`、`ChatStream` |
| `diewei-application` | 1 | 26 | 用例层约定（事务边界、AR-06 禁令） |
| `diewei-api` | 1 | 175 | `GlobalExceptionHandler`（11 个 handler） |
| `diewei-admin` / `diewei-worker` | 0 | 0 | 仅 pom（未开始，非"完成"） |
| `diewei-boot` | 1 | 22 | `DieweiApplication` |
| 测试 | 1 | 208 | `ArchitectureTest`（AR-01~AR-08） |

**后台 `diewei-admin-web/`（18 文件 / 2319 行）**：`api/`(types/permissions/http/admin)、`stores/auth`、`router`(权限守卫)、`layouts/AdminLayout`、8 个页面（登录/总览/健康/用户列表/用户详情/账号/403/404）、`vite.config.ts` + `tsconfig.json` + `pnpm-workspace.yaml`。

**App `diewei-app/`（15 文件 / 1972 行）**：`app/`(组装 + `AppState` + 三态 `BootstrapView`)、`core/`(config/theme/error/network/storage)、`domain/models`、`data/repositories`、`features/auth|home`、`test/widget_test.dart`。

**编排 `docker/`（291 行）**：`docker-compose.yml`(174)、`Dockerfile`(67，两阶段 + 非 root uid 1001)、`.env.example`(50)。

**文档 `docs/05-engineering/`（4 份）**：`ENGINEERING_STANDARDS.md`(277)、`PROJECT_LAYOUT.md`(309)、`BUILD_REPORT.md`、`STAGE5_ACCEPTANCE_REPORT.md`。

**工具 `tools/codegen/`（1 个）**：`gen_java_errorcode.py`（从 `api_errors.py` 生成 Java 枚举，`--check` 逐字节比对）。

### 4.2 关键工程决策（D-049~D-055，详见 DECISION_LOG）

1. **错误码从 Python 源数据生成 Java 枚举**（D-049）：`tools/codegen/gen_java_errorcode.py` 单向生成 + `--check` 门禁。手抄 111 个码必然漂移。
2. **ArchUnit 规则放 `diewei-boot`**（D-050）：只有 boot 依赖全部 9 模块，同一 ClassLoader 才看得见所有类；放单模块里规则对空集合恒真、**静默失效**。配套 `requireSamples(pkg)` 先断言包下确有类。
3. **前端只登记已实现页面**（D-051）：41 页只做 8 页，未实现的**不登记路由**——登记空组件等于 `AGENTS.md` §5.1 禁止的"空文件冒充完成"，且会让 `pnpm build` 绿灯而跑起来白屏。
4. **`ApiClient` 单飞 refresh**（D-052）：refresh 是 ROTATED 轮换制，并发三个 401 各发一次会把新 token 用旧 token 判重放（1107）并**吊销该设备全部会话**——一次冷启动就能踢人下线。用 `Completer` 合并并发刷新。
5. **运行时 Swagger 关闭**（D-053）：`docs/04-api/OPENAPI.yaml` 是唯一真相源，运行时文档会造出第二真相源。
6. **对象存储镜像从 `minio/minio` 改为 `pgsty/silo`**（D-054）：MinIO 2025-10-23 停止发布社区版、Docker Hub 已下架、quay.io 需登录（401）。Silo 是社区维护分支，`entrypoint`/`cmd`/`MINIO_*` 变量全兼容。
7. **项目内自带 `.mvn/settings.xml`**（D-055）：用户全局 `settings.xml` 的私有 Nexus 配了 `<mirrorOf>*</mirrorOf>` 且不可达（`http://10.7.0.185:8081` 超时），导致 Maven 直接失败且不回落中央仓。项目内 `<mirrorOf>central</mirrorOf>` 指阿里云，**未改动用户全局配置**（仅备份）。

### 4.3 验证结果（七道门禁全绿，`database/scripts/gate_stage5.sh` 一键复现）

| # | 门禁 | 结果 |
| --- | --- | --- |
| 1 | `gen_java_errorcode.py --check` | ✅ 112 个码逐字节一致 |
| 2 | `gen_openapi.py --check` | ✅ 155 接口 / 111 码 / 217 schema |
| 3 | `mvn -q -B clean package` | ✅ rc=0，jar **62 MB**，62 个 class |
| 4 | `mvn -B test` | ✅ 8 tests / 0 failures / 1.441 s |
| 5 | `pnpm build` | ✅ rc=0，1712 modules，24 产物，`dist` 1.6 MB，4.72 s |
| 6 | `flutter analyze` | ✅ `No issues found!`（8.3 s） |
| 7 | `flutter test` | ✅ `+2: All tests passed!` |

**基础设施实测**：`docker compose up -d postgres redis minio` → 三容器 **healthy**（`diewei-postgres` 5432 / `diewei-redis` 6380→6379 / `diewei-minio` 9000-9001）；`docker compose config --quiet` 通过。

**Flyway 实跑**（`java -jar` 起 boot 连上述 PG）：6 个迁移全部 `success=t`，`information_schema.tables` 计数 **126**。

**接口探活**：`GET /actuator/health` → 200 `{"status":"UP"}`；`GET /api/v1/me` 无 token → 401；`GET /api/v1/nope` 无 token → 401（非 404，见 §4.4 第 5 条）。

### 4.4 本阶段发现的真实问题（10 条，均已处置或登记）

1. **`mvn test` 绿而 `mvn clean package` 红**（最隐蔽）：`ArchitectureTest` 用了 `DO_NOT_INCLUDE_JARS`，`mvn test` 时兄弟模块依赖是 `target/classes` 目录、扫得到；`package` 时已打 jar 被过滤成空 → 6 条规则报「规则样本为空」。删掉该选项后两者一致。**教训：只在一个 Maven 阶段成立的测试配置，必须两个阶段各验一次。**
2. **MinIO 镜像下架**：`pull access denied for minio/minio`。实测 `bitnami/minio`/`quay.io/minio` 均不可用，改用 `pgsty/silo`。
3. **`flutter analyze` 有 info 即非零**：9 条 `package:flutter/material.dart` 弃用 info + 2 条 `prefer_initializing_formals` + 3 条脚手架 `test/widget_test.dart` 的 error。逐条修到 `No issues found!`——出口条件「无 error」实际要「零 issue」。
4. **`SecurityConfig` 缺失导致 `Using generated security password`**：Spring Security 默认内存用户被装配。写显式配置关掉 basic/formLogin，`PasswordEncoder` 用 `Argon2PasswordEncoder(16,32,1,16384,2)`。
5. **401 优先于 404 是设计如此**：`AuthorizationFilter` 在 `DispatcherServlet` 之前拦下非公开路径，不向未认证者泄露「路是否存在」，与 1004 口径一致。
6. **宿主机 6379 被 Windows 侧 `redis-server`(PID 7468) 占用**：Docker Desktop 端口转发报 `/forwards/expose 500`。redis 宿主端口改 6380（可 `DIEWEI_REDIS_HOST_PORT` 覆盖）。
7. **`.env` 变量名与 `application.yml` 不匹配**：首版写 `DB_HOST`/`REDIS_HOST`，应用根本不读。改为 `DIEWEI_DB_URL`/`DIEWEI_REDIS_HOST` 等。
8. **`ErrorCode.METHOD_NOT_ALLOWED` 不存在**：契约 111 个业务码中无 405 对应码。不编造，改 `buildWithStatus(405, INVALID_PARAM, "不支持的请求方法", null)`。
9. **V5 迁移的 `WARN ... already a transaction in progress (25001)`**：V5 内部有显式 `BEGIN`，与 Flyway 事务叠加。不阻断（`success=t`），阶段 6 清理。
10. **pnpm 12 的构建白名单键名变更**：`package.json` 的 `pnpm.onlyBuiltDependencies` 失效，须写 `pnpm-workspace.yaml` 的 `allowBuilds`；用旧名会静默忽略并每次 install 报 `ERR_PNPM_IGNORED_BUILDS`。

### 4.5 对照契约修正的 7 处偏差（写代码时才暴露）

| # | 我按"常见做法"猜的 | 契约实际 |
| --- | --- | --- |
| 1 | 公开路径含 `/auth/password/reset-request`、`/auth/email/verify` | 真实为 `/verify-email`、`/resend-verification`、`/forgot-password`、`/reset-password` |
| 2 | access token 默认 2h | **900s** |
| 3 | 后台错误码只写 8 个，`2006`=`ADMIN_LOCKED` | 13 个，`2006`=`ADMIN_CANNOT_MODIFY_SELF` |
| 4 | 改密用 POST | **PUT** `/admin/me/password` |
| 5 | 用户状态可置 `LOCKED` | 枚举只有 `ACTIVE`/`DISABLED`（`LOCKED` 是登录失败自动触发的临时态） |
| 6 | 自造 `AdminUserDetail extends AdminUserListItem` 两层 | 列表与详情**共用** `AdminUserDto` |
| 7 | `revokeUserDevice` 第二参是设备指纹串 | 是设备**记录 ID**（`did`，number） |

**7 处没有一处是契约写错，全部是我猜的。** 结论：写代码时对照契约的成本，远低于上线后前后端各按自己理解实现再对账。

### 4.6 一项契约与 DDL 的真实冲突（→ **阶段 6 已由 D-056 定夺**）

- `app_user` 表**没有** `email_verified` 列，验证状态只能由 `status` 表达
- 但 `ck_app_user_status` 只允许 `ACTIVE/LOCKED/DISABLED/PENDING_DELETION`，**没有 PENDING**
- `API_SPEC.md:145-150` 要求注册后 `status='ACTIVE'` 且「验证邮箱后才能登录」
- `API_SPEC.md:186` 又说登录会返回 `1105 EMAIL_NOT_VERIFIED`

三者互斥：注册即 ACTIVE 则 1105 永不触发；要表达未验证则 DDL 缺状态值。

**结论（D-056）**：新增独立列 `app_user.email_verified BOOLEAN NOT NULL DEFAULT FALSE`（迁移 `V7__auth_slice_support.sql`），`status` 继续只表达账号生命周期。理由：契约的 `UserBrief` 本就有 `emailVerified: boolean`；`status` 塞 `PENDING` 会让登录判定歧义（LOCKED/DISABLED/PENDING_DELETION 都是「不能登录」）；验证状态是事实、账号状态是策略。详见 §五 5.2 与 `DECISION_LOG.md` D-056。**尚未做**：`API_SPEC.md:150` 的措辞仍是「置 `status='ACTIVE'`」，与实现不一致，已登记 `TODO.md`。

### 4.7 工程债与经验（阶段 6 起持续沿用）

- **`@Data` 禁用**：生成的 `equals/hashCode` 基于全部字段，`toString` 会把密码哈希打进日志。
- **手写 `@Select` 必须自己写 `deleted_at IS NULL`**：`@TableLogic` 只管 MyBatis-Plus 自生成语句。
- **架构门禁必须用两个 Maven 阶段各验一次**（见 §4.4 第 1 条）。
- **生成 Java javadoc 时 `{@code ...}` 与 Python f-string 花括号冲突**，一律字符串拼接。
- **涉及文件权限的 git 操作必须在 WSL 内执行**：Windows 侧经 UNC 读不到真实 POSIX 模式位，`core.filemode=true` 下会把 `100755` 误报为已修改。
- **`<mirrorOf>*</mirrorOf>` 把私有库变成单点**：一旦不可达整个构建死锁且不回落中央仓。

---

## 五、阶段 6 完成明细（第 1 批：认证纵向切片）

### 5.1 产出文件

| 分类 | 文件数 | 行数 | 说明 |
| --- | --- | --- | --- |
| `diewei-common` | 29 | 2396 | 端口 4 个（`MailSender`/`ExpiringStore`/`TokenIssuer`/`PasswordHasher`）、`PatchField`、`JsonbStringTypeHandler` 的宿主实体、工具 4 个（`Sha256`/`OpaqueTokens`/`Emails`/`Passwords`）、枚举 8 个 |
| `diewei-domain` | 26 | 1752 | 实体 10 个（含新增 `UserDevice`/`UserSession`/`CreditRule`/`Subscription`/`MailSendLog`/`AuditLog`）、Mapper 11 个、`MessageStateMachine` |
| `diewei-security` | 11 | 854 | `JwtTokenProvider`/`JwtTokenIssuer`/`Argon2PasswordHasher`/`RedisExpiringStore`/3 个过滤器/`SecurityConfig` |
| `diewei-application` | 23 | 1997 | `AuthService`(727 行)/`AuthTx`/`MeService`/`DeviceService` + 14 个 view record |
| `diewei-api` | 17 | 813 | 3 个 Controller（20 个端点）+ 12 个 DTO + `Identity` + `GlobalExceptionHandler` |
| `diewei-gateway` | 4 | 342 | 阶段 5 遗留，本批未动 |
| `diewei-boot` | 1 | 30 | 启动类（补 `@MapperScan`） |
| **main 合计** | **111** | **8184** | |
| **test** | **4** | **487** | `ArchitectureTest` + `PatchFieldTest` + `PasswordsTest` + `MessageStateMachineTest` |

- `database/migrations/V7__auth_slice_support.sql`（91 行）：`app_user.email_verified` 增列 + 条件索引 + 存量回填；`mail_send_log` 建表（12 列 / 4 约束 / 2 索引）。
- `database/scripts/`：`smoke_auth.sh`（228 行 / 23 组 36 条断言）、`gate_stage6_batch1.sh`（50 行 / 5 组门禁）、`check_migrations.sh`（重写为 V1–V7）。
- `docs/05-engineering/STAGE6_BATCH1_ACCEPTANCE_REPORT.md`。

### 5.2 关键决策（D-056~D-063，详见 `DECISION_LOG.md`）

| 编号 | 决策 | 一句话理由 |
| --- | --- | --- |
| D-056 | 邮箱验证状态用独立列 `email_verified`，`status` 只表达生命周期 | 验证是事实、状态是策略；混一列后改策略得先改事实 |
| D-057 | 新增 `mail_send_log`，不存验证码明文 | 写日志不可审计（会被轮转/采集/不进库），但读者是客服与运维 |
| D-058 | `BizException` 加 `payload` 进 `data` | 1103 的 `lockedUntil` 必须结构化，塞 message 客户端只能正则抠 |
| D-059 | PATCH 三态用自定义 `PatchField<T>` | `String`/`Optional` 都无法区分「缺省」与「显式 null」 |
| D-060 | `AuthTx` 独立 Bean，失败计数与会话吊销走 `REQUIRES_NEW` | 同事务会让「计数后抛 401」回滚，连续 5 次锁定永不触发 |
| D-061 | 端口接口放 `common`，实现放子模块 | 接口与实现同模块＝单测无法替换；现为 `application → common ← security` |
| D-062 | 注册赠送额度从 `credit_rule` 读，不硬编码 500 | 该值带 `PENDING_CONFIRM`，硬编码意味着用户确认后要改代码重发版 |
| D-063 | refresh 重放连坐用 `token_family_id` 而非设备维度 | 家族＝一条登录线的轮换链，误伤最小，且 `ix_user_session_family` 是现成索引 |

### 5.3 验证结果（五组门禁全绿，`database/scripts/gate_stage6_batch1.sh` 一键复现）

| # | 门禁 | 结果 |
| --- | --- | --- |
| 1 | `mvn -o -B test`（全 reactor） | 31 用例全绿：`PatchFieldTest` 5 / `PasswordsTest` 12 / `MessageStateMachineTest` 6 / `ArchitectureTest` 8 |
| 2 | `mvn -o -B clean package` | jar **64582798 字节（61.6 MB）** |
| 3 | 两份生成器 `--check` | `ErrorCode.java` 112 码一致；OpenAPI 155 接口 / 111 错误码 / 217 schema 一致 |
| 4 | `pnpm build` | `✓ built in 4.08s` |
| 5 | `flutter analyze` + `flutter test` | `No issues found!` + `+2: All tests passed!` |

**真实链路冒烟（`smoke_auth.sh`，36/36 断言通过）**：注册 → 重复注册 1101 → 弱密码 1001 → 未验证登录 1105 → 错误密码/不存在邮箱均 1002 → 登录 → access JWT（`exp-iat=900`，claims `tid/did/sid`）→ `/me` → 刷新轮换 → 重放旧票 1107 → 重放后新票 1106（整族已吊销）→ 会话列表 → 改资料/设置 → 设备注册/解绑（幂等）→ 登出后刷新 1106。落库核对：`user=1`、`session_rows=4`、`audit_rows=27`、`quota_tx=5`。

### 5.4 本批暴露并修掉的 3 个真实缺陷（只有真跑 PG 才会出现）

1. **Lombok 与手写 getter 冲突**：`@Getter` 为 `Boolean emailVerified` 生成 `getEmailVerified()`，我另写 `isEmailVerified()`，MyBatis 报 `Illegal overloaded getter method with ambiguous type for property 'emailVerified'`，**该实体的全部映射失效**（不是警告，每次插入都 500）。修法：改名 `hasVerifiedEmail()`。
2. **jsonb 列写 `String` 被 PG 拒**：`column "detail" is of type jsonb but expression is of type character varying`（`audit_log.detail` 与 `user_setting.extra`）。修法：新建 `JsonbStringTypeHandler`（`ps.setObject(i, param, Types.OTHER)`，不依赖 PGobject 以免编译期耦合驱动），挂 `@TableName(autoResultMap = true)` + `@TableField(typeHandler = ...)`。
3. **PATCH 三态失效（最隐蔽）**：只传 `themeMode` 时报 `fontScale 须在 0.85~1.50 之间`——缺席字段被当成「清空」。根因：Jackson 对 record 规范构造器的**缺席参数**走的是 `PropertyValueBuffer._findMissing` → `deser.getNullValue(...)`，只重写 `getNullValue` 会把「不传」与「传 null」压成同一个 `cleared()`。修法：补 `getAbsentValue` 返回 `null`。

**教训**：编译通过 + 单测通过 ≠ 可跑。涉及 ORM 映射与字段类型（尤其 JSONB、`Boolean` 字段的 getter 命名）的地方，必须真打一次库。

### 5.5 当前缺口（见 `TODO.md` 阶段 6 第 1 批遗留）

限流未实现（`RateLimitFilter` 是空占位，19 项策略未落地）；`admin`/`worker` 仍无纵向切片；`MeService.byokAllowed()` 恒 true（无 ConfigService）；`API_SPEC.md:150` 措辞与 D-056 冲突待修订；`mail_send_log` 只写不读。

---

## 五之二、阶段 6 完成明细（第 2 批：限流 + 会话安全加固）

### 5b.1 产出文件

| 分类 | 文件 | 说明 |
| --- | --- | --- |
| 生成器 | `tools/codegen/gen_rate_policies.py` | 从 `RATE_LIMITS` + `ENDPOINTS` 生成 `RateLimitPolicies.java`（19 策略 / 155 路由），带 `--check` |
| security | `ratelimit/{RateLimitPolicies,RateLimitProperties,RateLimiter,RateLimitFilter}.java`、`filter/ClientInfoFilter.java` | Lua 令牌桶 + 降级 + 过滤器 + 客户端信息采集 |
| common | `api/{ClientInfoHolder,ClientAddresses}.java` | ThreadLocal 载体；IP 解析与 UA 截断的唯一实现 |
| domain | `system/typehandler/InetStringTypeHandler.java` | `inet` 列以 `Types.OTHER` 绑定 |
| 迁移 | `database/migrations/V8__session_audit_columns.sql`（30 行） | `user_session` 增 `ip_address`/`user_agent` + 覆盖索引 |
| 脚本 | `database/scripts/gate_stage6_batch2.sh` | 五组门禁一键复现 |
| 测试 | `RateLimitPoliciesTest`(7) / `RateLimitFilterTest`(12) / `ClientAddressesTest`(9) | 28 个新用例 |

代码规模：main 111→**121 文件 / 8184→9527 行**；test 4→**7 文件 / 487→943 行**；用例 31→**59**（含 ArchUnit 8）。

### 5b.2 关键决策（D-064~D-065）

| 编号 | 决策 | 一句话理由 |
| --- | --- | --- |
| D-064 | 限流阈值从契约源数据生成 Java 策略表；Lua 令牌桶 + 本地降级 | 19 条策略分布在 155 个端点上，手抄必漂移；而限流数字错了是安全事故不是显示问题 |
| D-065 | 会话来源记在 `user_session` 而非 `user_device` | 一台设备可有多条会话，写在设备上会被最后一次覆盖；而「这条登录从哪来」是账号被盗后唯一能核对的线索 |

### 5b.3 验证结果（五组门禁全绿，`database/scripts/gate_stage6_batch2.sh` 一键复现）

| # | 门禁 | 结果 |
| --- | --- | --- |
| 1 | `mvn -o -B test` | 59 用例全绿（新增 7 + 12 + 9） |
| 2 | `mvn -o -B clean package` | jar **64613287 字节（61.6 MB）** |
| 3 | 三个 `--check` | 112 码 / **19 条策略** / 155 接口 111 错误码 217 schema 全一致 |
| 4 | `pnpm build` | `✓ built in 4.60s` |
| 5 | `flutter analyze` + `flutter test` | `No issues found!` + `+2: All tests passed!` |

**冒烟 48/48**（`smoke_auth.sh`，新增 12 条）：第 1 批 36 条全部保持通过，另加「限流第 1~5 次放行、第 6 次 429 + 1005 + `Retry-After: 720s`」「本次审计行 `request_id` 全部非空」「本次会话行 `ip_address` 全部非空」「IP 是合法地址而非 `unknown` 占位」「记录了 User-Agent（`curl/8.5.0`）」。会话列表实测返回 `ipAddress: "127.0.0.1"`。

### 5b.4 本批暴露并修掉的 4 个真实缺陷

1. **`audit_log.request_id` 全为 NULL**（39/39）：`AuthService.audit` 没设该字段。修法：在 `AuthTx.logAudit`/`logMail` 统一补，不让每个调用方各写一遍。
2. **`inet` 列不能按 VARCHAR 绑定（最重要）**：`column "ip_address" is of type inet but expression is of type character varying`，登录直接 500。而且 `AuditLog` 原注释「INET 类型，写字符串即可由 PG 隐式转换」**本身就是错的**——只是从没写过非 null 值才没暴露。修法：`InetStringTypeHandler`（`Types.OTHER`）。
3. **迁移没跑，因为 jar 是旧的**：jar 打于 09:51，V8 建于 09:58。教训：改完迁移必须重新打包再冒烟。
4. **限流计数跨运行累积**：`auth.register` 10 次/小时/IP，连跑两轮第 2 轮必失败。修法：开测前清 `diewei:rl:*`（不 FLUSHDB）。

另修生成器尾随逗号缺陷（`List.of(...)` 不接受 `),`）与 `actuator/health` 的瞬时 503（改为轮询 15 秒）。

### 5b.5 当前缺口

`chat.stream` 的 3 并发与实例信号量 150 未实现（需「占用+释放」生命周期，留对话批次）；限流主体在令牌解析失败时回落 IP（NAT 后共桶）；本地降级桶无跨实例一致性；存量会话 IP/UA 为 NULL 且无法补（MG-L08）；`mail_send_log` 只写不读；`isDeliverable()` 未做启动强校验。

---

## 五之三、演示链路拉通（阶段 6 第 2 批后，非新增批次）

用户问「该项目能跑起来演示吗」，因此把端到端链路真跑了一遍，并留下可复现的脚本与截图证据。**这不是新阶段，是对已有交付的验证**。

### 5c.1 新增脚本（4 个）

| 脚本 | 职责 |
| --- | --- |
| `database/scripts/start_demo.sh` | 后端 8080：杀旧实例→轮询等端口释放→起 jar→探活（进程存活 + 端口在听 + health 200 三者同时成立）→ 自检登录/`/me`/会话/限流 |
| `database/scripts/build_web.sh` | `flutter analyze` → `flutter test` → `flutter build web --dart-define=API_BASE_URL=...` → 核对产物里真有中文字体 |
| `database/scripts/serve_web.sh` | 前端 8081：`python3 -m http.server`，探活 index / main.dart.js / 字体三项 |
| `database/scripts/shot_login.sh` + `cdp_login_shot.py` | 无头 Edge + CDP 驱动真实登录并逐步截图 |

### 5c.2 修掉的两个真实缺陷（都只在 Web 端出现，App 端测试覆盖不到）

1. **Web 端中文豆腐块**。根因：CanvasKit **不读系统字体**，缺字形时按需去 `fonts.gstatic.com` 下载，而该域名本机实测 8 秒超时不可达 → 只有部分汉字能画出来（首版首页「忆」「段」「架」是方框，其余正常）。修法：`DroidSansFallbackFull.ttf`（49382 字形，Apache-2.0）子集化为 `diewei-app/assets/fonts/DieweiSans.ttf`（**1.0MB / 12845 字形**，覆盖拉丁 + 常用标点 + 全角 + GB2312 全集 6763 汉字 + CJK 符号），`pubspec.yaml` 声明 `fonts:`，`AppTheme.fontFamily` 全局生效 + `fontFamilyFallback` 兜底系统中文族。**刻意不按源码扫字符子集化**：界面文案会变、用户内容更是任意中文，那样做必然在某次改文案后冒出新的豆腐块且只有运行时才发现。
2. **Web 产物连错后端地址**。根因：`AppConfig.apiBaseUrl` 是 `String.fromEnvironment('API_BASE_URL', defaultValue: 'http://10.0.2.2:8080')`，`10.0.2.2` 是 **Android 模拟器**的宿主机回环，浏览器里不存在，登录必然报「网络异常」且服务端日志一条都没有。修法：改为 getter，解析顺序＝构建期注入 → Web 取 `Uri.base` 的 host（开发静态端口 8081/8082/5173/4173 换成 8080）→ 非 Web 仍 `10.0.2.2`。
   - 踩坑：`kIsWeb` **不能**从 `material_ui` 取。`material_ui-1.12.0/lib/material_ui.dart` 只 `export 'package:flutter/widgets.dart'`，而 `widgets.dart:18` 是 `export 'foundation.dart' show Brightness, UniqueKey;`——白名单里没有 `kIsWeb`，写 `show kIsWeb` 直接报 `undefined_shown_name`。正确写法 `import 'package:flutter/foundation.dart' show kIsWeb;`。

### 5c.3 演示链路的一个环境陷阱（值得记住）

**Docker 端口转发会坏**：容器 `docker ps` 显示 `healthy`，但宿主 `127.0.0.1:5432` 的 TCP 能建立、**SSL 协商阶段被对端直接关闭**。后端报 `PSQLException: The connection attempt failed` + `Caused by: java.io.EOFException`（`at org.postgresql.core.v3.ConnectionFactoryImpl.enableSSL`）——**不是「连接被拒绝」**，这个区别很关键：前者说明「连到了某个不是 PostgreSQL 的东西」，后者才是「没人听」。
修法：`docker compose up -d --force-recreate postgres redis minio`。
判据脚本思路：发 PG 的 `SSLRequest`（8 字节，code `80877103`），回 `S`/`N` 才是 PG，回空字节就是被别的进程接了。

同一个坑的第二面：**浏览器是 Windows 进程**，它的 `127.0.0.1` 是 Windows 回环。转发坏掉时 WSL 内 `curl` 通、浏览器却 `ERR_CONNECTION_REFUSED`（CDP 抓包可见 `Preflight` 与 `Fetch` 双双失败）。

### 5c.4 验证证据

| 项 | 结果 |
| --- | --- |
| `start_demo.sh` | 后端就绪 health 200；登录成功；`/me` → `quota: 500` / `theme: SYSTEM` |
| `/auth/sessions` | 9 条，`演示浏览器 | 127.0.0.1 | current=True`（V8 字段生效），老会话 `ipAddress: None`（符合 MG-L08） |
| 限流 | `#1~#5 HTTP=200`、`#6 HTTP=429 Retry-After=720s` |
| `build_web.sh` | analyze 零 issue、test 2/2、产物含 1026252 字节中文字体 |
| `shot_login.sh` | `LOGIN_OK`，产出 `01-login.png` / `02-filled.png` / `03-home.png`，**中文渲染全部正常** |
| Windows 侧可达性 | `http://127.0.0.1:8080/actuator/health` = 200、`http://127.0.0.1:8081/` = 200 |

---

## 五之四、阶段 6 完成明细（第 3 批：Agent 与人格）

### 5d.1 产出

| 层 | 内容 |
| --- | --- |
| domain | `agent` 域五表实体（`Agent`/`AgentPersona`/`AgentPersonaVersion`/`AgentGrowthProfile`/`AgentSetting`/`AgentModelConfig`）+ `ModelDefinition` + `SubscriptionPlan`，7 个 Mapper |
| application | `AgentService`（CRUD/归档/恢复/删除/成长）、`PersonaService`（读/改/版本列表/回滚）、`AgentTx`（六表同事务）、`JsonArrays`、`PlanResolver` + 9 个 view/command record |
| api | `AgentController`（11 个映射）+ 3 个请求 DTO |
| test | `JsonArraysTest`（12）、`AgentPersonaVersionTest`（3） |
| 脚本 | `smoke_agent.sh`（62 断言）、`gate_stage6_batch3.sh`（五组门禁） |

规模：main **155 文件 / 12215 行**（+34/+2688），test **9 文件 / 1136 行**（+2/+193），单测 **74 用例**（+15），端点 **30 个**（+10）。**本批无需新迁移**。

### 5d.2 六个决策

- **D-068** `change_type` 两套词表（库 `CREATE/USER_EDIT/SYSTEM_ADJUST/ROLLBACK` vs 契约 `GUIDED/MANUAL_EDIT/REGENERATE/ROLLBACK`，交集只有 `ROLLBACK`）：以库为准存库、出口映射。不改 DDL 的理由是 Flyway checksum 与「迁移只增不改」。
- **D-069** `personality_traits`/`behavior_rules` 在库里是 TEXT、契约是数组：存 JSON 文本。**不能挂 `JsonbStringTypeHandler`**——它用 `Types.OTHER`，TEXT 列会类型不匹配。
- **D-070** `POST /personas/generate` 推迟到第 6 批。该端点的 `1603`/`1606` 是「上游超时/错误」，无 `ModelGateway` 实现时无法真实产生，只能编造——违反禁令 3 与 10。
- **D-071** 设默认前必须先清旧默认：`ux_agent_user_default` 的条件是 `deleted_at IS NULL`，而**归档不改 deleted_at**，归档行仍占用索引。
- **D-072** JSON 数组解码禁用 Jackson 宽容转型：`[1,2,3]` 会被读成 `["1","2","3"]` 并当成人格特质注入 System Prompt。
- **D-073** `ApiResponse.fail` 必须能带 `data`：此前 `buildWithStatus` 调两参版，`BizException.payload` 被静默丢弃，1103 的 `lockedUntil`、1201 的 `current/limit`、1204 的 expected/actual 全部失效。

### 5d.3 门禁与冒烟

`bash database/scripts/gate_stage6_batch3.sh` → `ALL_GATES_PASSED`（单测 74 / 打包 jar 64674660 字节 / 三个生成器一致 / `pnpm build` 4.88s / `flutter analyze` 零 issue + test 2/2）。

`bash database/scripts/smoke_agent.sh` → **`PASS=62 FAIL=0`**，覆盖 1201/1202/1203/1204/1206/1207/1004/401 与 201，含落库核对 5 表各 1 行。

### 5d.4 四个真实缺陷（三个只有真打库/真跑链路才暴露）

| # | 缺陷 | 根因 | 教训 |
| --- | --- | --- | --- |
| 1 | 改人格 500（`ux_persona_version_no` 冲突） | 版本表快照存了「旧值 + 旧版本号」，与创建时写的 v1 撞唯一索引 | 版本表的语义是「vN 长什么样」而非「vN 被谁改成了什么」 |
| 2 | `[1,2,3]` 被当成三条人格特质 | Jackson `StringDeserializer` 把数字宽容转成字符串 | 单测第一次跑就抓到；容错不等于把脏数据洗白后注入模型 |
| 3 | 归档后新建 Agent 500（`ux_agent_user_default`） | 归档不改 `deleted_at`，旧默认行仍占用部分唯一索引 | 部分唯一索引的条件要看全，别只看 `status` |
| 4 | 1201 响应缺 `data.current/limit` | `buildWithStatus` 调 `fail(code,msg)` 两参版，`payload` 被丢 | **断言只验 code 不验 data，等于没验结构化契约**（第 2 批的 1103 `lockedUntil` 因此一直没被发现） |

### 5d.5 遗留

| # | 缺口 | 影响 | 计划 |
| --- | --- | --- | --- |
| G1 | `POST /personas/generate` 未实现 | 只能手填人格 | 第 6 批（D-070） |
| G2 | 并发创建可突破 `agent_limit` | 极端下出现 2 个 ACTIVE | 契约 :507 声称有「ACTIVE 唯一索引」，实际 DDL 没有；需定夺限额语义后补迁移 |
| G3 | 同名创建撞 `ux_agent_user_name` 会 500 | V1 限额 1，实际碰不到（软删后 deleted_at 非空不拦） | 第 4 批开放多 Agent 前必须改成 1205 |
| G4 | 成长档案只读 | 统计更新依赖对话链路 | 第 5 批 |
| G5 | `avatarMediaId` 未校验媒体存在 | 传不存在 id 也能存 | 第 8 批（媒体域） |

---

## 五之五、阶段 6 完成明细（第 4 批：Agent 设置与模型配置）

### 5e.1 产出

| 层 | 内容 |
| --- | --- |
| domain | `ModelCapability` / `ModelProvider` / `UserApiKey` 三个实体与 Mapper；`ModelDefinitionMapper` 扩展（`listUsable`/`findUsableByCode`/`findEnabledByCode`/`listEnabledByProviders`/`listByIds`）；`AgentModelConfigMapper` 扩展（`listOfAgent`/`upsertSwitch`/`detachApiKey`）；新增 `ConversationImageProbeMapper` |
| application | `ModelService`（约 460 行）+ 7 个 view record（`ModelView`/`ModelCapabilityView`/`ModelListView`/`ModelConfigView`/`ModelConfigListView`/`ModelSwitchView`/`ModelSwitchCommand`）；`AgentTx.upsertModelConfig` |
| api | `ModelController`（`GET /api/v1/models`）、`ModelSwitchRequest`、`AgentController` 三个新端点 |
| test | `ModelServiceRulesTest`（8） |
| 脚本 | `smoke_model.sh`（57 断言）、`gate_stage6_batch4.sh`（六组门禁） |

规模：main **172 文件 / 13792 行**（+17/+1577），test **10 文件 / 1362 行**（+1/+226），单测 **82 用例**（+8），端点 **34 个**（+4）。**本批无需新迁移**。

### 5e.2 四个决策

- **D-074** 契约 `ModelType` 写 `IMAGE`、库上 `ck_model_type` 写 `VISION`：两个都收、查库原样透传，不臆造映射。改 DDL 会破坏 Flyway checksum；改契约要重生成四份产物且属于产品措辞，不该由后端拍板。代价是 `?modelType=IMAGE` 与 `?modelType=VISION` 结果相同（都空）。
- **D-075** 能力名出口统一小写：库上是大写常量（`VISION`），契约示例是小写（`vision`）。客户端按契约写死 `caps.includes('vision')`，收大写永远 false，表现是「明明支持视觉却提示不支持」而服务端日志全正常。`NONE` 行保留不省略。
- **D-076** 模型绑定的 upsert 只写请求里出现的 4 个字段：`ModelSwitchRequest` 没有 `maxOutputTokens`/`fallbackModelId`，实体整体 update 会静默清空用户配的备用模型与输出上限，而响应里没这两个字段、用户无从发现。另：`ON CONFLICT ... WHERE deleted_at IS NULL` 必须逐字匹配部分唯一索引；PG 的 `DO UPDATE` 无条件返回 1，**行数不能判断是否真实变更**。
- **D-077** `1605` 的判定查 `message_part.part_type='IMAGE'` 而非 `message.content`（后者图片只剩占位符，既会漏又会误）；SQL 必须带 `tenant_id` 关联，否则别的租户的图片会把本租户 Agent 判成「有图」；payload 只推平台可用的视觉模型。

### 5e.3 门禁与冒烟

`bash database/scripts/gate_stage6_batch4.sh` → `ALL_GATES_PASSED`（单测 82 / 打包 jar 64707160 字节 / 三个生成器一致 / `pnpm build` 4.70s / `flutter analyze` 零 issue + test 2/2 / 冒烟 57 条）。

`bash database/scripts/smoke_model.sh` → **`PASS=57 FAIL=0`**，覆盖 1202/1203/1601/1604/1605/1609/1001/401 与 201，落库核对 `model_config_rows=3` / `chat_model=claude-sonnet-4` / `audit_model=11`。

### 5e.4 三个「假通过」（缺陷都在测试自身，不在产品代码）

| # | 缺陷 | 根因 | 教训 |
| --- | --- | --- | --- |
| 1 | 「直插带图消息」计数恒 0 | `psql -t -A -c "... RETURNING id"` 除返回值还打印命令标签 `INSERT 0 1`，`$( )` 吃两行 → 后续 SQL 语法错，且被 `2>/dev/null` 吞掉 | **`2>/dev/null` 会把「断言写错」变成「断言通过」**；`psql` 取值必须 `| head -1` |
| 2 | 「字段不存在」与「字段为空」测不出差别 | `default-property-inclusion: non_null`，null 字段不出现在 JSON 里，`d["data"]["maxOutputTokens"]` 抛 `KeyError` 被吞成空行 | 断言取值器必须把异常显式打成 `None`，否则那条断言永远测不出东西 |
| 3 | `temperature` 比较永远假 | 库里 `NUMERIC(3,2)` 存 0.30 → BigDecimal 序列化成 `0.30`，Python `json` 解析成 float `0.3` | 按字符串比是在测「序列化位数」而不是测值——**位数是 Jackson 的实现细节，不该被断言钉住** |

### 5e.5 遗留

| # | 缺口 | 影响 | 计划 |
| --- | --- | --- | --- |
| G1 | BYOK 只做绑定校验，**无法真实调用** | 绑上 Key 也走不通上游 | 第 6 批（需 `AES_MASTER_KEY` 与 `platform_secret`） |
| G2 | `user_api_key` 无 CRUD 端点 | 用户没有途径创建 Key，BYOK 分支实际不可达 | 第 5 批（api-keys 四个端点） |
| G3 | `modelType=IMAGE` 与 `VISION` 返回相同结果（都空） | 客户端可能误以为两者等价 | 待契约与 DDL 统一后收紧（D-074） |
| G4 | 辅助用途的 `maxOutputTokens`/`fallbackModelId` 无写入路径 | 库里可配，接口配不了 | 后续批次（Agent 设置） |
| G5 | `agent_setting` 仍无读写端点 | 温度/上下文条数/记忆开关用户改不了 | **契约本就没有该端点**，不擅自加（禁令 9），见验收报告 §9.2 |
| G6 | `1612 BYOK_NOT_ENABLED` 未使用 | 套餐 `features.byok` 全开，判定无意义 | 套餐体系批次 |
| G7 | 并发创建仍可突破 `agent_limit`（沿用第 3 批） | 极端下 2 个 ACTIVE Agent | ✅ **已修**，见 §五之六 |

**R-SEC-02 的新待确认点**（不是新风险条目）：`UserApiKey.getEncryptedKey()` 已存在但本批无任何调用方；第 5 批接入解密链路时必须确认它不出现在响应体、`toString`、日志里。当前 `findOwned`/`countActive`/`listActiveProviderIds` 三个查询路径都没有泄露面。

---

## 五之六、阶段 6 完成明细（第 3 批遗留 6 条 + AC-P5-09）

### 5f.1 遗留 6 条的落地结果

| # | 遗留项 | 结论 | 改动 |
| --- | --- | --- | --- |
| ① | `POST /personas/generate` 未实现（D-070） | **仍推迟** | 无上游 Key，`1603/1606` 无法真实产生；压到第 6 批与网关一起做 |
| ② | 并发创建突破 `agent_limit` | ✅ **已修** | `AgentMapper.lockUserScope`（`pg_advisory_xact_lock(hashtextextended(...))`）+ 把名额判定移进 `AgentTx` 事务内 |
| ③ | 同名创建撞 `ux_agent_user_name` 报 500 | ✅ **已修** | `catch (DuplicateKeyException)` → `1205`，ADD 与 UPDATE 两条路径都覆盖 |
| ④ | 成长档案三计数器无写入方 | ✅ **已修** | `AgentGrowthProbeMapper` 实时聚合（`message`/`agent_memory`/`knowledge_document JOIN knowledge_space`），三者全 0 才 1207 |
| ⑤ | `avatarMediaId` 无存在性校验 | ✅ **已修** | `MediaAssetProbeMapper.existsUsableImage`（`media_type='IMAGE' AND status='READY'` + 租户/用户双条件），查不到 1801 |
| ⑥ | `familiar_topics` 只取不写 | ✅ **已修** | 话题由 `agent_memory` 按 `sum(reinforce_count)` 实时聚合，`is_sensitive=FALSE` 排除 |

**② 为什么用 advisory lock 而不是补唯一部分索引**：契约 `api_endpoints.py:322` 的幂等声明写「同一租户 ACTIVE Agent 唯一部分索引」，但 `V2__agent_and_conversation.sql` 里**从来没有这条索引**。补索引会把「每用户只能 1 个 ACTIVE」永久写死进 schema，而 `subscription_plan.agent_limit` 是配置项（组织租户未来可 >1）。改用 `pg_advisory_xact_lock(hashtextextended('diewei:agent:<tid>:<uid>', 0))`：作用域精确到用户、commit/rollback 自动释放、不动已交付的迁移。

**⑤ 那个 1007 的真因**：`PATCH /agents/{id}` 传 `avatarMediaId: null` 时返回 1007。查下来是 `Agent.updatedAt` 标了 `@TableField(updateStrategy = NEVER)`，而 MyBatis-Plus 的 `updateById` 默认 `NOT_NULL` 策略又会跳过 null 字段 → 「只清头像」的 patch 对象没有任何列进 SET → SQL 退化成 `UPDATE agent SET  WHERE id = ?` → `PSQLException: syntax error at or near "WHERE" [Position: 17]`。改为 `AgentMapper.updateProfile(...)` 手写 `<set>` + `updated_at = #{now}` 兜底，保证 SET 子句永不为空。

### 5f.2 AC-P5-09 补齐（阶段 5 挂账项）

`bash database/scripts/gate_ac_p5_09.sh` → **`PASS=16 FAIL=0` `AC_P5_09_PASSED`**。

| 组 | 断言 |
| --- | --- |
| 1/6 | 镜像构建成功、`diewei-server:latest` 存在 |
| 2/6 | jar 内有 worker 类（展开嵌套 `BOOT-INF/lib/diewei-worker-*.jar` 数）、两个 profile 文件都在 |
| 3/6 | api 容器 healthy、激活 `api` profile、`/actuator/health` 200、未登录 401 |
| 4/6 | worker 容器 healthy、激活 `worker` profile、21 个消费循环、**未监听 8080**、心跳文件可读 |
| 5/6 | worker 日志里零 `RedisCommandTimeoutException`、零 `消费循环异常` |
| 6/6 | XADD 一条 `GROWTH_REFRESH` → 2s 内被消费 → 落库计数与独立 SQL 期望值一致 → `XPENDING` 归零 |

**实测证据**：镜像 651MB；api `127.0.0.1:18888->8080` `/actuator/health` → `{"status":"UP"}`；worker 无端口映射，`/proc/net/tcp` 只有 `127.0.0.11:42197`（Docker 内建 DNS）；端到端用例 `AID=34 TID=31` 期望 `2|2|0`、实际 `2|2|0`、`familiar_topics` 回填为 `[{"topic":"作息","weight":7},{"topic":"职业","weight":3}]`。

### 5f.3 四个被实测推翻的设计（详见 D-080~D-082）

1. **虚拟线程让 worker 启动 36ms 后退出** —— `web-application-type: none` 下 JVM 只等非守护线程，而虚拟线程全是守护线程。改 `Thread.ofPlatform().daemon(false)`。
2. **`spring.main.web-application-type: none` 下没有 `HttpSecurity` Bean** —— `SecurityConfig.securityFilterChain` 无条件依赖它导致启动失败。加 `@ConditionalOnWebApplication(SERVLET)`。
3. **worker 永久 unhealthy** —— 运行时镜像没有 `redis-cli`，Dockerfile 的 HEALTHCHECK 又指向 8080。改为心跳落 `/tmp/diewei-worker.alive`，compose 用 shell 算术判年龄。
4. **10 个循环同时报 Redis 超时但容器仍 healthy** —— `spring.data.redis.timeout` 默认 3000ms < `block-ms` 2000ms 加抖动余量。worker profile 抬到 10s。

### 5f.4 冒烟

- `bash database/scripts/smoke_agent.sh` → **`PASS=81 FAIL=0`**（第 3 批 62 条 + 新增 19 条：头像三态、成长档案聚合口径、并发 8 个建 3 个、同名 1205 不是 500）
- 冒烟脚本自身做了三处自愈：并发 `curl -m 20` + 逐个 `wait $PID`、`reset_agent_limit()` 防中断残留、第 32 节从库里取真实 Agent 而非写死名字。

### 5f.5 遗留（转入后续批次）

| # | 项 | 影响 | 计划 |
| --- | --- | --- | --- |
| H1 | `POST /personas/generate` 仍缺 | 无草稿生成 | 第 6 批（沿 D-070） |
| H2 | `docker/.env` 的 `AES_MASTER_KEY` 长度 38，非法 | BYOK 全线 1612 | 生成 64 位 hex 或 32 字节 base64 |
| H3 | ~~`agent_setting` 仍无端点~~ | 温度/条数/开关用户改不了 | ✅ **已补**，见 §五之七 |
| H4 | 无真实 Provider Key | 网关真实调用未验证 | 阶段 7 |

---

## 五之七、阶段 6 完成明细（第 4 批补全：`agent_setting` 七个可调项）

### 5g.1 为什么会有「补全」这一节

第 4 批原本只做了 `agent_model_config`（换模型 / BYOK 绑定），把 `agent_setting` 的七个可调项挂着（验收报告 §9.2 G5、§五之六 H3）。原因很实在：**契约里根本没有这组端点**，`grep -rn "historyMessageLimit\|memoryEnabled\|knowledgeEnabled\|extraTts\|extraPrompt" tools/api/ docs/04-api/` 三处零命中。按禁令 9 不擅自扩边界，于是挂账等用户确认。

用户本轮确认要做，因此按「契约先行」补齐：改 `tools/api/` 源 → 重跑生成器 → 写后端 → 冒烟 → 门禁 → 文档。

### 5g.2 产出

| 层 | 内容 |
| --- | --- |
| 契约 | `api_schemas.py` 新增 `AgentSettingDto`（9 字段）/ `AgentSettingUpdateRequest`（7 字段）；`api_endpoints.py` 新增 `GET`/`PATCH /api/v1/agents/{id}/settings`（`cat=4`，`tags=["Agent 设置"]`，限流分别 `user.read`/`user.write`。重生成后 **157 接口 / 111 错误码 / 219 schema** |
| domain | `AgentSettingMapper` 新增 `updateSetting(...)`：`<script>`+`<set>`，每个可空列配显式清空开关，`updated_at` 无条件进 SET |
| application | `AgentSettingService`（245 行）、`AgentSettingCommand`、`AgentSettingView` |
| api | `AgentSettingUpdateRequest`（7 字段 + Bean Validation 边界）、`AgentController` 加 2 个映射（15 → 17） |
| test | `AgentSettingRulesTest`（11 用例） |
| 脚本 | `smoke_agent.sh` 扩到 **545 行 / 118 条断言**（新增第 33 节 37 条）；`gate_stage6_batch4.sh` 从六组扩到 **七组**（第 7 组跑 `smoke_agent.sh`） |

规模：本批（含此前第 4 批）main **191 文件 / 17086 行**（+4/+394），test **11 文件 / 1596 行**（+1/+231），单测 **93 用例**（+11），端点 **36 个**（+2）。

### 5g.3 四个设计取舍（D-083 / D-084）

- **归 `cat=4` 而不是新建第 31 类**：`gen_openapi.py` 的 `CAT_NAMES` 是 1..30 闭集，加第 31 类要连带改「30 类接口」的文档口径与章节序号，收益不抵成本。用 `tags=["Agent 设置"]` 就能让 OpenAPI 分组可读。
- **`PATCH` 而不是 `PUT`**：整体替换要求客户端回传全部七项，老客户端会把用户新配的项静默重置。**隐性数据丢失比改不掉危险**。
- **只有 `extraPrompt` 用三态 `PatchField`**：它需要「不传=不变 / 显式 null=清空」；六个 `NOT NULL` 列没有 null 语义，包一层只会让「传 null」变成需要额外解释的非法输入。
- **`isEmpty()` 必须把 `Boolean.FALSE` 与 `PatchField.cleared()` 都算非空**：写成 `if (memoryEnabled)` 会把「明确关掉记忆」当成没传，这个开关就永远关不掉。已在单测里钉死。

### 5g.4 三个测试自身的缺陷（第三次复现，教训已进 5e.4）

| # | 现象 | 根因 | 修法 |
| --- | --- | --- | --- |
| 1 | 「默认模型 = deepseek-chat」红，实际是 `never-stuck` | 并行会话的 V9 迁移改了 `model_definition.is_default`；断言把「种子数据长什么样」变成了隐藏前置条件 | 期望值改成从库读 `SELECT code ... WHERE is_default`，**断言强度不变但不写死** |
| 2 | 「默认 temperature = 0.70」红，实际 `0.7` | JSON 是 `0.70`，`python3 json.load` 后是 float `0.7`，字符串比对误报 | 改成 `abs(x-0.7) < 1e-9` 数值比 |
| 3 | 「库里 temperature = 1.5」红，实际 `1.50` | `NUMERIC(3,2)` 的文本形式带两位小数 | 改成 `SELECT (temperature = 1.50)::text` 返回 `true` |

**第 3 条与 5e.4 第 3 条是同一个坑的第三次出现**：按字符串比是在测「序列化位数」，而位数是 Jackson 的实现细节。凡「库里有精度、JSON 里没有」的列，一律按数值比。

### 5g.5 门禁与冒烟

`bash database/scripts/gate_stage6_batch4.sh`（七组）→ **`ALL_GATES_PASSED`**

| 组 | 内容 | 结果 |
| --- | --- | --- |
| 1 | `mvn -o -B test` | ✅ 93 用例（common 26 / domain 9 / security 19 / application 31 / boot 8） |
| 2 | `mvn -o -B clean package` | ✅ jar **64887563** 字节 |
| 3 | 三个生成器 `--check` | ✅ 错误码 112 / 限流 19 策略 / OpenAPI 157 接口 111 错误码 219 schema |
| 4 | `pnpm build` | ✅ |
| 5 | `flutter analyze` + `flutter test` | ✅ 零 issue + 2/2 |
| 6 | `smoke_model.sh` | ✅ **57/57** |
| 7 | `smoke_agent.sh` | ✅ **118/118** |

### 5g.6 遗留

| # | 项 | 影响 | 计划 |
| --- | --- | --- | --- |
| I1 | `agent_model_config.temperature` 会盖过 `agent_setting.temperature` | 用户在本端点改温度后，若曾用 `PATCH /agents/{id}/model` 钉过温度，则看不到效果 | 契约已写明优先级（D-083 描述段），前端需在 UI 上提示；不改语义 |
| I2 | `maxOutputTokens` 同样有两处来源（`agent_setting` 与 `agent_model_config`） | 同上 | 同上 |
| I3 | `extraPrompt` 长度 2000 只在 Service 校验 | 若未来有别的写入口会漏 | 该字段是唯一可空文本列，无法用 `@Size`（`PatchField` 不是 `CharSequence`）；已在 Service 集中校验 |
| I4 | 冒烟两个脚本共用端口 18099 | 门禁里连着跑会因「上一进程尚未释放套接字」误报端口占用 | ✅ 已修：两个脚本都改为「最多等 30 秒让端口释放」 |
| I5 | `docs/04-api/STAGE4_ACCEPTANCE_REPORT.md` 仍写 155 个接口 | 文档陈旧 | 下次产物重生成时一并核对 |

---

## 五之八、阶段 6 完成明细（第 5 批：会话与消息 + SSE 流式 + BYOK）

### 5h.1 为什么这一批的分量不同

前四批都是「把库里的东西读写正确」：字段对不对、错误码对不对、越权拦没拦。这一批开始涉及**时间、并发、断线、外部服务不可用**——四类只有在真跑起来才会暴露的问题。

它也是整个项目**第一次产生真实上游调用**。前四批里 `ModelGateway` 只有接口没有实现，R-EXT-01 挂了整整三批。

用户本轮给的授权（原文）：**「接真实供应商和网关中转 http://127.0.0.1:3425。按照你的理解先做一版出来。开始实现」**。

### 5h.2 产出

| 层 | 内容 |
| --- | --- |
| 契约 | 无变更（18 个端点全部来自既有契约） |
| gateway | `DefaultModelGateway` 249 / `OpenAiCompatibleAdapter` 695 / `GatewayProperties` 148 / `GatewayConfiguration` 56 / `ChatStream` 93 / `ChatChunk` 45 / `ModelRoute` 66 / `ModelUpstreamException` 66。**模块从 342 行涨到 1686 行** |
| security | `AesGcmSecretCipher` 161（AES-256-GCM，密文布局 `[1 版本][12 IV][密文][16 tag]`）；`AuthorizationFilter` 加票据放行路径 |
| application | `ChatService` 553 / `ChatStreamService` 525 / `MessageService` 519 / `ApiKeyService` 408 / `ConversationService` 264 / `ModelRouteResolver` 213 / `QuotaService` 200 / `StaleTurnReaper` 117 / `SchedulingConfig` 24 + 12 个 record |
| domain | `Message` 228 / `Conversation` 172 / `MessagePart` 148 + `MessageMapper` 187 / `ConversationMapper` 165 / `MessagePartMapper` 52 |
| api | `StreamController` 222 / `MessageController` 128 / `ConversationController` 105 / `ApiKeyController` 77 + 4 个 DTO |
| common | `SecretCipher` 端口 40 |
| 迁移 | `V9__local_gateway_provider.sql` 110（供应商 + 3 模型 + 15 能力 + 默认 CHAT 切换 + 自检）、`V10__align_signup_grant.sql` 43 |
| test | `OpenAiCompatibleAdapterSseTest` 329/18 用例、`ChatServiceRulesTest` 263/16、`ConversationCursorRulesTest` 193/12、`AesGcmSecretCipherTest` 168/13 |
| 脚本 | `smoke_chat.sh` 370（77 断言 / 18 节）、`smoke_byok.sh` 262（48 断言 / 11 节）、`gate_stage6_batch5.sh` 110（八组） |

规模：main **228 文件 / 21995 行**（+37/+4909），test **14 文件 / 2220 行**（+3/+624），单测 **152 用例**（+59），端点 **55 个**（+18），迁移 **10 份 / 2923 行**（+2）。

### 5h.3 六个决策（D-085~D-090）

- **D-085 库存 `OPENAI_COMPATIBLE`、Java 枚举 `OPENAI`**：两边各自保留原名，只在 `ModelRouteResolver` 一处映射。不改库（要新增迁移 + 重算约束，收益零），也不改枚举名（`OPENAI_COMPATIBLE` 当常量名会让人以为还有个「不兼容」分支）。
- **D-086 `CITATION` 契约有、库上没有**：契约保留、库不加。引用角标不是一种 part 类型——一次回答可以有多个角标共享同一段正文，塞进 `part_type` 会变成每个角标一行 part。正确落点是 `message_part.metadata`。
- **D-087 3425 网关实测事实**：无需鉴权 / `/health` 与 `/status` 都 404（探活只能用 `/v1/models`）/ 模型 id 形如 `provider/model` / 推理模型的 `content` 可能为 null、正文在 `reasoning_content` / 未知模型 404 且**不重试**。这些不是设计选择，是实测结论。
- **D-088 `user_api_key` 状态语义映射**：库 `ACTIVE/INVALID/DISABLED` → 契约 `UNVERIFIED/VERIFIED/INVALID`。`ACTIVE` 只表示「没被禁」，而契约 `VERIFIED` 表示「测过且通过」——直接透传会让前端在用户还没点测试时就显示绿色对勾，那是撒谎。
- **D-089 注册赠送额度改取套餐**：V6 种子给 `cr:signup` 写 500，而 FREE 套餐月额度是 200000。**实测一条普通对话消耗 197 token**，500 意味着第二句话就 402，且首轮预扣 `min(2048,500)` 会把余额整段占住。改为读 `subscription_plan(FREE).monthly_token_quota`，`cr:signup` 停用。
- **D-090 `contentFormat` 词表漂移**：库 `TEXT/MARKDOWN` vs 契约 `MARKDOWN/PLAIN`，**只有 MARKDOWN 相交**。出口映射 `TEXT→PLAIN`。库里 115 行全是 MARKDOWN 所以透传也看不出问题——**这种「今天恰好不出错」的漂移最该现在修**。

### 5h.4 三个产品缺陷（全部由单测抓出）

| # | 缺陷 | 根因 | 后果 |
| --- | --- | --- | --- |
| 1 | **SSE usage 静默丢失** | `parseSseFrame` 收到 `finish_reason` 立即收尾；而官方 OpenAI 的 `stream_options.include_usage` 把 usage 放 **finish_reason 之后的独立尾帧** | 真实用量被丢 → 整条消息退化成估算计费 |
| 2 | **反射辅助方法吞掉被测异常** | 两个测试文件的 `invoke` 用 `catch (ReflectiveOperationException)` 包装 | 「游标非法应 1001」「缺幂等键应 1013」永远断言不到真实错误码 |
| 3 | **`contentFormat` 词表漂移** | 直接透传库值 | 库里写入 `TEXT` 时响应冒出契约外枚举 → 前端落进 default 分支 |

第 1 条最值得记：它只在「上游把 usage 放尾帧」时暴露，而本机 3425 恰好是「塞在终止帧里」。**如果不是单测里造了官方格式的帧，这个缺陷会一路带到生产，表现是「计费比实际少一点」——一个没人会主动去查的现象。**

### 5h.5 三个冒烟脚本自身的假断言（第四次复现「测试自身出错」）

| # | 现象 | 根因 |
| --- | --- | --- |
| 1 | 取消消息返回 1001「不支持的请求方法」 | curl **漏了 `-X POST`**，发的是 GET → 405。**看到 1001 先确认 HTTP 方法** |
| 2 | 重生成后助手停在 PENDING、正文空 | 契约里 regenerate **没有 `stream` 字段**（一律走流式），脚本没消费返回的票据 |
| 3 | 「重复取消应 1303」 | 契约 `api_endpoints.py:490` 明写「已取消再取消返回当前状态（幂等）」 |

第 3 条改成了两条断言：`重复取消幂等 code=0` + `重复取消仍 CANCELLED`。另 `jget` 拿不到值返回字符串 `"None"`，拼进 URL 得到 `/messages/None/cancel` → 1001，指向完全无关的原因，已用 `[ -n "$X" ] && [ "$X" != "None" ]` 包住。

### 5h.6 门禁与冒烟

`bash database/scripts/gate_stage6_batch5.sh`（八组）→ **`ALL_GATES_PASSED`**

| 组 | 内容 | 结果 |
| --- | --- | --- |
| 1 | `mvn -o -B test` | ✅ **152 用例**（common 26 / domain 9 / security 32 / gateway 18 / application 59 / boot 8） |
| 2 | `mvn -o -B clean package` | ✅ jar **64892547** 字节 |
| 3 | 三个生成器 `--check` | ✅ 112 错误码 / 19 限流 / 157 接口 111 错误码 219 schema |
| 4 | `pnpm build` | ✅ 5.67s |
| 5 | `flutter analyze` + `test` | ✅ 零 issue + 2/2 |
| 6 | `smoke_chat.sh` | ✅ **77/77** |
| 7 | `smoke_byok.sh` | ✅ **48/48** |
| 8 | 上游网关连通性 | ✅ 三个模型 id 全列 |

**第 8 组为什么单独存在**：第 6/7 组失败时，这一组能立刻区分「代码错了」还是「3425 网关没开」。上游是外部进程，不带这个判别项，每次失败都要先去猜环境。

### 5h.7 流式实测的八帧（本批最硬的证据）

```
id:1  event:meta    {"messageId":119,"model":"never-stuck","seq":4,"conversationId":45}
id:2  event:delta   {"text":"1"}
...
id:7  event:usage   {"inputTokens":202,"outputTokens":29,"estimated":false}
id:8  event:done    {"finishReason":"stop"}
```

`estimated:false` 是本批最值得看的字段——它证明 token 数是**上游返回的真实用量**，不是本地估算。估算计费会让用户在长回复上多付或少付，而这个错误只有在有真实上游时才可能被验证。

另外三条断言验证的是机制而不是字段：`reserved=0`（忘结算会让钱慢慢消失而界面看不出来）、票据重放 410（防「刷新页面自动重连」把同一条消息生成两遍）、`audit_chat=4`（审计与业务同事务，不是事后补记）。

### 5h.8 三个只有真跑才会撞的工程坑

1. **`mvn clean package` 必须在服务停止状态下执行**：运行中打包会让 fat jar 的懒加载类抛 `ClassNotFoundException`，请求线程静默消失、curl 拿 `HTTP=000`（曾用 `/proc/PID/fd` 证实 fd 指向 `...jar.original (deleted)`）。已固化 `dev_rebuild.sh`。
2. **改迁移注释会触发 Flyway checksum 失败**：改 V9/V10 注释里的决策编号后重启报 `Migration checksum mismatch for migration version 9`。因这两个迁移**尚未提交（未交付）**，用 `flyway_repair.sh` 删历史重放；两脚本幂等，重放后行数不翻倍。**交付后再改必须新建 V11。**
3. **决策编号第三次冲突**：第 5 批代码里引用的 D-080~D-084 已被 AC-P5-09 与 `agent_setting` 占用，顺延为 D-085~D-089 并用 sed 批量修正全部引用。根因是「先写代码注释、后写决策日志」的顺序，**后续批次应先登记编号再写代码**。

### 5h.9 遗留

| # | 缺口 | 影响 | 计划 |
| --- | --- | --- | --- |
| G1 | `POST`/`GET /messages/{id}/speech` 未实现 | 语音合成不可用 | TBD-02 供应商确认后（需 TTS 模型进 `model_definition`） |
| G2 | `DISABLED` 折叠进 `INVALID` | 被禁用的 Key 显示「密钥无效」而非「已停用」 | 后台管理批次（D-088） |
| G3 | 续传窗口只有 1 小时 | 超时只能回落 `GET /messages/{id}` 取终态 | 阶段 7 评估 |
| G4 | 并发闸是单实例内存计数 | 多实例时每实例各限 3 条，实际可到 3×N | 阶段 8 换 Redis 计数 |
| G5 | `StaleTurnReaper` 5 分钟阈值是经验值 | 上游极慢时可能误判 | 观察真实分布；3425 实测 3~10 秒 |
| G6 | `partType=CITATION` 无产出路径 | 契约有、库里没有（D-086） | 知识库批次 |
| G7 | 熔断器参数未压测 | 50%/10/20 是经验值 | 阶段 7 故障注入 |
| G8 | 无 `platform_secret` 表 | 平台 Key 只能走环境变量 | 后台管理批次 |
| G9 | `AES_MASTER_KEY` 换钥流程未实现 | 换钥后旧密文全解不开，BYOK 用户需重填 Key | 密文头已有版本字节，但轮换逻辑未写 |

**关于 G4**：单实例内存计数在当前形态（模块化单体、单实例）下是正确且最简单的。阶段 8 上多实例时会失效（3 实例各限 3 条 → 用户能开 9 条）。这不是 bug，是**已知的部署约束**，已写进代码注释与本节。换 Redis 计数不难，但会引入「实例崩溃后计数不释放」的新问题，故留到确实需要多实例时再做。

### 5h.10 风险变化

| 风险 | 变化 |
| --- | --- |
| **R-EXT-01 模型网关无实现** | ✅ **已关闭**：`DefaultModelGateway` + `OpenAiCompatibleAdapter`，真实打上游成功 |
| R-EXT-02 上游不可达无降级 | 部分缓解：错误映射 1603/1606/1601/1604 完整、熔断已实现，但**无 fallback 模型切换**（`fallback_model_id` 列存在未使用） |
| R-SEC-02 BYOK 密钥泄露 | ✅ **已收口**：加密落库、明文不出接口、审计只记 hint、`toString` 脱敏 |
| R-ARC-04 额度并发 | 部分缓解：乐观锁 + 重试 + 触发器重算。**未压测** |
| 新增：`AES_MASTER_KEY` 轮换 | 换钥流程未实现（G9） |
| 新增：SSE 长连接占用 | 10 分钟上限 + 15s 心跳 + 虚拟线程，未在 200 并发下验证 |

---

## 五之九、阶段 6 完成明细（第 6 批：记忆与用户认知 + 人格生成 + 异步任务链路）

> 完成时间：2026-12-05　门禁：`bash database/scripts/gate_stage6_batch6.sh` → `ALL_GATES_PASSED`
> 验收报告：`docs/05-engineering/STAGE6_BATCH6_ACCEPTANCE_REPORT.md`

### 5i.1 为什么这一批的分量不同

前五批建的是"请求-响应"链路：来一个 HTTP 请求，查库、算、返回。这一批第一次建**异步链路**——请求只负责把活排进队列，真正干活的在另一个进程里。

此前仓库里 `JobQueue` 只有死信一支在用，**全仓没有一个入队生产者**：`WorkerRuntime` 起的 21 个消费循环消费的是一个永远空的队列。所以这一批不是"给已有的异步框架加几个 handler"，而是把整条链路从零建起来，并且第一次真跑就会撞上事务边界的问题（见 5i.5）。

### 5i.2 产出

**15 个端点**（计划 10，实际拆细后 15）：

| 组 | 数量 | 端点 |
| --- | --- | --- |
| 记忆 | 7 | `GET/POST /agents/{id}/memories`、`GET/PATCH/DELETE /memories/{id}`、`POST /agents/{id}/memories/search`、`POST /agents/{id}/memories/lock` |
| 待确认 + 冲突 | 5 | `GET /agents/{id}/memories/pending`、`POST /memories/{id}/confirm`、`POST /memories/{id}/reject`、`GET /agents/{id}/memories/conflicts`、`POST /memories/conflicts/{id}/resolve` |
| 删除任务 | 3 | `POST /memory-deletion-tasks`、`GET /memory-deletion-tasks/{id}`、`GET /memory-deletion-tasks` |
| 人格生成 | 1 | `POST /personas/generate`（SSE，补做 D-070 推迟项） |

**新增 48 个 Java 文件 / 6643 行**：

- `diewei-domain` 19 文件 1931 行：`domain/memory/` 8 实体 + 7 Mapper，`domain/system/` `AsyncJob` / `ModelUsage` + 2 Mapper
- `diewei-application` 8 文件 2647 行：`application/memory/` 6 类（`MemoryService` / `MemoryConfirmService` / `MemoryExtractService` / `MemoryVectorizer` / `MemoryViews` / `MemoryAudit`）+ `PersonaGenerateService` + `ModelUsageRecorder` + test 4 文件 782 行
- `diewei-api` 12 文件 704 行：3 个 Controller + 8 个 DTO + `PersonaGenerateController`
- `diewei-worker` 3 文件 812 行：`MemoryExtractJobHandler` / `MemoryEmbeddingJobHandler` / `MemoryDeletionJobHandler`
- `diewei-security` 1 文件 137 行：`RedisJobQueue`
- `diewei-common` 1 文件 52 行：`JobQueue` 端口

**改动 8 个已有文件 `+455 / -17`**：`ChatService` +120（记忆注入 + 抽取入队）、`WorkerRuntime` +198（状态机收尾 + PEL 回收 + 失败重投）、`ModelRouteResolver` +68（用途级解析）、`StreamConsumer` +22、`ModelRoute` +20（`credentialMode`）、`ModelDefinitionMapper` +26、`AgentModelConfig` +15、`ApiKeyService` +3。

规模：main **272 文件 / 28294 行**（+44 / +6299），test **19 文件 / 3331 行**（+4 / +782），单测 **196 用例**（+44）。**本批无新增迁移**（仍 10 份）。

### 5i.3 八个决策（D-091~D-098）

| 编号 | 决策 |
| --- | --- |
| D-091 | 异步任务的 XADD 必须推迟到事务提交之后（`afterCommit`） |
| D-092 | 用量记账主体由 `credentialMode` 决定，不靠 `fallback_model_id` 单独判定 |
| D-093 | 记忆抽取在每轮对话结算后异步入队 |
| D-094 | 记忆注入上下文的三个约束（只注入已确认非敏感 / 开关关整段不注入 / 失败不阻断对话） |
| D-095 | 记忆删除复用 `JobType.DELETION` 按载荷分派，不新增 JobType |
| D-096 | 敏感记忆只遮列表，不遮单条详情 |
| D-097 | 拒绝待确认记忆置状态，但不写 `deleted_at` |
| D-098 | 锁定只改 `is_locked`；批量锁整批拒绝 |

### 5i.4 补齐的六个真实缺口（不是新增需求，是本该有而没有的）

| 缺口 | 现象 | 修法 |
| --- | --- | --- |
| 记忆从不注入上下文 | 记忆写进去了，对话时完全不用——功能半截 | `ChatService.appendMemories(...)`，注入 `【关于用户的已知事实】` + "不要逐条复述" |
| `jobQueue` 没有生产者 | 21 个消费循环空转 | `JobQueue` 端口 + `RedisJobQueue` 实现 |
| `async_job` 状态机无人维护 | 行永远 PENDING | 归 `WorkerRuntime.handleOne` 统一收尾（handler 不自管） |
| `claimStale` 从未被调用 | "失败留在 PEL 等重投"是假注释 | `consumeLoop` 每 30s 扫一次，`CLAIM_MIN_IDLE=2min` |
| 失败后不 ack 也不重投 | 消息永久滞留 PEL | `onFailure` = `ack` + `XADD` 重投；次数用尽才进 DLQ |
| 遮罩条件写错 | **列表里所有记忆都变占位符** | `maskContent && Boolean.TRUE.equals(isSensitive)` |

### 5i.5 本批最硬的一条：XADD 早于事务提交

这是本批唯一一个"不改就整批功能不成立"的缺陷。

`RedisJobQueue.enqueue` 原本在 `insertIgnoreDuplicate` 成功后立刻 `XADD`，而所有调用点都在 `@Transactional` 内。worker 用另一条数据库连接，**看不到未提交的行**。

实测证据（`async_job` 的 `created_at` 与 worker 日志对齐）：

| job | 类型 | `created_at` | worker 处理时刻 | 差值 |
| --- | --- | --- | --- | --- |
| 26 | EMBEDDING | `16:13:57.442` | `00:13:57.460` | **18ms** |
| 27 | DELETION | `16:13:57.503` | `00:13:57.519` | **16ms** |

worker 打印的是：

```
MemoryEmbeddingJobHandler - 非记忆向量化任务，跳过：jobId=26 target=null
MemoryDeletionJobHandler  - 非记忆删除任务，跳过：jobId=27 scopeType=null
```

而库里的 `payload` 是完整 JSON（`payload::text` 直接 psql 查得到）。失败链条：

```
findById 返回 null → loadPayload 兜底 "{}" → target/scopeType 为 null
→ 当成不认识的任务 return（不抛） → closeJobAsSucceeded 打不到行（行还没提交）
→ ack 掉消息 → 事务提交后行留在 PENDING，永远不会被重投
```

**最阴的地方**：它不是"重试一次就好"，而是**消息被吃掉了**。表面看队列是空的、PEL 是空的、没有死信、日志里连 ERROR 都没有——查"队列有没有问题"的每一条线索都是干净的。真相只在"`created_at` 与处理时刻只差 16ms"这个巧合里。

修复：`afterCommit` 里投递。修复后 `smoke_worker.sh` 从 25/31 直接到 31/31（另 1 条是断言本身错，见下）。

### 5i.6 四个冒烟脚本自身的假断言（第五次复现"测试自身出错"）

| 断言 | 为什么错 |
| --- | --- |
| 「删除瞬间记忆还在（异步未跑）」期望 1 | worker 与 api 同机，几十毫秒就删完了。**断言的是设计上不保证的时序**；修完 afterCommit 后从"侥幸绿"变稳定红。改为断言 `async_job` 里存在 `dedup_key='memory-deletion:<id>'` 的 DELETION 行 |
| 「worker 日志无 ERROR」期望 0 | EMBEDDING 的 `1509` 是**预期失败**（本环境无 embedding 上游），而且正是重投路径生效的证据。改为 `grep ' ERROR ' \| grep -v 'jobType=EMBEDDING'` 期望 0 |
| 「抽取失败没有进死信」期望 DLQ 长度 0 | DLQ 里有 3 条 EMBEDDING 死信（jobId 36/37/41），没有一条 MEMORY_EXTRACT。改为按 `failedJobType` 精确过滤 |
| 契约无 1001 的端点断言 1001 | 只有部分端点有参数校验组，按契约逐端点对齐 |

**这一批的教训**：断言"某件事还没发生"的测试，在异步链路上天然不可靠。要断言**可观测的中间产物**（队列里有这条任务、`attempts` 到了上限），不要断言时序窗口。

### 5i.7 门禁与冒烟

| 组 | 内容 | 结果 |
| --- | --- | --- |
| 1 | `mvn -o -B test`（含 ArchUnit AR-01~AR-08） | **196 用例全绿** |
| 2 | `mvn -o -B clean package -DskipTests` | jar **65027175** 字节 |
| 3 | 三个生成器 `--check` | 157 接口 / 112 错误码 / 219 schema |
| 4 | `pnpm build` | 通过 |
| 5 | `flutter analyze` + `flutter test` | No issues / 2 passed |
| 6 | `smoke_memory.sh` | **PASS=107 FAIL=0**（22 节） |
| 7 | `smoke_worker.sh` | **PASS=32 FAIL=0**（8 节） |
| 8 | 上游 `3425` `/v1/models` | 3 模型；`/v1/embeddings` 404 属已知环境缺口，非门禁失败 |

### 5i.8 真实上游实测（人格生成）

打 `group/never-stuck`（3425 本机网关，无需鉴权）：

```
data:{"modelCode":"never-stuck","phase":"PERSONA_GENERATE"}
data:{"identityText":"我是小迭，一个陪你处理事情的工作搭档。…","personalityTraits":["简洁","稳重","务实","耐心","有分寸"],"behaviorRules":["先说结论，需要时再补细节",…]}
```

`model_usage` 落 1 行 `credential_mode=PLATFORM`，**不扣用户额度**。

### 5i.9 遗留

| # | 缺口 | 影响 | 计划 |
| --- | --- | --- | --- |
| M1 | **本环境无 embedding 上游** | 语义检索走 1509，向量真实落库路径未跑通 | 有 embedding 上游的环境补一次真实检索验证（R-EXT-09） |
| M2 | `model_usage.amount` 恒 `ZERO` | 有记录无金额 | 第 8 批 |
| M3 | `SCOPE_FULL_ACCOUNT` 删除未实现 | 全账号删除留空 | 第 8 批 |
| M4 | 抽取只取 8 个候选 | 超长对话可能漏后段事实 | 观察真实分布再调 `MAX_CANDIDATES` |
| M5 | 额度并发仍无压测 | R-ARC-04 未关闭 | 第 8 批 |

### 5i.10 风险变化

| 风险 | 变化 |
| --- | --- |
| **R-EXT-08 `fallback_model_id` 记账主体未定** | ✅ **已关闭**：D-092 用 `credentialMode` 区分，备用模型按同一 purpose 解析即可 |
| **R-ARC-09 记忆抽取触发时机未定** | ✅ **已关闭**：D-093 定为每轮结算后异步，幂等键绑用户消息 |
| R-EXT-02 上游不可达无降级 | 保持部分缓解（有错误映射与熔断，仍无 fallback 切换） |
| R-ARC-04 额度并发 | 保持部分缓解，未压测 |
| 新增 R-EXT-09 无 embedding 上游 | 向量化真实路径待验证（禁令 10） |
| 新增：异步任务"叫醒早于提交"类缺陷 | 已由 D-091 钉住契约，后续入队点必须走 `afterCommit` |

---

## 五之十、阶段 6 完成明细（第 7 批：知识库与媒体 + 真实 JobHandler + 对象存储）

> 完成时间：2026-12-05　门禁：`bash database/scripts/gate_stage6_batch7.sh` → `ALL_GATES_PASSED`
> 验收报告：`docs/05-engineering/STAGE6_BATCH7_ACCEPTANCE_REPORT.md`

### 5j.1 为什么这一批要先补存储再补功能

前六批的数据全在 PostgreSQL 里：记忆是行、消息是行、会话是行。这一批第一次出现**大对象**——一份 PDF 可能 20MB，一段录音 25MB。把它们塞进 `bytea` 会让备份、复制、连接内存三件事同时变坏。

所以这一批的次序是「先有能放字节的地方，再谈怎么用字节」：`StorageGateway` 端口 → S3 实现 → 三个 `diewei.storage.*` 配置 → 才能谈预签名、解析、转写。**仓库此前一行 S3 代码都没有**（`grep -rn 'aws\|s3' --include=*.java` 零命中），`diewei-security/pom.xml` 也没有 AWS SDK 依赖，`diewei-admin` 从阶段 5 起只有 `pom.xml`、目录里一行 Java 都没有。这一批同时点亮了这两块空地。

### 5j.2 产出

**27 个端点**（计划 25，实际拆细后 27）：

| 组 | 数量 | 端点 |
| --- | --- | --- |
| 知识空间 | 4 | `GET/POST /knowledge/spaces`、`GET/DELETE /knowledge/spaces/{id}` |
| 知识文档 | 6 | `GET /knowledge/spaces/{id}/documents`、`POST /knowledge/documents/presign`、`POST /knowledge/documents/{id}/complete`、`GET/DELETE /knowledge/documents/{id}`、`POST /knowledge/documents/{id}/reindex` |
| 检索 | 1 | `POST /knowledge/search` |
| 媒体 | 8 | `POST /media/presign`、`POST /media/{id}/complete`、`GET/DELETE /media/{id}`、`POST /media/{id}/analyze`、`GET /media/{id}/analysis`、`POST /media/{id}/transcribe`、`GET /media/{id}/transcription` |
| 语音 | 2 | `POST/GET /messages/{id}/speech` |
| 后台 | 3 | `GET /admin/knowledge/jobs`、`GET /admin/knowledge/storage`、`GET /admin/cleanup-tasks` |

**新增 72 个 Java 文件 / 8893 行**（按 `git show --name-status e415b61` 实测）：

- `diewei-application` 24 文件 4586 行：`application/knowledge/` 9 类，`application/media/` 10 类，`application/admin/` 5 类
- `diewei-domain` 24 文件 2152 行：`domain/knowledge/` 3 实体 + 5 Mapper + 2 投影，`domain/media/` 6 实体 + 6 Mapper，`domain/system/` `JobExecutionLog` + Mapper
- `diewei-api` 13 文件 665 行：`KnowledgeSpaceController` / `KnowledgeDocumentController` / `MediaController` / `SpeechController` + 9 个 DTO
- `diewei-worker` 4 文件 536 行：`DocumentParseJobHandler` / `MediaCleanupJobHandler` / `AsrJobHandler` / `TtsJobHandler`
- `diewei-security` 2 文件 243 行：`StorageProperties` / `S3StorageGateway`
- `diewei-common` 1 文件 128 行：`StorageGateway` 端口
- `diewei-admin` 2 文件 117 行：`AdminKnowledgeController` / `AdminCleanupController`（**该模块首次有纵向切片**）
- test 2 文件 466 行：`KnowledgeMappingsRulesTest`（16 例）/ `MediaRulesTest`（13 例）

**改动 15 个已有文件 `+431 / -13`**：`ModelProviderAdapter` +`imageUrls` 三参（D-105）、`OpenAiCompatibleAdapter` +多模态 content、`ChatService` +`MediaRefCounter.acquire`、`ConversationService` +`release` 与硬删三步顺序、`MemoryEmbeddingJobHandler` +`target=CHUNK` 分支、`SubscriptionPlan` +两个兜底方法、`MessagePartMapper` +2 方法、`AsyncJobMapper`、`ModelService` +公共能力访问器、三只 `pom.xml`、`application.yml`、两个既有测试的构造参数。

规模：main **342 文件 / 37027 行**（+70 / +8733），test **21 文件 / 3797 行**（+2 / +466），单测 **225 用例**（+29）。**新增迁移 1 份**（`V11__knowledge_doc_object_key.sql`），累计 **11 份**。

### 5j.3 十七个决策（D-099~D-115）

| 编号 | 决策 |
| --- | --- |
| D-099 | 库↔契约七处枚举错位集中到 `KnowledgeMappings` / `MediaMappings` 两个纯静态类，未知值原样透传 |
| D-100 | 关键词检索用 `ILIKE` 粗排（库无中文分词器），融合权重 `0.7*vector + 0.3*keyword`；无向量直接 1509 不降级 |
| D-101 | 对象存储走预签名直传、服务端零字节中转；端口放 `common`、实现放 `security` |
| D-102 | 解析用本地 PDFBox 2.0.4 + POI，切块 800 字 / 重叠 120，不调模型；解析与向量化拆成两个 job |
| D-103 | 分析按 `ux_media_analysis` upsert；`ref_count` 只在消息引用时递增 |
| D-104 | 后台三端点落 `diewei-admin`，只读且永不返回正文；`payloadKeys` 只给键名不给值 |
| D-105 | 带图消息在归一化模型上表达为 `GatewayMessage.imageUrls`，由适配器翻成 OpenAI 数组 content |
| D-106 | 知识库文档自己记 `object_key`（V11），不复用 `media_asset`（生命周期与归属都不同） |
| D-107 | 朗读音色取「请求显式指定 > 平台默认」；`agent_persona` 无 `voice_code` 的缺口登记在案 |
| D-108 | `presign` 直接返回 `PresignView`，不包成 `DocumentList`（包成列表与契约 schema 不符） |
| D-109 | `ux_async_job_dedup` 把 `SUCCEEDED` 也算占用 → 去重键必须带「代号」才能重跑 |
| D-110 | 知识空间「同名允许」按库走：撞唯一索引返回 1001 而不是 500 |
| D-111 | 失败状态必须由独立 Bean 的 `REQUIRES_NEW` 事务落库，不能在会回滚的事务里写 |
| D-112 | `@TableLogic` 标记的列不能用 `updateById` 写，软删必须显式 SQL |
| D-113 | `DELETE` 的幂等只覆盖「已删过」；跨租户/跨用户一律 1801 |
| D-114 | `message_part` 有 17 条外键且父表无 `ON DELETE` → 物理删会话必须先删分段 |
| D-115 | `ref_count` 只在两处加减，且不因计数失败而阻断主流程 |

### 5j.4 补齐的五个真实缺口（不是新增需求，是本该有而没有的）

| 缺口 | 现象 | 修法 |
| --- | --- | --- |
| **`ref_count` 全仓零调用点** | `grep -rn 'increaseRef\|decreaseRef'` 除 Mapper 定义外**零命中**——它是 0，所以 1809 永不触发，清理任务会删掉还在被消息引用的图 | 新建 `MediaRefCounter`，两个真实调用点（`ChatService` 落库后 `acquire`、`ConversationService` 删分段前 `release`） |
| **`DELETE /conversations?mode=hard` 一直 500** | 此前**没有任何用例走过该路径**（软删只打 `deleted_at`，碰不到外键） | `message_part` 17 条外键的删除顺序：release → 删分段 → 删消息 → 删会话 |
| **`GatewayMessage` 没有图片字段** | 图片根本发不到上游，接口能调但永远只发文字 | `GatewayMessage` 加 `imageUrls` + 适配器翻译成数组 content |
| **`knowledge_document` 没有 `object_key`** | 上传的字节无处可寻，`complete` 无从 HEAD、解析无从读 | V11 迁移补列 + 部分唯一索引 |
| **`diewei-admin` 零 Java** | 后台三个端点无处安放 | 2 个 Controller，AR-07 的字段禁令第一次真正生效 |

### 5j.5 本批最硬的一条：失败状态被自己回滚掉

`DocumentParseService.parseAndChunk` 与 `MediaAnalysisService.analyze` 都是 `@Transactional`，失败路径是「先 `markFailed` 写失败行 → 再 `throw`」。Spring 在异常传播时**把整个事务回滚**，失败状态与错误信息一起消失。

现象是：文档**永远停在 `PARSING`**、`media_analysis` **一行都没有**、`parse_error` 永远是空的，而日志里只有一条「解析失败」的 WARN 看起来完全正常。

修复的形态值得记住：新增 `DocumentFailureRecorder` / `MediaAnalysisFailureRecorder` **两个独立 Bean**，方法标 `@Transactional(propagation = Propagation.REQUIRES_NEW)`。

两个容易踩的点：

1. **必须是独立 Bean**。Spring 事务靠代理，同类自调用不走代理——`@Transactional` 加在同类方法上等于没写，「看起来修了但没生效」。
2. **不能换成 `NESTED`**。`NESTED` 用 savepoint，外层回滚仍会带走它；`REQUIRES_NEW` 挂起外层、自己提交，外层怎么滚都带不走这行「无论如何都必须留下的事实」。

同一批还撞上两个同族的 ORM 隐式行为：

- **`@TableLogic` 列的软删不能用 `updateById`**：赋值被静默忽略，`deleted_at` 仍 NULL，空间「删了又没删」——列表查不到但唯一索引仍被它占着，同名重建报 1001。
- **`ux_async_job_dedup` 把 `SUCCEEDED` 也算占用**：固定去重键 `doc-parse:{id}` 让文档**只要成功解析过一次，之后所有 reindex 都永远入不了队**——接口返回 202、文档停在 `PARSING`、块数归零、**日志里连一条失败都没有**。

这三个缺陷的共同点是：**所有直观线索都是干净的**（无异常、无 ERROR、响应码正确），真相只在「库里的状态与接口的承诺不一致」这一层。排查手段只有一个：不信响应码，直接查库。这与第 6 批的 XADD 早于事务提交（D-091）是同一个家族的坑。

### 5j.6 四个冒烟脚本自身的假断言（第六次复现"测试自身出错"）

| 断言 | 为什么错 |
| --- | --- |
| `check_true "…" && echo True \|\| echo True` | **两边都 True，永不红**——这类断言写出来就已经失效，且看不出失效 |
| `mc stat 'local/diewei/...'` | `mc` 的 `local` 别名指向 `localhost`，用它访问桶报 `AccessDenied`。改用 `probe` 别名（容器内 `mc alias set probe http://127.0.0.1:9000 …`） |
| 桶删除判定「退出码非 0」 | 403 也是非零退出码，会误判成功。改为解析 `--json` 输出的 `status` 字段 |
| reindex 任务按固定去重键精确匹配 | 改成 `LIKE 'doc-parse:{id}:%'` 前缀匹配。**否则改了键规则（D-109）之后断言会假红** |

另有两处「因为环境缺口而误红」：`worker 日志无 ERROR` 把假 PDF 的**预期** `PARSE_FAILED` 也算进来（排除 `DOCUMENT_PARSE`）；`analyze` 恒 500 其实不是代码错，是**网关三个模型全部不接受图片输入**（R-EXT-10）。

### 5j.7 门禁与冒烟

| 组 | 内容 | 结果 |
| --- | --- | --- |
| 1 | `mvn -o -B test`（含 ArchUnit AR-01~AR-08） | **225 用例全绿** |
| 2 | `mvn -o -B clean package -DskipTests` | jar **95036790** 字节 |
| 3 | 三个生成器 `--check` | 157 接口 / 111 错误码 / 219 schema |
| 4 | `pnpm build` | 通过（4.31s） |
| 5 | `flutter analyze` + `flutter test` | No issues / 2 passed |
| 6 | `smoke_knowledge.sh` | **PASS=86 FAIL=0**（10 节） |
| 7 | `smoke_media.sh` | **PASS=82 FAIL=0**（14 节） |
| 8 | 上游与对象存储探活 | `GATEWAY_MODELS` 3 个可用；`EMBEDDINGS_ENDPOINT_HTTP=404`、`VISION_INPUT_HTTP=400` 属已知环境缺口；`S3_HEALTH=200`、`S3_BUCKET_PROBE=403`（桶已建、探针用只读凭据） |

### 5j.8 真实上游与真实对象存储实测

对象存储这一批是**真打通的**：`gate_stage6_batch7.sh` 第 8 组直接 `curl -X PUT` 打预签名 URL 上传真实字节，再让解析链路把它读出来解析成块——预签名不可用会立刻红，不是构造数据。

图片分析则**打不通**，且原因不在代码：

```
POST /v1/chat/completions  {messages:[{role:user,content:[{type:text…},{type:image_url…}]}]}
group/never-stuck              → 400 invalid_request_error
workbuddy/deepseek-v4.1-flash  → 400 invalid_request_error
workbuddy/hy4flash-free        → 400 … model provider's code unsupported_image
/v1/responses、/v1/messages    → 同样 400
```

`/v1/models` 里三个模型都声明了 `modalities.input: ["text","image"]`，**但实际后端不接受**——声明只是路由组的元数据。这条登记为 **R-EXT-10**，与第 6 批的 R-EXT-09（无 embedding 上游）同一类：「契约要求的能力在当前环境无法验证」。

代码侧因此做了一次真实修正：`MediaAnalysisService` 原本只 catch `BizException`，而网关按 D-079 只抛 `ModelUpstreamException`，于是上游 400 落到 `@ExceptionHandler(Exception.class)` 变成 `1007 INTERNAL_ERROR`——用户看到「服务器内部错误」，完全无法判断是「这个模型不支持图片」。现在按 `e.upstreamStatus() == 400` 翻译成 `MODEL_LACKS_VISION (1605)`。

### 5j.9 遗留

| # | 缺口 | 影响 | 计划 |
| --- | --- | --- | --- |
| K1 | **本环境网关不接受图片输入** | `analyze` 只能验证失败路径，真实多模态结果未跑通 | 换支持 VISION 的上游后补一次真实分析（R-EXT-10） |
| K2 | **本环境无 embedding 上游**（第 6 批遗留） | 知识库检索只验证了 1509 失败路径，向量召回未真跑 | 同上（R-EXT-09） |
| K3 | **ASR / TTS 无供应商** | `transcribe` / `speech` 只返回 1806 / 1807 | 第 8 批或阶段 7 接真实供应商 |
| K4 | WEBP 不剥 EXIF | 仅 JPEG/PNG 剥了；WEBP 的地理位置仍会留在对象里 | 观察真实上传类型分布再决定 |
| K5 | 无 `pg_trgm` GIN 索引 | 千级切片下顺序扫可接受 | 数据量上来前加 |
| K6 | `@ConditionalOnProperty` 意味着未配 `diewei.storage.endpoint` 时整个应用起不来 | 单机演示不受影响（yml 有默认值） | 写进运维文档；多环境部署时必配 |

### 5j.10 风险变化

| 风险 | 变化 |
| --- | --- |
| **R-ARC-09 / R-EXT-08** | 保持已关闭（第 6 批） |
| R-EXT-09 无 embedding 上游 | **保持开放**，本批再次确认（`/v1/embeddings` 404），且现在它同时挡住知识库检索 |
| **新增 R-EXT-10 网关不接受图片输入** | 媒体分析的真实结果无法验证（禁令 10：不编造未验证的第三方能力） |
| 新增：「事务内写失败状态会被回滚」类缺陷 | 已由 D-111 钉住范式（独立 Bean + `REQUIRES_NEW`），后续所有失败落库点必须是这个形态 |
| 新增：「框架托管列被静默忽略」类缺陷 | 已由 D-112 钉住（`@TableLogic` 列一律显式 SQL），与 `isXxx()` / JSONB / `inet` 三个老坑归入同一处置方式 |
| 新增：唯一索引参与 `SUCCEEDED` 导致任务永久入不了队 | 已由 D-109 钉住（去重键必须带代号） |

---

## 五之十一、额度预扣泄漏修复（2026-12-07，第 7 批后补，非新增批次）

### 5k.1 怎么发现的

演示账号查账时 `reserved_amount` 挂着 **2 笔 12-04 的预扣**（`chat:probe-cancel-1`、`chat:chat-cancel-0001`），
账户可用额度被永久压低 4096，而这两笔对应的消息早就 `CANCELLED` 了。
「额度充足但可用额度莫名变少」这类问题的可怕之处在于：没有任何报错、没有 ERROR 日志、流水表看起来一切正常。

排查过程中**两次判断被实测推翻**：先以为是取消路径整体漏退（场景 A 实测正常释放），
再以为是 `ref_id` 对账口径写错（改为 `:settle`/`:release` 后缀后仍未配对数从 78 降到 2）。
最后靠「同一笔预扣的流水按时间排列」才看清真相。

### 5k.2 三个独立缺陷（D-116）

| # | 缺陷 | 现象 | 修法 |
| --- | --- | --- | --- |
| 1 | **同一笔预扣被终结两次** | 流水 `275 RESERVE -2048 → 276 RELEASE +2048 → 277 SETTLE 0`。两次都「成功」，因为 `GREATEST(reserved - ?, 0)` 第二次减掉的是**别的并发轮次的预扣** | `QuotaService.settle/release` 加「锁账户行（`FOR UPDATE`）+ 查终态流水」，已终结则静默返回 |
| 2 | **`failEarly` 不回收预扣** | `rebuildTurn` 失败时只把消息标 `FAILED`，`StaleTurnReaper` 又只扫 `PENDING` → 它的预扣再没人管 | `releaseReservation` 提升为 public，`failEarly` 复用同一套键推导 |
| 3 | **卡在 `STREAMING` 的消息无人回收** | 进程被 kill / SSE 线程被 OOM 打断 → 消息永远 `STREAMING`，预扣永久占用。**数据看起来「正在进行中」，不像异常** | 新增 `MessageMapper.listStaleStreaming`，回收器补第二路扫描，阈值 15 分钟 |

**关键认知：取消 ≠ 退款。** 契约原文（`docs/04-api/API_SPEC.md:938`）写的是「已生成内容保留并标记 CANCELLED……**额度按实际已产生 token 结算**」。
用户点停止时已经看到的 token 是真实成本，退掉等于平台为「点了停止」付费。
所以 `MessageService.cancel()` 改成**只在 `PENDING → CANCELLED` 时释放**；`STREAMING → CANCELLED` 交给持流方按实际用量 `settle`。

### 5k.3 改动清单（7 个文件 + 2 个脚本）

| 文件 | 改动 |
| --- | --- |
| `diewei-server/diewei-domain/.../billing/mapper/QuotaTransactionMapper.java` | 新增 `findTerminal(tenantId, settleKey, releaseKey)` |
| `diewei-server/diewei-domain/.../billing/mapper/QuotaAccountMapper.java` | 新增 `lockAccount(...)`（`FOR UPDATE`） |
| `diewei-server/diewei-application/.../billing/QuotaService.java` | `settle`/`release` 统一先锁后判；常量 `SETTLE_SUFFIX`/`RELEASE_SUFFIX` |
| `diewei-server/diewei-application/.../chat/MessageService.java` | `releaseReservation` 改 public；`cancel` 按 `PENDING`/`STREAMING` 分流 |
| `diewei-server/diewei-application/.../chat/ChatStreamService.java` | `failEarly` 加 `userId` 参数并回收预扣 |
| `diewei-server/diewei-domain/.../conversation/mapper/MessageMapper.java` | 新增 `listStaleStreaming(...)` |
| `diewei-server/diewei-application/.../chat/StaleTurnReaper.java` | 双路扫描 + `stale-streaming-minutes`（默认 15） |
| `database/scripts/reconcile_quota_reservations.sh` | **新增**：对账工具，默认只报告，`--apply` 才补齐；默认只处理 30 分钟前的预扣 |
| `database/scripts/smoke_quota.sh` | **新增**：四场景 22 条断言 |

### 5k.4 验证

- **`bash database/scripts/smoke_quota.sh` → `PASS=22 FAIL=0` `SMOKE_QUOTA_PASSED`**
  - 场景 1 PENDING 取消：终态流水恰好 1 条、是 RELEASE 不是 SETTLE、重复取消不多写、`reserved` 回 0
  - 场景 2 连 SSE 后取消：恰好 1 条 **SETTLE**、`reserved` 回 0
  - 场景 3 陈旧 `STREAMING`：被回收器接管 → `FAILED` + `1305` + 恰好 1 条 `:release`、`reserved` 回 0
  - 场景 4 本次运行内无重复终结 + 全库 `available` 自洽
- **既有 9 套冒烟全部复跑通过**：`smoke_auth` 48 / `smoke_agent` 118 / `smoke_model` 57 / `smoke_byok` 48 / `smoke_chat` 77 / `smoke_memory` 107 / `smoke_worker` 32 / `smoke_knowledge` 86 / `smoke_media` 82 —— **合计 655 条断言零失败**
- **历史脏数据已对账**：2 笔 12-04 遗留预扣补齐 `:release`，演示账号 `reserved 4096 → 0`、`available 193331 → 197427`
- `mvn -o -B -q -DskipTests clean package` EXIT=0

### 5k.5 冒烟脚本踩到的三个测试陷阱（写测试时同样会踩）

1. **`trg_message_updated_at` 是 `BEFORE UPDATE`，会把 `updated_at` 强行改成 `now()`** →
   用 `UPDATE ... SET updated_at = now() - interval '20 minutes'` 伪造「陈旧消息」完全无效
   （`RETURNING` 显示的是你写的值，`SELECT` 读回来是 `now()`）。必须临时 `DISABLE TRIGGER` 才能造出陈旧行。
2. **不能靠 INSERT 复制一条陈旧行**：`ux_message_idem` 唯一索引不允许两个消息共用 `idempotency_key`。
3. **`space` 与 `amount` 的正负**：`RESERVE` 流水 `amount` 是**负数**（-2048），对账时 `sum(-amount)` 才是占用量。

### 5k.6 遗留

| # | 缺口 | 影响 | 计划 |
| --- | --- | --- | --- |
| Q1 | 历史那条「双重终结」流水（id 276/277）**删不掉也改不掉**（`trg_quota_transaction_append_only`） | 只影响审计视角；账户口径已由对账脚本校正 | 保留为历史证据，`smoke_quota.sh` 用流水水位把历史与本次运行分开断言 |
| Q2 | 对账脚本目前靠人工跑 | 若将来再次出现泄漏，不会自动发现 | 第 8 批做额度域时接入定时对账 + 监控指标 |
| Q3 | 单账户粒度 `FOR UPDATE` | 同一用户并发结算会串行（一条 `UPDATE` 的时长） | 可接受，暂不优化 |

---

## 五之十二、App 端产品原型 v1（2026-12-07，第 7 批后补，非新增批次）

用户要求在写 Flutter 页面之前先出产品原型图，确认后再实现。本轮交付 **33 屏静态 HTML 原型 + 5 张整页截图**，代码零改动。

### 5l.1 交付物

| 文件 | 内容 |
| --- | --- |
| `docs/06-ui-prototype/index.html` | 总览：设计语言、信息架构、**D1~D6 六个待拍板的产品判断**、与后端对齐情况 |
| `docs/06-ui-prototype/proto-1-onboard.html` | ① 认证与首页 · 8 屏（P-03/P-04 正常态与错误态/P-08/P-05/P-10 有数据与空态/P-20/P-21） |
| `docs/06-ui-prototype/proto-2-chat.html` | ② 聊天与记忆 · 8 屏（P-30 流式中/已停止/失败/引用、P-32 长按菜单、P-40/P-42/P-45） |
| `docs/06-ui-prototype/proto-3-growth.html` | ③ 成长与知识库 · 6 屏（P-50/P-51/P-52/P-60/P-61/P-63） |
| `docs/06-ui-prototype/proto-4-account.html` | ④ 模型 · 用量 · 我的 · 8 屏（P-72/P-73/P-80/P-81/P-82/P-90/P-96/P-98） |
| `docs/06-ui-prototype/proto.css` | 设计令牌，取值对齐 `diewei-app/lib/core/theme/app_theme.dart` |
| `docs/06-ui-prototype/shots/*.png` | 5 张整页截图（无头 Edge + CDP 生成） |
| `database/scripts/shot_prototype.sh` | 一键渲染 + 截图（起静态服务 8031 + 无头 Edge 9222） |
| `database/scripts/cdp_prototype_shot.py` | CDP 截图脚本（先量 `scrollHeight` 再按整页截，否则只截到视口） |

### 5l.2 约束

- **纯静态、零外部依赖**：不引 CDN、不引 UI 框架，断网可打开。
- **设计令牌复用代码里的真值**：`#3F51B5` 靛青、圆角 12、间距 16、字体 `DieweiSans`。原型与将来真机不会出现两套视觉。
- **数字取演示账号真实值**：额度 197,427 可用 / 2,573 已用、12 条记忆、47 个会话，不编数据。
- **未实现的能力明确置灰并写原因**，不做能点但点了没反应的假可用界面。

### 5l.3 原型里刻意做的取舍

1. **底部五个页签**（对话 / 记忆 / 成长 / 知识 / 我的），比 `APP_PAGE_LIST.md` 的四页签多一个「知识」。知识库是用户主动投喂的高频动作，埋在「我的」下会被遗忘，而它正是产品区别于聊天机器人的地方。
2. **成长档案不给任何可增长的数字游戏化**：没有等级、经验值、进度环、称号、亲密度。只用 3 个真实计数（对话次数 / 记住的事 / 读过的文档）+ 人格版本时间线表达进化。理由：一旦有数字能涨，用户就会为了让数字涨而聊天，产品从「工具」变成「养成游戏」——这是品牌红线。
3. **取消生成不等于退款**：界面写「已生成的内容保留」+「按实际消耗结算」，不误导用户以为点了停止就不花钱（与 D-116 一致）。
4. **只显示密钥后 4 位**、邮箱脱敏、当前设备不给「踢自己」、注销要求手输邮箱并列出具体将失去的数据量。

### 5l.4 与后端接口的对齐

- **可直接联调**：认证 12 + 资料 4 + 设备 3 + Agent 17 + 会话 7 + 消息 6（含 SSE）+ 记忆 7 + 待确认与冲突 5 + 人格生成 1 + 知识库 11 + 媒体 8 + 模型 1 + BYOK 4 + 设置 2。
- **接口未实现、原型先画**（第 8 批）：`GET /usage/summary`、`GET /usage/transactions`、`GET /subscription`、`POST /me/export`、`DELETE /me`。
- **环境当前验证不了**：图片理解（网关不收图）、embedding / 语义检索（无上游，稳定 1509）、语音（1806/1807）。

### 5l.5 下一步

等用户对 **D1~D6** 拍板后，再按原型实现 Flutter 页面（先做认证 + 首页 + 对话这 3 个 P0 页，其余按页签推进）。**未确认不动代码。**

---

## 五之十三、三缺陷 + 一隐性缺陷修复（2026-12-07，第 7 批后补，非新增批次）

用户在审核第 7 批时问「推荐聊天对接哪个 agent」，横评三个模型的过程中发现四处真实缺陷。按用户指示「先修改完 再开新批」，先修完再开第 8 批。

### 5m.1 模型选型结论（D-087 的补充事实）

| 维度 | `group/never-stuck` | `workbuddy/deepseek-v4.1-flash` | `workbuddy/hy4flash-free` |
| --- | --- | --- | --- |
| 首字延迟 | 800~1961ms | **805~878ms** | 3789~5237ms |
| 整段延迟 | 2534~3619ms | 1816~2455ms | 4276~5255ms |
| 上下文 | 1000000 | 1000000 | 960000 |
| 单价（入/出，每 token） | 1.5e-7 / 6e-7 | 1.5e-7 / 6e-7 | 0（免费） |
| reasoning 档位 | none/low/high/max | none/low/high/max | **只有 high（不能降）** |
| 小 `max_tokens` 下正文 | 正常 | 正常 | **恒为空，思维链被当正文吐出** |
| 视觉（base64） | 可用 | 可用 | 可用 |

**结论**：默认 `group/never-stuck`（路由组自动切换，可用性最好），需要确定行为时手动绑 `deepseek-v4.1-flash`（最快、最省 token），**`hy4flash-free` 不做 CHAT 默认**——`max_output_tokens ≤ 200` 时正文必为空，用户会直接看到「嗯，用户说他最近总是拖延……」这类思维链。另经实测确认 `group/never-stuck` 的路由目标就是 `workbuddy/deepseek-v4.1-flash`（embeddings 报错里暴露了 `11351:embedding model [deepseek-v4.1-flash] not found`，且两者耗时与 token 分布几乎一致）。

### 5m.2 四个缺陷

1. **同步路径丢错误码**：`POST /conversations/{id}/messages`（不带 `stream`）在模型不可用时返 `{"code":"1007"}` + HTTP 500，日志真相是上游 `401 authentication_error`；而流式路径同场景能正确给 `1601/1604`——同一个失败两条路径给出两种可观测性。根因：`MessageService.send` 的 `catch (RuntimeException e)` 里 `throw e` 把 `ModelUpstreamException` 原样抛给 api 层，`GlobalExceptionHandler.handleAny` 只特判两个 Spring Security 异常。**修法**：application 层 `translateFailure` + `userFacingOf` 六档文案（D-117）。
2. **`analyze` 误报 1605**：图片以预签名 URL 交给上游，magpie 把 `image_url` **透传给云端 provider 由它去拉**，`http://127.0.0.1:9000/...` 是回环地址云端拉不到 → `400/11133` → 被翻译成「当前模型不支持视觉」，**把用户引向一个换哪个模型都无效的方向**。**修法**：改 base64 内联，并抽 `MediaImageEncoder` 统一编码口径（D-118）。
3. **价格单位小 1000 倍**：`V9__local_gateway_provider.sql` 把 magpie 报的 per-token 价（`0.00000015`）写进了 per-1K 列，小 1000 倍。**修法**：新建 `V12__fix_local_gateway_price_unit.sql` → `0.000150`/`0.000600`，带三段 `RAISE EXCEPTION` 自检 + `COMMENT ON COLUMN` 钉住换算口径；**不补 `billing_rule`**（D-119）。
4. **带图对话从未把图发给上游（隐性，最严重）**：`insertParts` 真的写了 `part_type='IMAGE'`、`ref_count` 也真的加了，但 `ChatService.toRequest` 只发文本——全仓 `new GatewayMessage(...)` 只有 `MediaAnalysisService` 那一处传了第三个参数。后果：用户发图问颜色，模型收不到图却照样回答，而 `smoke_media.sh` 那条「带图对话成功（code=0）」**在图片根本没发出去时也会绿**——绿得毫无意义。**修法**：`ChatService.imageUrlsOf` 读回图片分段 → `MediaImageEncoder` 编码 → 作为本轮 USER 的 `imageUrls`；读不到图必须抛（`MEDIA_NOT_FOUND`/`MEDIA_EXPIRED`），不能静默跳过（D-120）。

### 5m.3 R-EXT-10 被推翻

第 7 批登记的「本环境网关不接受图片输入」**不成立**。2026-12-07 复测：

- `data:image/png;base64,...` 形态**三个模型全部 200 且答对**。判别性测试（白底 3 个黑圆点问数量）：有图答 `3`、无图对照只给同一句文字答 `1`——不是猜的。
- 尺寸 128 / 512 / 1024 / 1600px 全部可用，最大测到 base64 **7502KB**；2200px（raw 14.5MB、请求体 19.4MB）也 200。
- 公网 URL（`httpbin.org/image/png`）同样 200；**只有私网 URL 不行**。
- 假图/损坏图（stub JPEG）返回 `400/400101`，与「拉不到」「不支持」**同一个 400，无法靠错误码区分**。

第 7 批之所以判错，一半是当时只试了 URL 形态，另一半是**探针本身用了 1x1 透明占位图**——那种图会被上游按「解码失败」拒成 400，与「不支持视觉」不可区分。门禁第 8 组的探针已换成 96x96 纯色 PNG，且 `VISION_INPUT_HTTP` 从「只记录」升级为**参与门禁判定**（`GATE8C`）。

### 5m.4 验证

| 项 | 结果 |
| --- | --- |
| `mvn -o -B test` | **225 用例全绿**（application 132 + common 26 + domain 9 + security 32 + gateway 18 + boot ArchUnit 8），BUILD SUCCESS |
| `mvn -o -B clean package` | EXIT=0，jar **95043580** 字节 |
| `smoke_media.sh` | **PASS=91 FAIL=0**（第 7 批 82）——新增「回复认得出蓝/紫/靛」「分析返回非空描述」「analyze 走成功路径没有上游失败 WARN」 |
| `smoke_knowledge.sh` | PASS=86 FAIL=0（无回归） |
| `smoke_chat.sh` | PASS=77 FAIL=0 |
| `smoke_quota.sh` | PASS=22 FAIL=0（`SMOKE_QUOTA_PASSED`） |
| V12 迁移 | `12|fix local gateway price unit|true`；价格实测 `0.000150/0.000600`、免费模型 `0/0`；`billing_rule` 仍 11 行 |
| 门禁第 8 组 | `GATEWAY_MODELS` 三模型在、`EMBEDDINGS_ENDPOINT_HTTP=404`（已知缺口）、`VISION_INPUT_HTTP=200`、`S3_HEALTH=200` |

**一处失败需要说明**：完整门禁 `gate_stage6_batch7.sh` 第 5 组（`flutter analyze`）报 21 issue / 12 error，全部集中在 `diewei-app/lib/features/{account,chat,knowledge,memory}/` 与 `lib/core/widgets/state_views.dart` —— 这些是**App 页面实现工作正在进行的文件**（不在本批范围内，且与后端修复无交集）。后端 8 组里的第 1/2/3/4/6/7/8 组全绿。

### 5m.5 决策

D-117（错误码翻译位置）/ D-118（图片一律 base64 + 共用编码组件）/ D-119（价格 per-1K 口径 + `billing_rule` 留空）/ D-120（带图对话必须读回图片分段）。

---

## 五之十四、App 端 Flutter 页面实现（2026-12-07，按原型 D1~D6 落地）

用户看到 `docs/06-ui-prototype/` 的 33 屏原型后说「开始实现」。本轮把**底部五页签的主干全部写成真页面并接真后端**，不是静态壳、不是假数据。

### 5n.1 代码规模

`diewei-app/lib` 共 **38 个 Dart 文件 / 10532 行**，本次新增约 **6000 行**（新增目录 8 个）。

| 层 | 文件 |
| --- | --- |
| 模型 `domain/models/` | `agent.dart` 408、`conversation.dart` 411、`knowledge.dart` 364、`memory.dart` 450、`me.dart` 298、`api_key.dart` 163 |
| 仓库 `data/repositories/` | `agent_repository.dart` 162、`conversation_repository.dart` 130、`memory_repository.dart` 157、`knowledge_repository.dart` 121、`me_repository.dart` 71 |
| 网络 `core/` | `sse_client.dart` 226（逐行切 SSE）、`payload.dart` 45（JSON 类型安全取值）、`format/formatters.dart` 153、`widgets/state_views.dart` 223（6 态骨架） |
| 页面 `features/` | `shell/home_shell.dart` 151（五页签）、`chat/chat_tab.dart` 774 + `chat_controller.dart` 536 + `message_bubble.dart` 257、`memory/memory_tab.dart` 818 + `memory_editor.dart` 248、`growth/growth_tab.dart` 736、`knowledge/knowledge_tab.dart` 599、`account/account_tab.dart` 967 |

### 5n.2 页面完成度（对着原型的 P 编号）

| 页签 | 已完成 | 明确置灰并写原因 |
| --- | --- | --- |
| 对话 | 会话列表（今天/昨天/本周/更早四段分组）、新建/重命名/归档/删除（二次确认带消息条数）、消息气泡（用户/助手、流式光标、失败态、token 用量与时间）、输入与发送、停止生成、重新生成、删除单条 | — |
| 记忆 | 列表、搜索、编辑、锁定、删除、待确认队列、冲突裁决 | 向量召回相关提示走后端 1509 文案 |
| 成长 | 三个真实计数（对话轮次 / 记住的事 / 知识文档）、熟悉话题、人格版本时间线、成长摘要 | 无等级/经验/亲密度（品牌红线） |
| 知识 | 空间列表、文档列表、状态徽标 | 上传与检索依赖 S3 预签名，可用但无 embedding 上游时检索返 1509 |
| 我的 | 资料、额度、设置、登录设备、退出登录 | 「导出我的数据」「注销账号」明写「接口未实现（第 8 批）」并给出缺什么 |

### 5n.3 联调中发现并修掉的 6 个真缺陷

前 4 个是「页面能画出来但用不了」，后 2 个是活体测试打出来的。

1. **登录后四个页签永远显示「还没有 Agent」**。`bootstrap()` 里有 `await loadAgents()`，但走登录页进来的路径没有——`LoginPage._submit` 只调 `onLoggedIn(user)`，而它只设 `_user` 就 `notifyListeners()`。修法：`onLoggedIn` 改 `async` 并在通知后 `await loadAgents()`（D-121）。
2. **对话页永远停在转圈**。`didUpdateWidget` 里比较 `oldWidget.state.currentAgent` 与 `widget.state.currentAgent`——两者是**同一个 `AppState` 实例**，读到的永远是最新值，比较恒为「没变」。首帧建控制器时 `currentAgent` 还是 null，此后通知到达也不重建。修法：四个页签各留一个 `int? _boundAgentId` 快照字段参与比较（D-122）。
3. **`ApiException` 缺 `isNetwork`**，无网络时页面走到「未知错误」分支而不是「网络不可用」的 6 态之一。补 `bool get isNetwork => httpStatus == null && code.isEmpty;`。
4. **发送键没有可访问名**（纯图标 `IconButton`），无头浏览器按 `aria-label` 找不到它。给发送/停止两个按钮各套 `Tooltip(message: '发送')` / `Tooltip(message: '停止生成')`。**这不是为了测试好看**：TalkBack 与 VoiceOver 同样读不出来。
5. **用户自己发的消息状态永远是 `pending`**（活体测试打出来的）。占位换真消息时只 `copyWith(id:, seq:)` 没改 `status`，而「删除这条消息」要求 `status.isTerminal` → 用户那句话永久置灰直到重进会话。修法：`copyWith(id:, seq:, status: MessageStatus.completed)`（D-125）。
6. **流式收尾后不补模型与用量**。`modelCode` / `promptTokens` / `completionTokens` / `latencyMs` 只在落库行上，SSE 事件里没有，不回拉则气泡底部那行要退出会话再进来才出现。修法：`case 'done':` 末尾 `unawaited(_reloadMessage(messageId))`（D-125）。

### 5n.4 三层验收证据

| 层 | 命令 | 结果 |
| --- | --- | --- |
| 静态检查 | `flutter analyze` | **No issues found!** |
| 组件测试 | `flutter test test/widget_test.dart` | **2/2** |
| 活体端到端 | `DIEWEI_LIVE_BASE=http://127.0.0.1:8080 flutter test test/live_chat_test.dart` | **LIVE_CHAT_OK** |
| Web 构建 | `flutter build web --release --dart-define=API_BASE_URL=http://localhost:8080` | EXIT=0 |
| 界面截图 | `bash database/scripts/shot_app.sh` / `--chat` | 8 张，见下 |

活体测试的实测输出（真令牌、真 SSE、真模型）：

```
LIVE_CHAT_OK agent=45 conversation=170 userMessage=284 assistantMessage=285
deltaCount=40 replyChars=66 promptTokens=177 completionTokens=64
latencyMs=1340 model=never-stuck
```

`deltaCount=40` 证明回复是**逐段流进来的**（记的是每次通知时助手正文长度的去重序列），不是一次性填充。

截图：`docs/05-engineering/assets/app/` 下 `01-login` / `02-chat` / `03-memory` / `04-growth` / `05-knowledge` / `06-account` / `07-chat-list` / `08-chat-history`，视口 430×932。

### 5n.5 一个必须写下来的验收边界：CDP 打不进 Flutter 输入框

原计划「无头浏览器打字 → 点发送 → 截到流式回复」**做不到**，试了 12 轮探针后判定：

- `Input.insertText`、`Input.dispatchKeyEvent`、直接改 `textarea.value` 三种都能把字写进 Flutter 的语义镜像 DOM，**截图看着完全正常**，但 Dart 侧 `TextEditingController` 不更新，`_composer.text` 仍是空，点发送被 `if (text.trim().isEmpty) return;` 吃掉——**一个网络请求都不会发出**。界面看起来一切正常，这是最误导人的地方。
- 真实编辑元素在 `flt-text-editing-host` 里的 `<input class="transparentTextEditing">`，但它 `rect=[0,0,0,0]`，focus 与 `insertText` 都无效。
- 登录页的两个输入框走同一条镜像路径**却完全可用**——差异原因未查明，但足以证明「不是 CDP 一律不行」。

于是证据链改成两段互相咬合：**「能发能收」由 `test/live_chat_test.dart` 证明**（跑的是 App 自己的 `ConversationRepository` + `SseClient` + `ChatController`，只是不经过浏览器）；**「后端写的那条正文能渲染到用户眼前」由截图 + 列表卡片断言证明**（D-123/D-124）。

第二个边界：进到会话页后，**气泡正文不在语义树里**——`document.body.innerText` 只剩 34 字（返回 / Agent 名 / 会话标题 / 新建对话），`flt-semantics` 节点数掉到 0。CanvasKit 把文本画进画布，只有带交互语义的节点才被提升到 DOM，气泡是纯展示。所以那条断言只能落在**会话列表卡片的消息预览**上（预览来自库里真数据），会话内正文靠截图。**像素正确不等于可断言**，这条要写进门禁说明，否则下一个人会以为截图绿了就等于验过了。

### 5n.6 复现

```bash
bash database/scripts/start_demo.sh                    # 后端 8080
bash database/scripts/build_web.sh                     # flutter analyze + test + build web
bash database/scripts/serve_web.sh                     # 前端 8081
DIEWEI_LIVE_BASE=http://127.0.0.1:8080 \
  (cd diewei-app && flutter test test/live_chat_test.dart)   # 活体端到端
bash database/scripts/shot_app.sh                      # 六张静态页截图
bash database/scripts/shot_app.sh --chat               # 列表断言 + 会话截图
```

### 5n.7 决策

D-121（登录成功即补拉 Agent 列表）/ D-122（页签绑定用快照 id 而非比较同一实例）/ D-123（活体测试作为第三层证据，默认 skip）/ D-124（CDP 不能验证 Flutter 输入；断言只落在语义树暴露的节点）/ D-125（用户消息立即 completed + 流结束后回拉一条）。

---

## 五之十五、阶段 6 完成明细（第 8 批：订阅 / 额度 / 用量 / 账号注销）

> 本批的 11 个端点里，有 9 个是「查询自己有什么」，真正的难点在最后两个：
> 「注销一个账号」要把 44 张业务表按外键拓扑序清掉、三张事实表脱敏保留、
> 再删掉用户与租户——而这一切发生在异步任务里，用户看不到任何中间过程。

### 5o.1 端点清单（11 个，契约 `API_SPEC.md` subscription/quota/usage/account 段）

| # | 方法 | 路径 | 说明 |
| --- | --- | --- | --- |
| 1 | GET | `/api/v1/plans` | 套餐列表，**`auth=NONE` 公开接口**（落地页与 App 套餐页） |
| 2 | GET | `/api/v1/quota` | TOKEN/STORAGE 两类账户；`availableAmount` 直接读库不重算 |
| 3 | GET | `/api/v1/quota/transactions` | 流水游标分页倒序；管理员备注脱敏为「运营调整」 |
| 4 | GET | `/api/v1/usage/summary` | 按日聚合 token/成本/调用数/失败率，默认 30 天 |
| 5 | GET | `/api/v1/usage/by-model` | 按模型聚合，倒序 |
| 6 | GET | `/api/v1/subscription` | 当前订阅；**无订阅时 `data` 为 null 而不是 1705** |
| 7 | POST | `/api/v1/subscription/change` | 变更订阅；升级即时、降级周期末；**付费档返 1706 不伪造成功** |
| 8 | POST | `/api/v1/subscription/cancel` | 取消自动续费；幂等，不改 `status` |
| 9 | POST | `/api/v1/account/deletion-request` | 提交注销，**返 202**；7 天冷静期 |
| 10 | GET | `/api/v1/account/deletion-request` | 查询状态；`PENDING_DELETION` 下仍可调（1103 例外） |
| 11 | POST | `/api/v1/account/deletion-request/cancel` | 撤销注销；仅冷却期可撤（1905 表示已开始执行） |

### 5o.2 注销全链路（本批最重的一块）

```
POST /account/deletion-request (202)
  ├─ 校验密码（1907）
  ├─ data_deletion_request(scope=FULL_ACCOUNT, status=PENDING, execute_at=now+7d)
  ├─ app_user.status = PENDING_DELETION
  └─ 吊销其余会话（保留发起申请这一条，D-133）
        ↓ 7 天冷静期（随时可撤销 → CANCELLED + ACTIVE）
        ↓ AccountDeletionSweeper（@Scheduled 每 10 分钟）
        ↓ PENDING → SCHEDULED → jobQueue.enqueue(DELETION, tenantId 显式传, D-134)
        ↓ MemoryDeletionJobHandler 按 scopeType 分派 FULL_ACCOUNT（D-126）
        ↓ AccountPurgeService.purge()
            ├─ SET LOCAL diewei.allow_append_only_mutation='on'
            ├─ 44 张业务表按外键拓扑序 DELETE
            ├─ 3 张事实表脱敏（quota_transaction 键改写为 anonymized:<id>，D-128）
            ├─ 每阶段写 step_status（断点可续）
            ├─ DELETE app_user
            └─ 租户内无用户 → DELETE tenant
```

**为什么必须开 `diewei.allow_append_only_mutation`**：`audit_log` 与 `quota_transaction` 挂着 `trg_*_append_only`（`BEFORE DELETE OR UPDATE`），任何 UPDATE 都会被拒成 `restrict_violation`。`SET LOCAL` 随事务结束失效，不会漏到连接池的下一次请求。

**为什么必须改写 `idempotency_key`**：`ux_quota_tx_idem (tenant_id, idempotency_key)` 在 `tenant_id` 被压成 0 后，两个租户的 `chat:<消息id>:settle` 会撞键——**第一个账号注销成功、第二个必然抛 `DuplicateKeyException`**。这个坑第一轮冒烟（只注销一个账号）是绿的。

### 5o.3 库 ↔ 契约的四处错位（都在出口映射，不动库）

| 库值 | 契约值 | 处理 |
| --- | --- | --- |
| `data_deletion_request.status` = `PENDING`/`SCHEDULED` | `COOLING` | 折叠（D-127）；改库要重建两个部分索引 |
| `quota_transaction.tx_type` = `ADJUST` | `ADMIN_ADJUST` | 改名（D-095 口径） |
| `subscription_plan.tier` = `int` | `tier` = `string` | `String.valueOf` |
| `data: null` | 契约要求字段存在 | `non_null` 会整个省掉字段 → 冒烟用「字段不存在」判 |

### 5o.4 验证

| 项 | 结果 |
| --- | --- |
| `database/scripts/smoke_billing.sh` | **PASS=117 FAIL=0**（三轮 `71→91→117`） |
| 单测 | **161**（application，含新增 `BillingRulesTest` **29**）+ `ArchitectureTest` 8 |
| `bash database/scripts/gate_stage6_batch8.sh` | **`ALL_GATES_PASSED`**（八组） |
| 既有十套冒烟回归 | `auth 48 / agent 118 / model 57 / chat 77 / byok 48 / memory 107 / worker 32 / quota 22 / knowledge 86 / media 91`，**全部 0 失败** |
| 打包 | jar **95107926** 字节 |
| 契约生成器 | 157 接口 / 111 错误码 / 219 schema，`--check` 全过 |
| 规模 | 新增 **33 个 Java 文件 / 3010 行**，改 **15 文件 `+336/-147`**；全仓 main **373 文件 40569 行**、test **21 文件 3797 行**；**本批无新增迁移**（仍 12 份） |

**冒烟里值得记住的几条断言**（都是「能证伪」的写法，不是「返回 200 就算过」）：

- 连续两轮注销——第二轮才炸出脱敏撞唯一索引
- 冷静期内**重新登录被 1113 拒**（契约要求），而撤销用的是申请时那条 token
- 真发一条对话后断言 `estimatedCost > 0`、`totalTokens > 0`（否则「返回 200」验的是空数据）
- FREE 档建第二个 Agent 断言 **1201**——把 `agent_limit=1` 这条产品约束钉住
- 注销执行后断言五张表行数归零 + 两张事实表已脱敏 + `async_job` 收敛为 `SUCCEEDED` 且 `tenant_id` 非空

### 5o.5 决策

**D-126**（注销复用 `JobType.DELETION` 按 `scopeType` 分派，`JobType` 已用满 10 值）/ **D-127**（`COOLING` ↔ `PENDING`/`SCHEDULED` 在出口折叠）/ **D-128**（脱敏要开 append_only 开关且必须重写 `idempotency_key`）/ **D-129**（`subject_hash` 盐无默认值，缺配置写 `null` 不写裸哈希）/ **D-130**（`GET /plans` 进白名单）/ **D-131**（未接支付时返 1706 + 失败审计，不伪造成功）/ **D-132**（失败留痕必须 `REQUIRES_NEW`）/ **D-133**（冷静期保留发起会话 + `refresh` 放行 `PENDING_DELETION`）/ **D-134**（`JobQueue` 需显式 `tenantId`）/ **D-135**（视图迁到 billing + `estimatedCost` 现算）。

### 5o.6 本批的四个隐性缺陷（都是「第一轮全绿、第二轮才炸」型）

1. **失败审计被自身事务回滚**——`@Transactional` 里写 `RESULT_FAILURE` 再 `throw`，审计跟着回滚，「意向已记录」是谎（D-132）。
2. **注销后无法撤销**——吊销全部会话 + `login` 1113 = 冷静期变成倒计时（D-133）。
3. **定时任务线程没有租户上下文**——`async_job.tenant_id` 落 NULL，注销任务被标成「平台内部任务」（D-134）。
4. **脱敏撞唯一索引**——第二个账号永远注销不完（D-128）。

**共性**：四者都只在「真实执行第二次」时暴露，静态检查与单次冒烟全都看不到。

---

## 五之十六、阶段 6 完成明细（第 9 批：后台接口 + RBAC 到按钮级）

> 前 8 批所有端点只有一个鉴权维度——「你是不是这个租户的用户」。从这一批开始出现第二个维度——「你这个管理员有没有这个权限码」。第二个维度一旦写错，症状是**静默的**：写宽了是「任何管理员能改任何东西」，写窄了是「运营点不动按钮」，两种都不抛异常、不进日志、冒烟也未必覆盖。

### 5p.1 端点清单（51 个新增，后台累计 54）

| 组 | 端点 | 说明 |
| --- | --- | --- |
| 认证 3 | `POST /admin/auth/login`、`POST /admin/auth/refresh`、`POST /admin/auth/logout` | 登录/刷新 `auth=NONE`（进 `PUBLIC_PATHS` 白名单） |
| 自身 2 | `GET /admin/me`、`PUT /admin/me/password` | `/me` 返回 21 个权限码供前端 `v-permission` |
| 管理员 3 | `GET/POST /admin/admins`、`PATCH /admin/admins/{id}` | 改自己 2006；`reason` ≥5 字符（2012） |
| RBAC 目录 2 | `GET /admin/roles`、`GET /admin/permissions` | 按 code 字典序 |
| 用户 8 | 列表/详情/状态变更/设备列表/解绑设备/额度/额度调整/用量 | 状态变更与调额度必须带 `Idempotency-Key` |
| 额度 5 | 账户、流水、规则读、规则写、异常 | 规则 15 条（11 billing + 4 credit） |
| 用量 1 | `GET /admin/model-usage` | `groupBy` ∈ {`TOTAL`(缺省)/`DAY`/`MODEL`/`USER`} |
| 套餐 3 | `GET/POST /admin/subscription-plans`、`PATCH /admin/subscription-plans/{id}` | `status=DISABLED` 落库为 `ARCHIVED` |
| 订阅 2 | `GET /admin/subscriptions`、`GET /admin/subscriptions/expiring` | — |
| 模型 8 | 供应商 3、模型 4、失败记录 1 | 供应商 `ACTIVE↔ENABLED`；连通性测试 1611 |
| 系统 7 | 仪表盘 2、配置 3、安全策略 2 | 配置 `is_secret` 掩成 `***`；`editable=false` 报 2008 |
| 任务 3 | `GET /admin/jobs`、`GET /admin/jobs/{id}`、`POST /admin/jobs/{id}/retry` | 详情只给 `payloadKeys`（键名，不含值）；重试默认重置 attempts |
| 审计 2 | `GET /admin/audit-logs`、`GET /admin/audit-logs/{id}` | 详情 `detail` 走白名单裁剪 |
| 注销 2 | `GET /admin/deletion-requests`、`POST /admin/deletion-requests/{id}/execute` | `confirmSubjectHash` 不符 2006，成功 202 |

第 7 批的 3 个（`GET /admin/knowledge/jobs`、`GET /admin/knowledge/storage`、`GET /admin/cleanup-tasks`）本批补上 `@RequirePermission(CONTENT_READ)`，**R-SEC-11 闭环**。

### 5p.2 规模

| 指标 | 本批前 | 本批后 | 增量 |
| --- | --- | --- | --- |
| main 文件数 | 373 | **452** | +79 |
| main 行数 | 40578 | **55016** | +14438 |
| test 文件数 | 22 | **24** | +2 |
| test 行数 | 4177 | **4678** | +501 |
| 单测用例 | 254 | **278** | +24 |
| 迁移 | 12 | **13**（V13，108 行） | +1 |
| jar 字节 | 95107926 | **95424036** | +316110 |

新增 Java **81 个 / 13316 行**：`diewei-admin` 18（累计 20 个 Controller）、`application/admin` 27（8 子域）、`diewei-domain` 32（RBAC 四表 + `SystemConfig`/`SystemConfigHistory`/`BillingRule` + 6 个聚合行模型与专用 Mapper）、`diewei-security` 2（`PermissionAspect`/`AdminPermissionCache`）、test 2。改 22 文件 `+1651/-17`。

### 5p.3 验证

| 项 | 结果 |
| --- | --- |
| `database/scripts/smoke_admin.sh`（936 行 / 30 节） | **`PASS=305 FAIL=0`** `SMOKE_ADMIN_PASSED` |
| 单测 | **278 全绿**（+`AdminRulesTest` 21 + `PermissionCodeTest` 3） |
| `bash database/scripts/gate_stage6_batch9.sh`（九组） | **`ALL_GATES_PASSED`** |
| 既有十一套冒烟回归 | **804 条全 0 失败**（auth 48 / agent 118 / model 57 / chat 77 / byok 48 / memory 107 / worker 32 / quota 22 / knowledge 86 / media 91 / billing 118） |
| 端到端断言总数 | **1109**（804 回归 + 305 本批） |
| 契约生成器 `--check`×3 | 157 接口 / 112 错误码 / 219 schema 全一致 |
| SQL 静态扫描（门禁第 4 组，本批新增） | `SQL_XML_PROBLEMS=0`、`PASS 检查 67 个文件` |

**冒烟里值得记住的几条断言**：

- 第 25 节用 AUDITOR（12 个 `*:read` 码）调写接口，断言一律 **2002** 且留下 `action=ADMIN_PERMISSION_DENIED` 的审计行——只验「返回非 200」等于没验。
- 第 26 节重放 refresh token 断言 **1107**（不是 1106，伪造才是 1106）。
- 第 12 节断言缺省 `groupBy` 返回 **1 行 `key=ALL`**，且 `estimatedCost` 真算出来（非 0 空壳）。
- 第 18 节仪表盘断言「不是全 0」——真数据与空壳在 JSON 上长得一样。
- 第 30 节清理必须**先删 `user_session` 再删 `app_user`**，否则外键挡住。

### 5p.4 决策

**D-136**（`PermissionAspect` 必须放 `diewei-security`：`@Aspect` 能编译，但模块无 aop 就永不执行且不报错）/ **D-137**（管理员会话共表靠 `audience` 隔离；refresh 取 `min(配置, 8h)`）/ **D-138**（超管由 `AdminBootstrapRunner` 按环境变量创建，绝不写进迁移）/ **D-139**（TOTP 只建 schema 不假装校验，启用后一律明确失败）/ **D-140**（五处枚举错位集中到映射类，入参严格、出口允许不对称）/ **D-141**（审计明细白名单 + 值截断，不用黑名单）/ **D-142**（`groupBy` 缺省返回一行总计 `key=ALL`，无数据给空页而非全 0 行）/ **D-143**（「立即执行注销」二次确认复用 2006，不新增错误码）/ **D-144**（两个 SQL 静态扫描进第 4 组门禁）。

### 5p.5 本批六个缺陷（全部「第一轮看不出、真跑才炸」）

1. **启动期致命**：`COUNT(*) FILTER (WHERE u.status <> 'SUCCESS')` 的裸 `<>` 是 XML 非法序列 → `SAXParseException`。**编译过、`mvn test` 全绿、`mvn package` 成功**——Mapper 在单测里根本不被解析（D-144）。
2. **运行期致命**：`inputPricePer1k` 被 MyBatis-Plus 推成 `input_price_per1k`（驼峰转下划线只在大写字母前插），库是 `input_price_per_1k` → 后台建模型第一次走 insert 就炸。此前**只读不写**（读走显式 SQL 别名），错映射潜伏四个批次。**「读路径正确」不代表实体映射正确**。
3. **25P02**：`@Transactional` 里 catch `DuplicateKeyException` 后还去查库（`actorName`），PG 事务已中止 → 本该 409 的请求变 500。同类 7 处。
4. **文本块丢空格**：`"SELECT """ + COLUMNS` 拼出 `SELECTid, ...`，`GET /admin/jobs` 必 500。**第 7 批引入、本批才发现**——那批冒烟只断言「用户 token 被拒（!=200）」，500 也满足。
5. **审计白名单过窄**：第一版 45 个键，真实写点远超 → 库里 `detail` 非空而接口裁成 null，前端显示「无附加信息」。这是**反向说谎**，比泄漏更难发现。
6. **`smoke_admin.sh` 自身结构性缺陷**：四个断言辅助函数从 **stdin** 读 JSON，而调用点没喂管道 → `JSONDecodeError` 被 `2>/dev/null` 吞掉返回空串 → **14 条断言恒失败**。另有 `b()` 对 list 打印 Python repr（单引号）致 `grep '"postgres"'` 匹配不到；**JSON body 单引号包着致 `$STAMP` 不展开**，写库与核对用了两个不同字符串。四轮收敛 `261/37 → 260/38 → 293/10 → 305/0`——**修好测量工具之后数字会先变难看，这是正常的**。

### 5p.6 五类假断言（教训，非代码缺陷）

| 形态 | 为什么永远为真 |
| --- | --- |
| 断言「不等于成功」 | 500 也满足 |
| 断言「非空」 | 函数坏了返回空 → 恒假（反向陷阱） |
| 断言「包含子串」 | `b()` 打印 Python repr 用单引号，`grep '"x"'` 匹配不到 |
| 断言「空列表」 | 「库里确实没有」与「查询写错了」不可区分 |
| 断言「幂等跳过」 | 本轮没写历史，读到的是上一轮的值 |

纪律：**每条断言都要能说出「什么情况下它会失败」**。说不出来的断言，等于没写。

详见 `docs/05-engineering/STAGE6_BATCH9_ACCEPTANCE_REPORT.md`。

---

## 五之十七、B1b 额度并发四路扩面压测 + D-145 修复（2026-12-08，第 9 批后补，非新增批次）

**背景**：`docs/TODO.md` B1b 欠账——R-ARC-04 第 8 批只压了「同步路径 × 12 并发」，SSE 异步路径与第 9 批新增的 `POST /admin/users/{id}/quota/adjust` 写入路径从未被并发压过；两条写入路径走同一行 `quota_account`。用户要求先补这条再做第 11 批。

**做了什么**
- 新建 `database/scripts/stress_quota_multipath.sh`：四路并发同时打同一行额度——同步消息 ×16 + SSE 流式 ×16（`stream=true` 拿票据后 `curl -sN` 真消费）+ 管理员正调 +1000×10 / 负调 -500×6（`/admin/users/{id}/quota/adjust`，`Idempotency-Key` 带代号）。核对：`available = total - used - reserved` 恒等、`reserved` 归零、正调增量之和 = `total_granted` 净增、落库调整条数 = 响应成功条数、无重复幂等键、`model_usage` 无负 token、并发后账户健康。
- **发现并修复一个真实额度泄漏（D-145）**：`send(stream=true)` 在发票据时就已 `reserve` 预扣并落 PENDING 消息，`open()` 又 `claimActive` 占标记；`StreamController.stream()` 随后 `acquireSlot()`，第 4 条起因 `MAX_CONCURRENT_PER_USER=3` 抛 `1310`，原 catch 只写错误、**不退预扣也不还标记** → 每条被拒 SSE 泄漏 2048 token `reserved`。实测 16 条 SSE 13 条被拒、`reserved` 卡 `26624=13×2048`（修复前 `R_ARC_04_B1B_FAILED`）。
  - `ChatStreamService` 新增 `abortClaimed(tenantId,userId,messageId)`：标消息 FAILED + `releaseReservation` + `releaseSlot`。`StreamController` 把 `open()` 与 `acquireSlot()` 拆两段 try——`open()` 失败仍交 `StaleTurnReaper`（票据可能未消费、消息可重放），**`acquireSlot()` 失败立刻 `abortClaimed`**。理由：1310 是可预知自拒，没有理由占着额度等 5~15 分钟回收。
- **结果**：`PASS=23 FAIL=0 R_ARC_04_B1B_PASSED`（修复后 `reserved=0`，不变式恒等）。

**回归**：`smoke_chat` 77/77、`smoke_quota` 22/22（复跑）、`smoke_memory` 107/107，均 0 失败。改动仅碰 1310 拒绝路径，不碰单流成功路径。

**附带事实（非缺陷）**：①管理员写接口 16 并发里 13 条被 `1005` 限流（保护行为，压测按「允许 1105/1005」判定）；②`smoke_quota.sh` 第 2 节 SSE-cancel-SETTLE 有上游时序竞态偶发（首跑 2 FAIL、复跑 22/22），与本改动无关。

**新增决策**：D-145。**改文件**：`ChatStreamService.java`（+`abortClaimed`）、`StreamController.java`（拆 try + abortClaimed）、新增 `stress_quota_multipath.sh`。

---

## 五之十八、阶段 6 完成明细（第 11 批：App 补页面 会话／记忆／知识库）

**背景**：第 11 批＝App 端补页面（会话/记忆/知识库）。勘察发现三个页签在阶段 5～6 早期已有较完整实现，本批补的是原型里缺的功能点：会话图片发送（P-34）、记忆分类筛选（P-41）/详情页（P-43）、知识库文件上传（P-62）/文档详情（P-63）/检索 UI。**第 10 批（后台前端 39 页）由另一会话负责，不在本批范围。**

**做了什么（`diewei-app/`）**
- **会话 P-34 图片发送**：`chat_controller.dart` 的 `send(text)` 增 `{List<int> mediaAssetIds = const []}` 形参并透传 `conversations.send(..., mediaAssetIds:)`（空判改为「文本与图片都空才拒绝」）；`chat_tab.dart` composer 加图片按钮 → `FilePicker.pickFiles(type: image, allowMultiple, withData)`（单条 ≤9 张）→ 逐张 `media.uploadImage`（sha256→presign→PUT→complete）→ 缩略图条预览/上传中转圈/失败标红重试/可删；`message_bubble.dart` 按 `message.parts` 里 `isImage` 且有 `mediaUrl` 的分段渲染 `Image.network`（纯图无文字只显图）。
- **记忆 P-41/P-43**：新建 `features/memory/memory_detail_page.dart`（P-43 详情：正文/置信度/来源人话/层级/版本/强化次数/时间，锁定+删除，编辑走 P-44）；`memory_tab.dart` 的「全部」页签加**类型筛选栏**（`_TypeChip`，多类型才出现、带计数），tile 点击从「打开编辑器」改为「打开详情页」。
- **知识库 P-62/P-63**：新建 `features/knowledge/upload_sheet.dart`（P-62：`FilePicker` 多选、格式/大小前置校验 50MB、逐条进度 5 阶段、失败单条重试）、`document_detail_page.dart`（P-63：元信息/解析状态/错误原因/切片数 5s 轮询、片段预览走检索接口过滤本文档）、`search_sheet.dart`（检索 UI，1509 单独解释）；`knowledge_tab.dart` 的 SpaceDetailPage AppBar 加上传/检索/刷新、空态加上传入口、`_DocumentTile` 可点进详情。
- **新增基础设施**：`domain/models/media.dart`（MediaAsset/MediaPresign）、`data/repositories/media_repository.dart`（presign/complete/upload/uploadImage/get/delete）、`core/util/file_utils.dart`（sha256Hex/mimeFromFileName）、`ApiClient.putBytes`（预签名直传，去 Authorization、返回 ETag、CORS/超时/网络错误归类）；`app_state.dart` 加 `media` 仓库；`pubspec.yaml` 加 `crypto`/`file_picker`。

**验证**
- `flutter analyze`：**No issues found**（0 error / 0 info）。
- `flutter test`：**5 passed / 1 skipped**（skip 是 live_chat_test，需真后端；新增 `test/memory_detail_test.dart` 3 条渲染测试——正文/置信度/来源、敏感不露正文、已锁定状态）。
- `flutter build web --release`：**EXIT=0，✓ Built build/web**。
- **真后端端到端验证**（`curl` 打 8080 + MinIO 9000）：
  - 媒体：`POST /media/presign`（type=IMAGE/mime/size）→ 响应 `{assetId, uploadUrl, method:"PUT", headers:{Content-Type}}` → `PUT` 字节到 MinIO（无鉴权）HTTP 200 → `POST /media/{id}/complete {size,sha256}` → `status:"READY"`、`GET /media/{id}` 同形。**字段与 App 的 `MediaPresign`/`MediaAsset` 完全对齐**。
  - 知识：`POST /knowledge/spaces` → `POST /knowledge/documents/presign {spaceId,fileName,size,mime,sha256}` → `PUT` → `POST .../complete {etag,sha256}` → `status:"PARSING"`、`GET /knowledge/documents/{id}` 同形。**字段与 `KnowledgeSpace`/`PresignTicket`/`KnowledgeDocument` 对齐**。
  - **MinIO CORS**：`OPTIONS` 预检对 `Origin: http://localhost:8081` 返回 `Allow-Methods: PUT`、`Allow-Headers: content-type`、`Allow-Origin` 回显 → Web 端可直传。**唯一注意**：响应未 `Expose-Headers: ETag`，浏览器读不到 ETag → complete 传空 etag；实测后端接受空 etag（照样 PARSING），故不影响。

**未做/边界**：①记忆 P-44 仍复用 `showMemoryEditor` bottom sheet（未拆独立整页），P-41 未做「按状态/时间筛选、多选删除」（现只有类型筛选）；②知识片段预览依赖检索，本环境无向量模型（R-EXT-09）只能显示 1509 解释、无法列出真实切片；③图片发送在 Flutter Web 端无法用 CDP 驱动文件选择框自动测（同 D-123），只能靠 curl 验链路 + 人工点选。

**改文件**：App 新增 8 文件（media 模型/仓库、file_utils、3 个知识页、memory_detail_page、memory_detail_test）+ 改 8 文件（chat_controller/chat_tab/message_bubble/memory_tab/knowledge_tab/app_state/api_client/pubspec）。**无后端改动、无迁移。** 决策：D-146。

---

## 五之十九、阶段 6 收尾补丁（B1b 并发扩面 + R-OPS-02 真实 SMTP + R-EXT-09 向量化诚实化，2026-12-08）

**背景**：用户（m23542）要求「先把这三件处理掉 再开始做第10批 第11批我让另一个会话做」。三件＝B1b 额度并发扩面（R-ARC-04 残留）/ R-OPS-02 后台邮件开通闭环 / R-EXT-09 无 embedding 上游的诚实行为。完整报告见 `docs/05-engineering/STAGE6_HOTFIX_R_OPS_02_R_EXT_09_REPORT.md`。

**① B1b 并发扩面（D-145，已提交 `52df46f`/`259a1a4`）**
- `database/scripts/stress_quota_multipath.sh`：同步扣费 + SSE 异步 + 32 并发 + `POST /admin/users/{id}/quota/adjust` 管理员调额度，同时打同一 `quota_account` 行 → `PASS=23 FAIL=0`。
- 发现并修 D-145：SSE 并发上限（1310）被拒时预扣/占用标记未即时归还 → 改为「被拒即归还」。不变式 `available=total-used-reserved` 恒等。

**② R-OPS-02 后台邮件开通闭环（D-148~D-150）**
- 真实 SMTP：直接引 `org.eclipse.angus:jakarta.mail:2.0.3` + `jakarta.mail-api:2.1.3`（BOM 管理，**无 3.3.x starter-mail、无外网**），新增 `SmtpMailProperties`/`SmtpMailSenderConfig`；`LoggingMailSenderConfig` 改 `@ConditionalOnProperty` 与之**属性互斥**（`@ConditionalOnMissingBean` 顺序不定会导致双 bean 起不来，实测踩到）。
- 不再产生「死账号」：`create()` 在邮件不可投递且 `sendInvite=true` 时抛 **2014（HTTP 503）** 且不落库。
- 不依赖邮件的兜底：新增 `POST /api/v1/admin/admins/{id}/reset-password`（`admin:write`）→ 响应返回一次性明文口令、吊销该管理员全部会话、解锁（清 `failed_login_count`/`locked_until`）、写审计；邮件可投递时再发一封。
- 契约加 2014 + reset-password 端点并重生成（158 接口 / 221 schema / 113 码）；`application.yml`+`docker/.env.example` 加 `diewei.mail.*`（默认关闭）。
- 验证：`database/scripts/gate_r_ops_02.sh`（自带 `smtp_sink.py`）真起 sink 端到端 → `PASS=22 FAIL=0`：邀请邮件里的口令**真能登录**、重置后**旧口令失效/新口令可登录**、`mail_send_log` 两条 SMTP/SENT。

**③ R-EXT-09 向量化诚实化（D-151）**
- `AdminModelService.test(...)` 对 `EMBEDDING` 模型走 `testEmbedding(...)`（`modelGateway.embed`），不再拿对话请求测 embedding（旧实现必然误报）；`smoke_admin.sh` 新增 embed 分支断言。
- 不改全局健康检查、不改「无向量直接 1509」（D-100 产品决策）。
- **登记待用户定夺**（未擅自改边界）：`model_definition` id=5 标 ENABLED 而上游 404（假可用）；`ERROR_PREFIX_INDEX` 全仓零写入点（向量化失败永远显示 `PARSE_FAILED`）；`1509` 文案「稍后重试」在上游不存在时误导。策略（降级纯关键词 vs 硬失败 vs 保持）待拍板。

**门禁**：`gate_stage6_batch9.sh` 由 9 组扩到 **10 组**（新增第 10 组 R-OPS-02），`ALL_GATES_PASSED`；`smoke_admin.sh` **319/0**（第 9 批 305 + 14）；十一套回归零 FAIL；单测全绿；jar 约 96.4 MB。

**改文件（非 App）**：17 个 tracked 文件 `+375/−37`（含 `AdminAccountService` +105、`AdminModelService` +58、`AppUserMapper` +24、`AdminController` +18、`pom.xml` +21、`application.yml` +15、`LoggingMailSenderConfig`、`ErrorCode`/`RateLimitPolicies` 生成物、`docker/.env.example`、`tools/api/*` 3 个、`docs/04-api/*` 4 个、`smoke_admin.sh` +49、`gate_stage6_batch9.sh`）；新增 `SmtpMailProperties`(43)/`SmtpMailSenderConfig`(133)/`SmtpMailPropertiesTest`(55)/`smtp_sink.py`(118)/`gate_r_ops_02.sh`(236)。**无迁移改动**（`ck_mail_type` 复用 `RESET_PASSWORD`，`AppUserMapper` 只加方法）。

## 五之二十、阶段 6 第 12 批：App 剩余页面（用量/额度流水/订阅/设备/注销/模型目录，2026-12-08）

**背景**：用户（m08075）「那继续完成app页面」。第 11 批把会话/记忆/知识库补到可用后，「我的」页签仍留着一批写着「接口未实现（第8批）」的禁用占位——但对应端点第 8 批其实已实现（`GET /usage/summary`、`/usage/by-model`、`/quota/transactions`、`/plans`、`/subscription`、`/devices`、`/account/deletion-request`、`/models`）。本批把这些占位全部换成接真后端的页面，不改后端/契约。

**新增页面（6 个）**
- `diewei-app/lib/features/usage/usage_center_page.dart`（P-80）：近 7/30/90 天切换 + 总览（请求数 / 输入 / 输出 / total tokens / 预估费用 / 失败数）+ 按模型列表。
- `diewei-app/lib/features/usage/quota_transactions_page.dart`（P-81）：全部 / Token / 存储筛选 + 游标「加载更多」+ 逐条流水。
- `diewei-app/lib/features/usage/subscription_page.dart`（P-82）：当前订阅卡 + 套餐卡 + 切换确认；未接支付时 `POST /subscription/change` 返回 **1706** 弹「在线支付尚未开放」，**不伪造成功**；可取消自动续费。
- `diewei-app/lib/features/account/devices_page.dart`（P-96）：设备列表 + 下线二次确认。
- `diewei-app/lib/features/account/deletion_page.dart`（P-98）：未申请＝密码 + 原因 + 强警告表单；已申请＝状态卡 + 冷静期内撤销。
- `diewei-app/lib/features/account/models_page.dart`（P-70）：按 modelType 分组 + 能力 chips + 上下文/价格 + 凭据模式（平台托管 / 需自带 Key）。

**改动**
- 新增 `diewei-app/lib/domain/models/billing.dart`：`UsageSummary` / `UsageByModel(List)` / `QuotaTransaction(Page)` / `Plan(List)` / `Device` / `AccountDeletion`（`fromJson` 缺字段一律给零值，不抛异常）。
- `diewei-app/lib/data/repositories/me_repository.dart`：新增 11 方法（usageSummary / usageByModel / quotaTransactions / plans / subscription / changeSubscription[带 `Idempotency-Key`] / cancelSubscription / devices / unbindDevice / deletionStatus / requestDeletion / cancelDeletion）。
- `diewei-app/lib/features/account/account_tab.dart`：新增 `_ManageCard`（用量明细 / 额度流水 / 订阅与套餐 / 模型目录 导航）；删除过期的 `_DisabledLine`（额度流水、订阅）；「登录设备」→DevicesPage、「注销账号」→DeletionPage、「导出我的数据」保留禁用并改文案「导出任务尚未开放」。

**验证**：`flutter analyze lib test` → **No issues found**；`flutter test` → **12 passed / 1 skipped**（新增 `diewei-app/test/billing_pages_test.dart` 7 条：6 页渲染 + 空态/错态，全部走受控 `MockClient` 桩、断言真实 UI 文本）；`flutter build web --release` → EXIT=0。

**明确不做（诚实登记）**：P-97「导出我的数据」后端 `EXPORT` 任务仍无 handler（第 8 批遗留 B2），保持禁用文案；订阅付费开通受支付通道未接（1706）限制；模型切换不在本页（在 Agent 用途级设置里）。

**决策 D-152**：本批为纯前端接线批，不新增/不改后端端点与契约；占位文案「接口未实现（第8批）」属陈旧信息，随本批一并清除。

---

## 五之二十一、阶段 6 导出补批：账号数据导出（EXPORT handler + 导出端点 + App 导出页，2026-12-08）

**背景**：第 8 批至第 12 批一直遗留 `JobType.EXPORT`「只有枚举没有 handler」，App P-97「导出我的数据」因此只能保持禁用（B2 / D-152 诚实边界）。本批补齐后端异步导出链路与 App 导出页，删掉最后一条「接口未实现」类占位。

**后端（新增 6 文件 + 改 2 文件 + 契约重生成）**
- 新建 `diewei-server/diewei-domain/.../export/mapper/DataExportMapper.java`：独立 `@Mapper`，8 个 `@Select` 查询返回 `List<Map<String,Object>>`，全部按 `tenant_id` + 用户归属过滤并带 LIMIT 上限——profile(app_user，**不含 password_hash / totp_secret**)、settings、agents、memories(join agent)、conversations、messages(join conversation)、knowledgeDocuments(join space+agent)、mediaAssets。
- 新建 `diewei-application/.../billing/ExportRequestView.java`：record(requestId,status,requestedAt,expiresAt,sizeBytes,downloadUrl)。
- 新建 `diewei-application/.../billing/DataExportService.java`：`generate(tenantId,userId,jobId)` 组装 8 段 + schema(`diewei-export-v1`)/generatedAt/tenantId/userId → Jackson 序列化 → `StorageGateway.putObject("{tenantId}/exports/{userId}/{jobId}-{ms}.json")` → 返回结果 JSON。
- 新建 `diewei-application/.../billing/AccountExportService.java`：`begin`（去重键 `export:{userId}:{ms}` 唯一，避免 `ux_async_job_dedup` 把历史 SUCCEEDED 也当占用导致二次导出永远入不了队——D-109 同类坑）/ `status`（`AsyncJobMapper.findLatestExport`）/ `toView`（result 解析 objectKey/size/expiresAt，>过期→EXPIRED，否则 READY + `presignGet` 10min 下载链接）/ `mapStatus`。
- 新建 `diewei-worker/.../job/handler/ExportJobHandler.java`：`jobType()=EXPORT`，`handle` 取 jobId→载荷 tenantId/userId→`DataExportService.generate`→`markSucceeded(jobId,result)`。
- 新建 `diewei-api/.../billing/AccountExportController.java`：`POST /api/v1/account/export-request`→**202** ApiResponse.ok(view)；`GET /api/v1/account/export-request`→ApiResponse.ok(status)。
- 改 `AsyncJobMapper.java`：新增 `findLatestExport(tenantId,userId)`（`payload->>'userId'` 匹配、按 id 倒序取 1）。
- 契约：`tools/api/api_schemas.py` 加 `ExportRequestView`；`tools/api/api_endpoints.py` cat 30 加 `POST/GET /account/export-request`（USER，202/200，幂等键语义）→ 重跑生成器得 **160 接口 / 112 错误码 / 222 schema** 一致，`RateLimitPoliciesTest` 160 通过。

**App（新增 1 页 + 改 2 文件 + 测试）**
- 新建 `diewei-app/lib/features/account/export_page.dart`（P-97）：说明卡（含什么/不含什么/产物保留 7 天/下载链接 10 分钟）+ 未发起空态 + 状态卡（PROCESSING 3s 轮询进度 / READY 下载链接可复制 / EXPIRED / FAILED / 重新导出）。
- `billing.dart` 加 `ExportRequest`；`me_repository.dart` 加 `exportStatus()`/`requestExport()`；`account_tab.dart` 把「导出我的数据」由禁用改为 → ExportPage。
- `test/billing_pages_test.dart` 加 3 条（空态 / READY / PROCESSING），共 **10 passed**。

**验证**：`mvn -q -DskipTests package` 成功（jar 96435269 字节）；`mvn -q test` 无 Failures（RateLimitPoliciesTest 158→160）；`database/scripts/smoke_export.sh` **PASS=29 FAIL=0**（202→SUCCEEDED→下载校验 8 段/不含敏感字段/越界拒绝/幂等新 requestId）；`flutter analyze lib test` 0 issue；`flutter test test/billing_pages_test.dart` 10 passed；`flutter build web --release` EXIT=0。

**诚实边界**：导出为异步快照，期间新增数据不含；媒体只导出清单与元信息（不含二进制本体，避免对象存储大包）；无支付/无 embedding 的限制不影响导出。

**决策 D-153**：导出复用 `JobType.EXPORT` + `async_job.result` 存产物元信息，不新增迁移；下载走对象存储 `presignGet` 短时链接；导出不含密码哈希/TOTP 密钥等凭据字段。

---

## 五之二十二、阶段 6 第 10 批：后台 Web 前端 39 页（2026-12-08）

**背景**：用户（m24471）「开始」。第 9 批把后端 54 个 `/api/v1/admin/**` 端点做完，`diewei-admin-web/` 仍只有 8 页。本批把后台前端补齐到 `ADMIN_PAGE_LIST` 的 39 页，全部接真后端（`/api/v1`，`@RequirePermission` 对应权限码），不做空壳假页。

**规模（`git diff --stat -- diewei-admin-web/src`）**：**38 files changed，+4976 / −53** = 26 个新视图 + 8 个新 api 模块 + `utils/format.ts` + 3 个改造（`api/types.ts`、`layouts/AdminLayout.vue`、`router/index.ts`）。**`pnpm build`（`vue-tsc --noEmit && vite build`）通过，0 TS 错误**（Vue 3.5 + TS 5.7 strict + Vite 6 + Element Plus 2.9）。

**api 层（8 个新模块）**：`quota.ts` / `subscriptions.ts` / `models.ts` / `system.ts` / `jobs.ts` / `audit.ts` / `deletion.ts` / `rbac.ts`；`api/types.ts` 增 `ADMIN_ONBOARDING_UNAVAILABLE:'2014'`；`utils/format.ts` 提供 `formatDateTime/formatDate/formatBytes/formatNumber/formatRate`（null 安全）。列表端点统一用 `OffsetPage<T>`（后端 OFFSET 分页）。

**路由与布局**：`router/index.ts` 全量重写为 38 条路由，`meta.group` 分组（概览/用户/模型/额度/订阅/内容/任务/系统/权限/审计/我的）+ `meta.permission` 声明式守卫 + `beforeEach`（`auth.restore()` → perm 不满足跳 `forbidden` 带 query.path+permission）+ `afterEach` 标题；详情页 `hidden`（user-detail / model-detail / model-test / job-detail / audit-detail）。`AdminLayout.vue` 菜单从路由表推导（`meta.title`+`meta.group`+`meta.permission`，`el-menu-item-group` 分组），`DETAIL_PARENT` 让详情页高亮父项，无权限菜单项不显示。

**26 个新视图（每个含 6 态：加载/空/错误/无权限/无网络/正常 + 分页 + 写操作二次确认必填 reason + 脱敏）**：
- 用户/注销：`deletion/DeletionRequestListView.vue`（仅 `isSuperAdmin` 显示执行，两次 prompt：confirmSubjectHash + reason≥5，仅 COOLING/FAILED 可执行）
- 模型 6：`ProvidersView`（新建/编辑 + 启停二次确认，**无密钥输入**）、`ModelsView`、`ModelDetailView`（**契约无 `GET /admin/models/{id}`** → 取 list 后按 id 定位）、`ModelTestView`（prompt+credentialMode，展示 ok/httpStatus/latencyMs/replyPreview/normalizedError/rawError；embedding 返回「embedding ok：vectors=N dim=D」属 D-151 正常）、`ModelFailuresView`、`ModelUsageView`（groupBy=DAY|MODEL|USER）
- 额度 4：`QuotaAccountsView`、`QuotaTransactionsView`（正绿负红）、`QuotaRulesView`（按 code 批量 upsert + 整批 reason）、`QuotaAnomaliesView`
- 订阅 3：`SubscriptionPlansView`（**`PlanDto` 契约无 id** → 编辑前若行无 id 则 prompt 手填套餐 ID，见缺口 C-2）、`SubscriptionsView`、`ExpiringSubscriptionsView`
- 内容 3：`ContentDocumentsView`（`listKnowledgeJobs`，**无文件名/正文**）、`ContentStorageView`、`CleanupTasksView`
- 任务 2：`JobListView`（FAILED/DEAD 行重试，`auth.has('job:write')`+reason）、`JobDetailView`（payloadKeys 只给键名 + executions 只给 stackDigest + 重试）
- 系统 3：`SystemConfigView`（isSecret 显示 ••••、仅 editable 可改、批量保存 reason）、`ConfigHistoryView`、`SecurityPolicyView`（整体保存 reason + IP 白名单 allow-create 多选）
- 权限 2：`AdminAccountsView`（新建 sendInvite 开关 + 未配 SMTP 时提示 2014 兜底 + 编辑/改角色/**重置口令 → 一次性口令 dialog「关闭后无法再次查看」**）、`RolesView`（只读角色 + 权限码目录）
- 审计 2：`AuditLogListView`、`AuditLogDetailView`（detail JSON 原样展示）

**明确不做（诚实登记，3 页）**：A-30/A-31（Agent 管理，后端无 `/admin/agents`）、A-62（续费/退款记录，无端点）——按 AGENTS §5.1 不用空占位页冒充。

**契约缺口（C-1~C-3 已补 / C-4 待定夺）**：① **C-1/C-2 已补（D-157）**——新增后台专用 `AdminQuotaAccountDto`（含 `accountId`/`userId`）与 `AdminPlanDto`（含 `id`/`status`/`sortOrder`），前端额度列表显示归属用户、套餐编辑直接用 `plan.id`；② **C-3 已补（D-158）**——新增 `GET /api/v1/admin/models/{id}`，详情页改用 `getModel(id)`；③ **C-4 未做**——A-30/A-31/A-62 无端点（属新增业务边界，待用户定夺）。契约生成器：`gen_openapi.py` **161 接口 / 225 schema**、`gen_rate_policies.py` 19 策略（路由 160→161）。

**验证**：`pnpm build` 成功、`grep -ic error` = 0；26 个视图 chunk 全部产出；`diewei-admin-web/dist` 构建成功（element-plus 948KB / index 81.7KB）。

**决策 D-154（本批 3 条）**：见 `docs/DECISION_LOG.md` D-154/D-155/D-156。

---

## 五之二十三、阶段 8 部署上线 + 备份恢复演练（2026-12-08）

**结论**：生产编排落地并实测跑通；备份恢复演练通过。阶段 8 出口条件「生产构建 + 备份恢复演练」已具备证据（结论与诚实限制）。

- **生产编排** `docker/docker-compose.prod.yml`：postgres/redis/minio/api/worker/nginx 六服务；**仅 nginx 发布宿主端口**（`PROD_HTTP_PORT`/`PROD_HTTPS_PORT`），其余仅内部网络；每服务 `mem_limit` + `json-file` 日志轮转 + `restart: always`；worker `DIEWEI_FLYWAY_ENABLED=false`。env 模板 `docker/.env.prod.example`（全 `CHANGE_ME`）。反向代理 `docker/nginx/conf.d/diewei.conf`（80→443 + TLS + HSTS + SSE 关缓冲 + `/api/v1/` 反代 api:8080 + `/admin` `/app` 静态）。
- **生产构建**：`docker compose -f docker-compose.prod.yml build api` 成功（api/worker 共用同一 fat-jar 镜像 `diewei-server:latest`，迁移由 `diewei-boot` 构建期 maven-resources-plugin 拷入 `db/migration`）；App Web `flutter build web --release` ✓ Built（wasm 弃用警告非错），产物放入 `docker/www/app` 经 nginx 200（`/app/` 200 + `main.dart.js` 200 + title `diewei_app`）；admin-web `dist` 放入 `docker/www/admin` 200。
- **起栈验证**：六容器全部 healthy；`api /actuator/health UP`；Flyway 首次启动应用 **13 条迁移到生产库**（`now at version v13`，127 张 public 表）；`verify_prod.sh` 经 nginx 真实往返 **PASS=14 FAIL=0 · `PROD_STACK_VERIFIED`**（注册→登录→`GET /me` 邮箱一致 + 静态 200 + `http:8088` 301 跳转）。
- **备份恢复演练** `database/scripts/backup_restore_drill.sh`：**PASS=18 FAIL=0 · `BACKUP_RESTORE_DRILL_PASSED`**。`pg_dump -Fc` 全库 1,129,142 bytes；临时库 `pg_restore` 无致命错误；12 张核心表行数恢复后与源库完全一致（tenant229/app_user230/agent191/agent_memory184/conversation178/message711/knowledge_document68/media_asset81/model_usage297/quota_account229/quota_transaction1013/async_job375）；对象桶 62/62；Flyway 版本一致。
- **交付物**：`docker/docker-compose.prod.yml`、`docker/.env.prod.example`、`docker/nginx/conf.d/diewei.conf`、`docker/www/{admin,app}/`、`database/scripts/deploy/{deploy,verify_prod,backup,restore,gen-selfsigned}.sh`、`database/scripts/backup_restore_drill.sh`、`docs/08-deployment/{DEPLOYMENT_GUIDE,OPERATIONS,BACKUP_RESTORE,DELIVERY_REPORT}.md`。
- **三个必踩坑**（见 D-159）：①旧镜像 jar 无 `db/migration`→重建镜像；②镜像自带 `default.conf` 抢占 80→compose `command` 启动前删除；③nginx conf 目录 bind mount 在 WSL 得到空目录→改单文件挂载。
- **未做 / 诚实限制**：单机无 HA；备份无 WAL 归档（RPO≈24h）、无异地；未接实时监控告警；证书为自签（联调）；embedding / ASR-TTS / 支付外部依赖仍缺（1509 / 1806 / 1706）；`docker/www` 当前放的是本地构建产物（CI 应重建）。
- **提交**：`01854d9 feat(deploy): 阶段8 生产编排… (D-159)`（`git push` `7c11468..01854d9`）。

---

## 五之二十四、阶段 6 支付通道补批：微信 / 支付宝下单与回调（2026-12-08）

> 用户需求（m25334）：「支付通道接微信、支付宝 完善然后 打开 web 端我看一下」。本批把「支付未接」从事先登记的 `1706` 诚实拒绝，推进到**真实可用的下单 → 渠道回调 → 订阅激活**闭环；本机无商户号/证书，故用自带 mock 渠道做端到端验证，生产只需填 `diewei.payment.*`。

### 5x.1 范围与规模

| 项 | 数量 |
| --- | --- |
| 新增 Java 文件 | 17（common 2 / domain 3 / security 5 / application 2 / api 4 / admin 1） |
| 新增迁移 | 1（`V14__payment_order.sql`，迁移 13 → 14 份） |
| 新增索引 / 约束 | 4 索引（`ux_payment_order_no`、`ux_payment_order_idem`、`ix_payment_order_user`、`ix_payment_order_status`）+ 4 CHECK |
| 新增端点 | 7（用户下单 / 我的订单列表 / 订单详情；`notify/wechat`、`notify/alipay`；后台订单列表 / 详情） |
| 新增错误码 | 2（1709 `PAYMENT_CHANNEL_UNAVAILABLE` 503、1710 `PAYMENT_ORDER_NOT_FOUND` 404） |
| 契约 | 接口 161 → **168** / schema 225 → **230** / 错误码 113 → **115** |
| 新增测试 | `PaymentCryptoTest`（3 用例：RSA 签名验签往返、AES-256-GCM 往返 + 错误 AAD 拒绝、密钥文件缺失拒绝） |
| 新增脚本 | `database/scripts/payment_mock.py`（本地微信/支付宝 mock 网关 + 回调构造）、`database/scripts/gate_payment_e2e.sh`（端到端 29 条断言） |
| 前端 | `api/payments.ts` + `views/payments/PaymentOrdersView.vue` + 路由「支付订单」 |

### 5x.2 架构

- **端口/适配器**：`com.diewei.common.port.PaymentGateway`（`channel()` / `available()` / `createOrder(CreateOrderCommand)` / `verifyNotify(headers, body)`），实现放 `diewei-security`（与 `S3StorageGateway` 同层，D-101 纪律），由 `PaymentConfiguration` 按 `diewei.payment.<channel>.enabled` 条件装配。
- **HTTP 出站收敛到端口**：`HttpTransport`（common 端口）+ `JdkHttpTransport`（gateway 模块 `@Component`）：两个渠道适配器不再直接 `java.net.http.HttpClient`，符合 **AR-08**（gateway 模块外禁止直连 HttpClient）。
- **订单状态机**：`CREATED → PAID | CLOSED | FAILED`，`markPaid` 只允许自 `CREATED` 迁移（并发/重复回调幂等：已 `PAID` 视为成功让渠道停止重试，已关闭则拒绝）。
- **下单先打渠道、后落库**：`gateway.createOrder` 成功才 `insert(CREATED)`；渠道异常则在独立事务里落一张 `FAILED` 单 + 失败审计再抛 `1709`（**失败也留痕**，D-132 纪律）。
- **回调事务**：验签 → 订单存在性 → 渠道一致 → 金额一致（不符则关闭 + 独立审计）→ `markPaid` → 激活订阅（先 `expire` 旧 `ACTIVE` 再 `insert` 新 `ACTIVE`）→ 审计 `payment.paid`，全程一个事务。
- **回调应答按渠道渲染**：微信成功 `{"code":"SUCCESS","message":"成功"}`、失败 HTTP 500 `{"code":"FAIL"}`；支付宝成功纯文本 `success`、失败 500 `failure`。回调 body 用 `readBody(HttpServletRequest)` 读原始流（避免 form 被转换器吃掉导致验签串不一致）。
- **不即时发额度**：下单/激活只改订阅，`quota` 走既有周期发放（避免月中升级拿整月叠加），登记 TODO。

### 5x.3 安全与诚实

- **回调公开但必须验签**：两个 `notify` 路径进 `PUBLIC_PATHS`（渠道服务器无我方 token），但 `verifyNotify` 对微信做 RSA-SHA256 平台签名校验 + AES-256-GCM 解密 `resource`，对支付宝做 RSA2 验签；验签失败只 `warn` 并回失败应答，**不落任何状态**。
- **渠道不可用诚实拒绝**：未配置/未启用的渠道下单直接 `1709`（HTTP 503）并回已配置通道列表；**不伪造支付成功、不生成假流水**。
- **后台只读**：`GET /admin/payments/orders*` 权限复用 `subscription:read`，只展示订单/金额/渠道流水号，不展示渠道密钥。

### 5x.4 验证

- `mvn -o -B test`：BUILD SUCCESS（含 `ArchitectureTest` 8/8、`PaymentCryptoTest` 3/3）。
- `mvn -o -B -DskipTests clean package`：jar `diewei-boot-1.0.0-SNAPSHOT.jar` **96495229** 字节。
- `bash database/scripts/gate_payment_e2e.sh` → **`PASS=29 FAIL=0` `PAYMENT_E2E_PASSED`**：微信/支付宝各跑「下单（金额 3900 分）→ mock 渠道构造真签名回调 → 我方回调 200 → 订单 PAID → 订阅 PRO/ACTIVE/MONTHLY → 落库渠道正确」；后台订单列表 HTTP 200；非法渠道 `503 + 1709`。
- `pnpm build`：0 TS 错误（新增支付订单页 chunk 正常产出）。

### 5x.5 本批实测缺陷（都已修）

1. **`sanitizeJson` 把非法 JSON 当合法**：它 `try { readTree(raw); return raw }`，但 `JsonSupport.readTree` 对非法 JSON **返回 null 而非抛异常** → 支付宝 `form-urlencoded` 回调原文被塞进 `raw_notify::jsonb` → `invalid input syntax for type json`（500）。改为判空 + 包成 `{"raw": ...}`。
2. **微信 APIv3 密钥口径**：`aesGcmDecrypt` 要求 32 字节（UTF-8），mock/e2e 生成的是 64 位 hex → 解密直接失败。统一为 32 位 ASCII 字符串。
3. **AR-08 架构门禁拦截**：渠道适配器直连 `HttpClient`（6 处违规）→ 抽出 `HttpTransport` 端口 + `JdkHttpTransport` 实现。

### 5x.6 决策与出口

- 决策：D-160（支付网关端口+适配器分离）/ D-161（回调公开 + 强制验签 + 按渠道渲染应答）/ D-162（后台订单只读复用 `subscription:read`）/ D-163（`HttpTransport` 端口收敛出站 HTTP）。
- 出口条件：下单/回调/激活闭环 e2e 全绿；jar 与前端构建通过；三端演示可访问；契约与治理文档同步。
- **下一步 / 待用户提供**：真实微信（mchId / appId / APIv3Key / 商户私钥 / 平台证书）与支付宝（appId / 应用私钥 / 支付宝公钥）商户参数才能对接生产；App 端下单页需在 App 会话接线（本批只做了 admin-web 与 API）；周期发放额度接入 `quota` 发放器。

## 五之二十四、阶段 8 运维补强：WAL 归档 + 监控巡检 + 物理基础备份（2026-12-08）

**做了什么**（决策 D-164；低风险、可验证的服务器侧补强）：

- **WAL 连续归档**：`docker/docker-compose.prod.yml` 的 postgres 增 `pgwalarchive` 卷 + `archive_mode=on` + `archive_command='cp %p /var/lib/postgresql/wal_archive/%f'`。实测 `pg_switch_wal` 后 `archived_count=1 / failed_count=0`，归档目录出现 16MB WAL 段。
- **物理基础备份** `database/scripts/deploy/basebackup.sh`：`pg_basebackup`（plain + `-X stream` 含 WAL）打 tar.gz，实测 4,836,516 bytes 可解包。PITR = 物理基础备份 + WAL 归档。
- **监控巡检** `database/scripts/deploy/monitor.sh`：六容器 / API health / 磁盘水位 / `async_job` 死信与失败 / `pg_stat_archiver` / 备份新鲜度，FAIL 非零退出；实测 `PASS=13 FAIL=0 WARN=0 MONITOR_OK`（先跑 `backup.sh` 产出 dump 后备份项 PASS）。
- 文档：`OPERATIONS.md §2/§7`（monitor.sh + cron）、`BACKUP_RESTORE.md §1/§2/§4.1/§5`（三层备份、RPO/RTO 更新、PITR 规程、待补强）。

**明确不做 / 未做（诚实登记）**：①多实例并发闸 Redis 化（`ChatStreamService` 进程内计数，按 `TODO.md:285` 为已知部署约束，改分布式有崩溃泄漏风险，留到真多实例）；②PITR 一键恢复脚本与端到端演练（仅规程 `BACKUP_RESTORE.md §4.1`）；③WAL/base 备份异地或跨区（当前同宿主卷，仅防逻辑损坏）；④告警投递通道（`monitor.sh` 只输出状态与退出码，需外部 uptime/cron 钩子承接）。

**验证**：`docker compose -f docker/docker-compose.prod.yml config -q` OK；WAL 归档与 basebackup 均实跑取证；`monitor.sh` 全绿。

## 五之二十五、R-EXT-09 本地哈希向量兜底 + 后台 UI/UX 优化（2026-12-08）

### 5y.1 结论先说：网关没有 embedding，用「本地哈希向量」兜底

- **实测**：`GET http://127.0.0.1:3425/v1/models` 只列 5 个对话模型；逐个 `POST /v1/embeddings` 全部 400/500（上游明确回 `11351:embedding model ... not found`）。本机无 ollama / torch / onnxruntime，无外网。
- **做法（D-165）**：新增 `LocalHashingEmbedder`（CJK 单字 + 相邻二元组、英文整词，双哈希落 1536 维并 L2 归一化），开关 `diewei.embedding.local-fallback`（默认 false，演示 `.env` 置 true）。`MemoryVectorizer` 在路由失败/上游异常/空结果/维度不符四处降级，`embedding_model` 记 `local-hashing-1536`。
- **验证**：`smoke_knowledge.sh` **87/0**（`embedding 表已有向量行=True`、`检索返回 200`、`召回非空`）；`LocalHashingEmbedderTest` 5 用例绿；后端单测 **192** 全绿；jar **96498840**。
- **诚实边界**：这是**字面相似**不是语义理解（「电脑」≠「计算机」）。真实上游仍缺（R-EXT-09 不关闭）。

### 5y.2 免费模型先用：演示库默认聊天模型切到 `workbuddy/hy4flash-free`

- 仅改演示库（`UPDATE model_definition SET is_default=false …; SET is_default=true WHERE id=10`），**不进迁移**——生产默认仍应是高质量模型；需要时后台 `/models` 可改。注意 `ux_model_definition_default` 是「每个 model_type 一个默认」，必须两条语句（先全清再设一）。

### 5y.3 后台 UI/UX 优化（D-166）

- 新增 `diewei-admin-web/src/styles/global.css`（设计令牌 / 字体 / 卡片 / 表头 / 行 hover / 分页 / 滚动条 / 焦点可见 / 路由淡入 / 减少动效）。
- `layouts/AdminLayout.vue` 重写：品牌块 + 可折叠分组菜单（localStorage 记忆、<1100px 自动折叠）+ 面包屑 + 用户下拉 + 内容区最大宽 1440 + 路由过渡。
- `views/LoginView.vue` 改双栏（左侧品牌渐变面板 + 右侧表单，<760px 单列）。
- `views/payments/PaymentOrdersView.vue` 列宽收敛（订单号/流水号/时间加 `show-overflow-tooltip`），10 列在 1440 下不再挤压。
- 验证：`pnpm build` **0 TS 错误**；截图 7 张存 `docs/05-engineering/assets/admin/`（登录/概览/用户/支付订单/系统配置/套餐/审计），演示 http://127.0.0.1:5173 实时生效。

### 5y.4 冒烟脚本双模改造

- `smoke_knowledge.sh` §14/§15、`smoke_memory.sh` §16 改为按 `DIEWEI_EMBEDDING_LOCAL_FALLBACK` 分支：开 → 断言 200 + `code=0` + 召回非空 + 向量行 > 0；关 → 断言 1509/502。**避免「开着兜底跑回归把断言假绿」或「关着兜底断言 200」这类错配。**

## 五之二十六、阶段 7 集成测试（E2E-01~E2E-13）真跑完成（2026-12-08）

### 5z.1 结论：13 条 E2E 全绿（受外部依赖项标 LIMITED），1058 条断言 0 失败

- 新增编排器 `database/scripts/e2e/run_e2e.sh`：一条命令串跑 11 个脚本（先确保 8080 dev 后端在跑，以覆盖唯一依赖它的 `smoke_quota`），解析各脚本 `PASS/FAIL`，按 E2E-01~13 映射生成 `docs/07-testing/E2E_RESULTS.md`。
- 本次实测（git HEAD `d65dc34`、jar 96498840、上游 3425 `/v1/models` 200）：`smoke_quota 22/0`、`smoke_auth 48/0`、`smoke_agent 118/0`、`smoke_chat 77/0`、`smoke_memory 107/0`、`smoke_byok 48/0`、`smoke_knowledge 86/0`、`smoke_media 91/0`、`smoke_admin 319/0`、`smoke_billing 117/0`、`e2e_gap 25/0` → **合计 PASS=1058 FAIL=0，13/13 场景 PASS，`E2E_ALL_SCRIPTS_PASSED`**。

### 5z.2 修正两处「断言前提失效」（不是产品缺陷）

- `smoke_billing.sh` 的 `estimatedCost > 0`：演示库默认模型已切免费 `hy4flash-free`（单价 0，D-165），`estimatedCost=0` 才是正确行为 → 改为**按所用模型真实单价自适应**（免费断言 0、付费断言 >0），并打印所用模型与单价。
- `e2e_gap.sh` §B 的「被吊销设备 token 应 401」：access token 是无状态 JWT（`jwt.user.access-ttl=900s`），过滤器只验签+过期、不查会话状态，吊销在 **refresh 时生效** → 改断言**被吊销会话的 refresh 失效**，并把「旧 access token ≤15 分钟内仍可用」作为已知设计权衡显式记录。§A 触发的 `EMBEDDING 1509` 属 R-EXT-09 环境受限，worker ERROR 守卫改为**扣除 embedding 类后判定**，其余 ERROR 仍判失败。

### 5z.3 诚实边界（LIMITED，未真正功能完成）

- E2E-07 检索：仅本地哈希向量兜底（字面非语义），真实 embedding 上游缺失（R-EXT-09），语义召回未验证。
- E2E-08：ASR/TTS 无供应商，按契约 1807/1806 诚实失败，语音功能实际不可用；图片分析可 PASS。
- E2E-09：支付未接真实商户（R-OPS-03），1706。未覆盖：iOS（需 macOS）、真实支付退款、跨区/异地备份、多实例 HA。

### 5z.4 产出与证据

- `database/scripts/e2e/run_e2e.sh`（编排器）、`database/scripts/e2e/e2e_gap.sh`（§A 切模型一致性 / §B 多设备同步与吊销）、`docs/07-testing/E2E_TEST_PLAN.md`（状态更新为已全量真跑）、`docs/07-testing/E2E_RESULTS.md`（真跑生成，1058/0）。

## 五之二十七、个人自定义 OpenAI 兼容服务（个人 Key，2026-12-09）

**目标**：让用户用自己的 OpenAI 兼容服务（自填 `baseUrl` + `key` + 模型名），对话、摘要、记忆抽取、向量化、语音全部可走个人 Key。

**改动**：
- 迁移 **V15**（`user_api_key.base_url/protocol`、`provider_id` 可空、`ux_user_api_key_base_url`；`model_provider` 种子 `custom-byok`；`model_definition.owner_user_id` + `ux_model_definition_owner_code`；`DO$$` 自检）。
- 后端：`ApiKeyService`（自定义 baseUrl 校验/归一、`ApiKeyView` 加 baseUrl/protocol、test 用用户 baseUrl）、`ModelRouteResolver`（owner 隔离查询 + baseUrl/protocol 覆盖）、新增 `UserModelService` + `UserModelController`（`GET/POST /api/v1/me/models`、`DELETE /{id}`）、`ApiKeyCreateRequest` 加 baseUrl。
- 契约：171 接口 / 233 schema / 115 错误码 / 19 限流策略，三个 `--check` 通过。
- App：`我的 → API Key` 页支持「自定义服务地址」；新增「我的模型」卡片（新建/删除自定义模型）；`flutter analyze` 无 issue。
- 端到端：`database/scripts/custom_key_mock.py` + `gate_custom_key_e2e.sh` → `PASS=26 FAIL=0`。

**验证**：`mvn -o -B test` 全绿（application 197 / boot 8）、jar **96513247** 字节、V15 已在演示库执行成功。

**未做 / 限制**：真实第三方服务凭据由用户自备（本机仅 mock 验证）；`base_url` 未做域名/IP 白名单（R-SEC-14）；App 端「按用途绑定模型」的入口沿用既有 Agent 设置页，本轮未新增该页交互。

---

## 五之二十八、App 全局 UI/UX 收敛（第 13 批 App UI/UX，2026-12-09）

**目标**：按用户「优化app的ui/ux」，在不推翻版式、不引新依赖前提下，收敛主题 token、补齐 M3 组件默认样式与聊天关键交互。

**改动（4 文件，surgical）**：
- `diewei-app/lib/core/theme/app_theme.dart`：新增 `navigationBarTheme`（高 64 / 选中指示 primaryContainer / label 恒显 / 图标文字按 selected 切色）、`dialogTheme`、`bottomSheetTheme`（顶部 20 圆角）、`chipTheme`、`progressIndicatorTheme`；`cardTheme` 底色改 `surfaceContainerLow`。
- `diewei-app/lib/core/widgets/state_views.dart`：6 个状态视图改用 `colorScheme` 语义色（Builder 取 context），全仓 `Colors.*` 硬编码 14 → 0；方法签名不变。
- `diewei-app/lib/features/chat/chat_tab.dart`：发送键入参实时启停（空文本置灰）、消息按日分隔（新增 `Timestamps.dayHeader` + `_DayDivider`）、会话左滑归档/右滑删除（`Dismissible` + `confirmDismiss` 恒 false，移除交 controller）。
- `diewei-app/lib/core/format/formatters.dart`：新增 `Timestamps.dayHeader`。

**验证**：`flutter analyze lib test` No issues；`flutter test` 16 passed / 1 skipped；`flutter build web --release` ✓ Built。

**未做 / 限制**：无头截图脚本 `shot_app.sh` 本轮登录失败（浏览器侧 fetch 报「网络异常」，curl 与 CORS 预检均 200，属既有 headless/CDP 环境 flaky），未附新截图；memory/growth/knowledge/account 未逐页重构细节（颜色随主题生效）。决策见 **D-169**。

---

## 五之二十九、App 二级页 UI/UX 打磨（记忆/成长/知识/我的，2026-12-09）

**目标**：按用户「2继续打磨」，承接 §五之二十八 的全局收敛，聚焦记忆/成长/知识/我的四个二级页的具体粗糙点：加载态不统一、真实功能缺口、过时文案。不新增依赖、不改接口。

**改动（4 文件）**：
- `diewei-app/lib/features/memory/memory_tab.dart`：修复 `_MemoryTile` 长按菜单「编辑」项点击无反应的**真 bug**——`_MemoryTile` 补 `onEdit` 回调、`onSelected` 加 `case 'edit'`，接 `_openEditor(context, agentId, existing: memory)`。
- `diewei-app/lib/features/growth/growth_tab.dart`：三处 `FutureBuilder` 加载态由裸 `Center(CircularProgressIndicator())` 改为 `StateViews.loading(hint:)`（读成长档案 / 它现在的样子 / 版本记录）。
- `diewei-app/lib/features/knowledge/knowledge_tab.dart`：①两处加载态改 `StateViews.loading`；②页尾「当前环境没有向量模型，检索会返回 1509」改为条件式措辞（D-165 本地哈希兜底后不再必然 1509）；③**新增「删除知识空间」入口**——空间卡加 ⋯ 菜单「删除空间」→ 二次确认（提示 `docCount` 与不可撤销）→ `knowledge.deleteSpace(id)` → 刷新；错误走 `ApiException.toDisplayString()`。
- `diewei-app/lib/features/account/account_tab.dart`：`_QuotaCard` 加载态改 `StateViews.loading('正在读取用量…')`。

**验证**：`flutter analyze lib test` No issues；`flutter test` 16 passed / 1 skipped；`flutter build web --release` ✓ Built（buildexit 0）。

**未做 / 限制**：growth 人格版本对比/回滚仍只读；知识文档片段预览依赖向量上游；未附新截图（headless 截图环境 flaky）。决策见 **D-170**。

---

## 五之三十、成长页人格版本「对比 + 退回」入口打磨（2026-12-09）

**背景**：承接 §五之二十九，用户「继续」。成长页原先只能「长按时间线」退回、且无版本对比，入口不可发现。本轮做成显式操作 + 差异对比。

**改动（1 文件 `diewei-app/lib/features/growth/growth_tab.dart`）**：
- `_VersionTile` 新增 `current`（时间线首条＝当前版本）；每个非最新版本右侧由「长按可退回」提示改为**显式「退回」`TextButton`**（保留长按作为快捷方式）。
- 新增 `_changesVsCurrent()`：把本版 `snapshot` 与当前版逐字段比对（identityText / backgroundStory / speakingStyle / greetingText / personalityTraits / behaviorRules），返回变化维度的中文名。
- 快照底部弹层新增 `_DiffHint`：「与当前版本相比：身份、性格 有变化」/「与当前版本相比：没有差异」，随版本自动计算。
- 底部说明文案改为「要回到这一版，点时间线里的『退回』，或长按那一条」。

**验证**：`flutter analyze lib test` No issues；`flutter test` 16 passed / 1 skipped；`flutter build web --release` ✓ Built（EXIT=0）。

**未做 / 限制**：对比是「维度级」提示（哪些字段变了），非逐字 diff；成长页仍无「编辑人格」入口（在 Agent 设置页）。决策见 **D-171**。

---

## 五之三十一、记忆待确认 / 冲突页 UI/UX 打磨（2026-12-09）

**背景**：用户「继续」。承接 §五之三十。发现两处真实缺口：①冲突页只给「以之前的为准 / 以刚才的为准」两个按钮，但后端支持 `MERGE`（`MemoryConfirmService.requireDecision` 认 `KEEP_EXISTING`/`TAKE_INCOMING`/`MERGE`，且 MERGE 时 `correctedValue` 必填、合并结果落在既有那条上）；`_ConflictCard.onResolve` 的 `corrected` 参数一直存在却从未被传值——**后端有能力、前端没接**。②待确认卡片不显示该条记忆的类型与可信度，用户难以判断该不该信。

**改动（1 文件 `diewei-app/lib/features/memory/memory_tab.dart`）**：
- `_PendingCard`：内容下方新增一行元信息「<类型> · 可信度 <很确定/较确定/不太确定/需要确认>」（取 `memory.typeLabel` 与 `memory.confidenceLabel`）。
- `_ConflictCard`：新增「两句都对，合并成一条」入口 → 弹窗预填两句话、可编辑 → 保存后 `_resolve(existing.memoryId, 'MERGE', corrected: 文本)`；`_resolve` 增加 `corrected` 具名参数并透传给 `onResolve(winner, decision, corrected)`。

**验证**：`flutter analyze lib/features/memory/memory_tab.dart` No issues；`flutter test` 16 passed / 1 skipped；`flutter build web --release` ✓ Built（EXIT=0）。

**说明（门禁）**：全量 `flutter analyze lib test` 本轮报 1 条 `unused_import: verify_email_page.dart`（`diewei-app/lib/features/auth/login_page.dart:10`）——属**并行会话**正在改的 auth 文件（`login_page.dart`/`register_page.dart`/`auth_repository.dart` 已改、`verify_email_page.dart` 未跟踪），非本批改动；本批自有文件 analyze 干净。

**未做 / 限制**：待确认卡片仍无「批量记住 / 批量忽略」；冲突对比未标时间戳。决策见 **D-172**。

---

## 六、未完成 / 明确不做（累计）

- ~~未写任何业务代码（**按流程要求**，阶段 1–5 不写代码，见 D-014）。~~ **阶段 5 已开始写工程代码**（骨架，无业务逻辑），业务实现留阶段 6。
- ✅ 已创建 `diewei-server` / `diewei-admin-web` / `diewei-app` / `docker/`。
- **`api`/`admin`/`worker` 三模块只有 pom，无真实纵向切片**：跑起来只有 `/actuator/health`。
- ~~**`docker compose` 的 `api`/`worker` 未构建启动**（AC-P5-09 未完成），阶段 7 前必须补。~~
  **✅ 2026-12-04 已补齐**：`gate_ac_p5_09.sh` 六组 16 条断言全绿（`AC_P5_09_PASSED`），
  镜像 651MB、api/worker 双容器 healthy、worker 不监听端口、端到端 XADD→消费→XACK 全通。
  详见 `docs/05-engineering/STAGE5_ACCEPTANCE_REPORT.md` 的「AC-P5-09 补记」一节。
- **ArchUnit AR-01/AR-07 用 `allowEmptyShould(true)`**（`knowledge` 与 `admin` 包为空），域补齐后改回严格。
- **后台 41 页只做 8 页**，未实现的页面清单写在 `router/index.ts` 注释。
- **App 只有 3 页**（登录/注册/首页空态）。
- **无 `.gitattributes`**：`core.autocrlf=true` 下每个文件都有 CRLF 警告。
- **`UserSetting.extra`(JSONB) 用 `String` 承载**：无业务读路径，有真实查询需求时再引 TypeHandler。
- **初始化数据的价格与额度是占位值**（D-040），不可当既定商业策略。
- **所有向量都是构造数据**，无一条来自真实 embedding 模型；检索质量留阶段 7。
- 预建月分区只有 14 个月，之后依赖 `*_default`（MG-L01）。
- 未做「迁移中途失败」演练；未在 PG 16 以外版本验证。
- ER 图只验证了结构正确，**布局重叠未验证**（jsdom 无布局引擎）。
- **注销脚本未接入应用层**：`anonymize_and_purge_account.sql` 目前是「由运维按 `tenant_id`/`user_id` 手工调用」的脚本，阶段 6 需包成 `DELETE /v1/account` 的异步任务，并补「7 天冷静期」与「撤销注销」的服务端逻辑。
- **`subject_hash` 的盐管理未定**：脚本要求调用方传 `-v subject_salt=...`，盐的存放位置（KMS / 环境变量 / 配置表）留阶段 5 决定；盐若泄露，「不可逆」就不成立。
- **保留期清理未上定时任务**：`retention_sweep.sql` 需由运维或调度器按日执行，阶段 8 接入。
- **WebSocket 推送未设计**：V1 用轮询 + App 本地通知，服务端主动推（`reminder_execution_log.notify_channel='PUSH'`）留阶段 8。
- **管理员 TOTP 只有错误码没有流程**：`2004`/`2005` 已定义，绑定/解绑/备用码与「哪些角色强制开」留阶段 6。
- **SSE 续传只有机制没有窗口**：Redis 保留 1 小时，超过 1 小时只能回落 `GET /messages/{id}` 取终态。
- **分页上限 100 未压测**：`limit`/`size` ≤ 100 是经验值，未在 3 亿量级验证深分页耗时。
- **`/subscription/change` 支付流程未接**：V1 只记意向、后台人工处理，真实支付回调与对账待定。
- **未生成客户端 SDK**：OpenAPI 可被 `openapi-generator` 消费，Dart/TS SDK 留阶段 5。
- **`API_EXAMPLES.md` 的响应是构造值**：字段与 854 列核对过，数值无业务含义，阶段 6 服务跑起来后应换成真实响应。

---

## 七、下一步（阶段 6 后续批次）

阶段 6 是「模块开发（11 批）」，出口条件：每批 DoD 通过。第 1 批（认证纵向切片）、第 2 批（限流 + 会话安全加固）、第 3 批（Agent 与人格）、第 4 批（Agent 设置与模型配置）、第 5 批（会话与消息 + SSE 流式 + BYOK + 首个真实上游网关）与第 7 批（知识库与媒体 + 对象存储）已完成。

**批次表在 2026-12-04 做过一次重排**：原第 6 批是「模型网关 + Provider 适配器」，但网关是第 5 批流式的必要条件（没有 `ModelGateway` 实现就没有上游可流），已随第 5 批一起做掉（见 §五之八）。因此后续批次整体前移一格，并把原本挤在最后的知识库与媒体拆成独立一批——它们是本项目仅有的两个「异步 + 对象存储」场景，与记忆（同步、纯 PG + pgvector）放在一起会让一批里同时出现三种存储语义，出了问题难以定位。

| # | 批次 | 内容 | 依据 |
| --- | --- | --- | --- |
| 1 | ✅ 第 1 批 | 认证纵向切片：注册/验证/登录/刷新/登出/找回/重置/改密/会话 + `/me` + 设备，20 个端点 | `API_SPEC.md:127-471` |
| 2 | ✅ 第 2 批 | 限流（19 条策略全部生效）+ 会话来源（IP/UA）+ 删除契约外的 `GET /me/profile` | `api_endpoints.py:24-44`、`RISK_REGISTER` §二 第 1 条 |
| 3 | ✅ 第 3 批 | Agent 域：CRUD + 归档/恢复/软删 + 人格版本与回滚 + 默认 Agent + 成长档案（10 个端点，`POST /personas/generate` 见 D-070） | `API_SPEC.md:473-711` |
| 4 | ✅ 第 4 批 | 模型目录 + Agent 用途级模型绑定（CHAT 走能力校验、五种辅助用途、BYOK 绑定校验）+ **`agent_setting` 七项可调项读写**，共 6 个端点 | `V2:132-149`、`V4:28-150` |
| 5 | ✅ 第 5 批 | **会话与消息 + 流式**（SSE 五事件、心跳、续传）+ 额度预扣/结算真并发 + `user_api_key` 四端点+ **模型网关与 Provider 适配器**（原第 6 批内容），共 18 个端点 | `SEQUENCE_DIAGRAMS.md`、R-ARC-04、`MODULE_DESIGN.md` §7 |
| 6 | ✅ 第 6 批 | **记忆与用户认知**（记忆 CRUD + 确认/拒绝 + 冲突裁决 + 三种删除粒度）+ 补做 `POST /personas/generate`（D-070）+ 异步任务链路从零建起，15 个端点 | `API_SPEC.md` memories 段、`V3` |
| 7 | ✅ 第 7 批 | **知识库与媒体**：对象存储预签名直传 + 文档解析切块 + 混合检索 + 媒体生命周期 + 四个真实 JobHandler + 后台三端点，27 个端点 | `API_SPEC.md` knowledge/media 段、`V3`、`V4`、Redis Stream |
| 8 | ✅ 第 8 批 | 订阅、额度、用量与账号（含注销冷静期与撤销），11 个端点 | `API_SPEC.md` subscription/quota/usage/account 段 |
| 9 | ✅ 第 9 批 | **后台接口**（`diewei-admin` 首次有纵向切片）+ **RBAC 到按钮级**（`PermissionAspect` + 权限码驱动），51 个新增端点（后台累计 54） | `ADMIN_PAGE_LIST.md` |
| 10 | 第 10 批 | 后台前端补页面（39 页，按权限域分批） | `ADMIN_PAGE_LIST.md:60-98` |
| 11 | ✅ 第 11 批 | App 补页面（会话/记忆/知识库）：聊天图片发送、记忆分类筛选+详情页、知识库上传+文档详情+检索 | `APP_PAGE_LIST.md` |
| — | ✅ 导出补批 | 账号数据导出：`EXPORT` JobHandler + `POST/GET /account/export-request`（202/200）+ App 导出页 P-97，补齐 B2 遗留 | `APP_PAGE_LIST.md` P-97、FR-AUTH-09、AC-AUTH-16 |
| — | 跨批 | ~~`docker build` 打通 api/worker（AC-P5-09）~~ **已补齐**；ArchUnit AR-01/AR-07 改回严格；`subject_hash` 盐管理；管理员 TOTP 流程；`openapi-generator` 生成 SDK | 见 `TODO.md` |

### 7.0 开工前需定夺（2026-12-04 第 5 批后现状）

1. ~~**`ModelGateway` 的实现范围**~~ **已落地并已真跑**：`diewei-gateway` 10 个文件 **1686 行**，`DefaultModelGateway` 249 + `OpenAiCompatibleAdapter` 695，覆盖 SSE 解析、错误码映射（401/403→1601、402→1602、429→1607、404→1604、超时→1603、其余→1606）、熔断与指数退避重试。**已接本机 3425 网关（`http://127.0.0.1:3425`，无需鉴权）并真实出字**，`smoke_chat.sh` 77/77 证明`usage.estimated=false`（真实用量而非估算）。**仍未接商业 Provider**（无 `sk-` 类 Key），Anthropic 协议适配器只写了骨架未跑通——这是阶段 7 的事。

   **第 5 批新暴露的一条**：`fallback_model_id` 列存在但**未使用**，上游失败时不切备用模型。契约没要求，但 R-EXT-02 的缓解程度因此只能算「部分」。是否做、做在哪一层（网关还是 `ChatStreamService`），**第 6 批开工前需要用户定夺**——它影响 `model_usage` 的记账主体（备用模型的用量记给谁）。
2. ~~**`agent_setting` 是否补端点**（第 4 批遗留 G5）~~ **已定夺并落地**（D-083/D-084，见 §五之七）：契约新增 `GET`/`PATCH /api/v1/agents/{id}/settings`，四份产物已重生成（157 接口），冒烟第 33 节 37 条断言全绿。**遗留一个语义点**：`agent_model_config.temperature` / `maxOutputTokens` 会盖过 `agent_setting` 的同名列，前端必须把这个优先级说清楚，否则用户会以为设置没生效。
3. ~~**`user_api_key` 的 CRUD 与 `AES_MASTER_KEY` 接入方案**~~ **已完成**：四端点落地（创建/列表/测试/删除），`AesGcmSecretCipher`（AES-256-GCM，密文布局 `[1 版本][12 IV][密文][16 tag]`，密钥支持 base64 与 hex 两种写法），`smoke_byok.sh` 48/48 证明「加密落库 + 明文不出接口 + 审计只记 hint + BYOK 真能对话 + 删除连带降级回 PLATFORM」。`docker/.env.example` 的 38 字符占位已改为留空 + 生成说明。**遗留 G9**：换钥流程未实现（密文头有版本字节，但轮换逻辑未写）。

4. **新增（第 5 批遗留，第 6 批开工前需定夺）：记忆抽取的触发时机与成本归属**。`MEMORY_EXTRACT` 用途已可绑定模型，但「何时抽」有三种做法——每轮对话后异步抽、会话结束时抽、定时批量抽。它们对 `model_usage` 的记账主体（记给用户还是记给平台）、对额度消耗的可见性、对抽取质量的差别都很大，且直接决定第 6 批的作业队列设计。**建议在开工前定，否则第 6 批的 `job` 表设计要返工。**

### 7.1 阶段 6 单批 DoD（每批都按这个过）

1. `mvn -q -DskipTests package` + `mvn test` **两个阶段都过**（§四 4.4 第 1 条的教训）
2. 新增接口的 DTO 与 `docs/04-api/` 契约逐字段核对；契约要改就先改 `tools/api/` 再重跑生成器
3. 新增错误码先写进 `api_errors.py`，再 `gen_java_errorcode.py`（禁止手改 `ErrorCode.java`）
4. 租户过滤一律走 `TenantContext`，不许从参数取（AR-02 会拦，但要人先想对）
5. 写接口必须有 `Idempotency-Key` 处理（契约里 4 个必填 + 80 个逐条声明）
6. 该批涉及的存储层改动必须附「真跑一次」的证据（Flyway 迁移 + 一条真实 SQL 结果）
7. **新增 ORM 实体必须真打一次库**：`Boolean` 字段的手写 getter 会与 Lombok 冲突；JSONB 列必须挂 `JsonbStringTypeHandler`，`inet` 列必须挂 `InetStringTypeHandler`（§五 5.4、§五之二 5b.4 的教训）
8. **批量接口必须跑 `smoke_*.sh` 脚本**，断言数量不少于端点数的 1.5 倍
9. **改完迁移必须重新 `mvn package` 再冒烟**——否则测的是上一版的 schema（§五之二 5b.4 第 3 条）

---

## 八、环境快照（阶段 5 实测，阶段 6 第 1 批复用）

| 项 | 值 |
| --- | --- |
| OS | Ubuntu 24.04.4 LTS（WSL2），20 核 / 15 GB 内存（可用 13G）/ 922 GB 可用 |
| 工作区 | `/home/wangchong/projects/diewei`（UNC：`\\wsl.localhost\Ubuntu-24.04\home\wangchong\projects\diewei`） |
| 属主 | wangchong:wangchong（root 属主问题已由 D-017 修复） |
| JDK | OpenJDK 21.0.13.1（`JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64`） |
| Maven | 3.9.9（/opt/apache-maven-3.9.9，`/usr/local/bin/mvn`） |
| Node / npm | v22.22.0 / 10.9.4 |
| **pnpm** | **12.25.1**（`~/.npm-global/bin/pnpm`，原生 ELF 可执行文件） |
| **Flutter** | **3.50.1 stable**（Dart 3.14.0 / DevTools 2.61.0，`~/flutter`） |
| Docker | 29.9.3（Docker Desktop），Compose v5.7.0 |
| **开发库容器** | `diewei-postgres`(5432) / `diewei-redis`(6380→6379) / `diewei-minio`(9000-9001)，三者 healthy |
| **验证用 PG 容器** | `diewei-pg-verify` = `pgvector/pgvector:pg16`，端口 `55432:5432`，用户 `diewei` / 库 `diewei` + `diewei_ddl_test` |
| **PostgreSQL 实测版本** | **16.16** (Debian 16.16-1.pgdg12+1)，**pgvector 0.8.7** |
| Git | 2.43.0，user.name=WangChong，user.email=17638357663@163.com |
| Python | 3.12.3 + **PyYAML 6.0.1**（生成器唯一依赖）+ **pip 26.3**（`--user`，`/home/wangchong/.local`） |
| 对象存储镜像 | `pgsty/silo:latest`（替代已下架的 `minio/minio`，见 D-054） |
| Shell 环境变量 | `PUB_HOSTED_URL`/`FLUTTER_STORAGE_BASE_URL` 已写入 `~/.bashrc` 与 `~/.profile`；`PATH` 含 `~/.npm-global/bin`、`~/flutter/bin`、`~/.local/bin` |
| **仍缺失** | Android SDK（仅打包 APK 需要，`analyze`/`test` 不需要）、redis-cli、`unzip`、Chrome、Linux 桌面工具链（clang/ninja/libgtk-3-dev）；无 sudo 权限；无 macOS/Xcode |

### 7.1 环境与工具链经验（后续复用）

- **psql 不再需要装在宿主**：用 Docker Desktop 起 `pgvector/pgvector:pg16`，`docker cp` + `psql -f` 即可跑全部 DDL 与断言。这是用户 m00552 的直接指示。
- `mmdc`（mermaid-cli）不可用（puppeteer Chromium 下载超时、缓存 zip 损坏、系统无 `unzip`）；替代方案 `jsdom + mermaid`，需给 `getBBox` / `getComputedTextLength` / `getScreenCTM` / `CSSStyleSheet` / `CSS.escape` 打垫片。
- PowerShell 调 WSL 时 `$`、反引号、`|`、中文、嵌套引号都会被 pwsh 抢先解析 → **复杂脚本一律用 write 工具落盘再执行**（`wsl.exe -d Ubuntu-24.04 -- python3 /path/x.py`），或直接用 `read`/`grep` 工具走 UNC 路径。`head`/`tail`/`sed` 在 pwsh 里不是 cmdlet，必须包在 `bash -c` 内。
  - 补充（阶段 5 反复踩）：双引号里的 `$(...)` 与含 `(`/`)` 的路径会被 PowerShell 抢先展开，报 `Get-Date : 无法绑定参数"Date"` 或 `syntax error near unexpected token '('`。**已固定为「一律落盘 .sh 再 `wsl.exe -- bash /path/x.sh`」**，脚本内自己 `export PATH="$HOME/.npm-global/bin:$HOME/flutter/bin:/usr/local/bin:/usr/bin:/bin"`。
- **无 sudo 时所有安装落 `$HOME`**：`corepack enable pnpm` 写 `/usr/bin` 报 `EACCES`，改用 `npm install -g pnpm`（prefix 已是 `~/.npm-global`）；`ensurepip` 不可用，改用 `get-pip.py --user --break-system-packages`。
- **官方源可能极慢或已下架**：`storage.googleapis.com` 实测 45 KB/s（1.4GB 要 9 小时），换 `storage.flutter-io.cn` 后 5~8 MB/s；`minio/minio` 已从 Docker Hub 删除。**装任何东西前先测速/先试拉，不要假设官方源可用。**
- **`flutter analyze` 有 info 即返回非零**：出口条件写「无 error」时，实际必须做到零 issue。
- **pnpm 12 的构建白名单键名变了**：`package.json` 的 `pnpm.onlyBuiltDependencies` 失效，须写 `pnpm-workspace.yaml` 的 `allowBuilds`。
- **`<mirrorOf>*</mirrorOf>` 是单点**：私有 Nexus 不可达时 Maven 直接失败且不回落中央仓。项目内自带 `.mvn/settings.xml`（`<mirrorOf>central</mirrorOf>` → 阿里云）+ `.mvn/maven.config` 自动加载。
- **涉及文件权限的 git 操作必须在 WSL 内执行**：Windows 侧经 UNC 读不到真实 POSIX 模式位，`core.filemode=true` 下把 `100755` 误报为已修改（`git diff --stat` 却是 0 行）。
- **`npx --yes` 首次运行会拉包**，`@redocly/cli` 约 30 秒；CI 里应预装或缓存，不要每次现拉。
- 生成器类脚本的价值在 `--check` 模式：它让「产物与源数据是否一致」变成一条布尔判断，而不是靠人读四份文档比对。
