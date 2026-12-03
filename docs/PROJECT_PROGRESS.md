# PROJECT_PROGRESS — DIEWEI 进度真相源

> 本文件是进度的**唯一真相源**。每轮工作结束必须更新：做了什么 / 没做什么 / 下一步。
> 任何 Agent 接手项目时，先读本文件恢复到当前状态，不得从零开始。

**最后更新**：2026-12-03（D-041 注销口径落地 + 验证脚本仓库化）
**当前阶段**：阶段 3（数据库设计）— **已完成，等待用户确认**
**下一阶段**：阶段 4（API 设计）

---

## 一、阶段总览

| 阶段 | 内容 | 状态 | 出口条件 | 确认状态 |
| --- | --- | --- | --- | --- |
| 1 | 需求分析 + PRD | ✅ 完成 | docs/01-product 齐备 | ✅ 用户已确认（m00209） |
| 2 | 系统架构设计 | ✅ 完成 | Mermaid 图 + 选型理由 | ✅ 用户已确认（m00552） |
| 3 | 数据库设计 | ✅ 完成 | 空库一次性执行成功 | ⏳ 等待用户确认 |
| 4 | API 设计 | ⬜ 未开始 | OpenAPI 可解析 | — |
| 5 | 工程结构落地 | ⬜ 未开始 | 编译/构建/compose 通过 | — |
| 6 | 模块开发（11 批） | ⬜ 未开始 | 每批 DoD 通过 | — |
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

## 三、未完成 / 明确不做（当前阶段）

- 未写任何业务代码（**按流程要求**，阶段 1–5 不写代码，见 D-014）。
- 未创建 `diewei-server` / `diewei-app` / `diewei-admin-web`（阶段 5 起）。
- 未写 OpenAPI（阶段 4）。
- **初始化数据的价格与额度是占位值**（D-040），不可当既定商业策略。
- **所有向量都是构造数据**，无一条来自真实 embedding 模型；检索质量留阶段 7。
- 预建月分区只有 14 个月，之后依赖 `*_default`（MG-L01）。
- 未做「迁移中途失败」演练；未在 PG 16 以外版本验证。
- ER 图只验证了结构正确，**布局重叠未验证**（jsdom 无布局引擎）。
- **注销脚本未接入应用层**：`anonymize_and_purge_account.sql` 目前是「由运维按 `tenant_id`/`user_id` 手工调用」的脚本，阶段 6 需包成 `DELETE /v1/account` 的异步任务，并补「7 天冷静期」与「撤销注销」的服务端逻辑。
- **`subject_hash` 的盐管理未定**：脚本要求调用方传 `-v subject_salt=...`，盐的存放位置（KMS / 环境变量 / 配置表）留阶段 5 决定；盐若泄露，「不可逆」就不成立。
- **保留期清理未上定时任务**：`retention_sweep.sql` 需由运维或调度器按日执行，阶段 8 接入。

---

## 四、下一步（阶段 4 计划）

进入阶段 4 后产出 `docs/04-api/`：

1. `API_SPEC.md` — 30 类接口逐条（Method/URL/功能/认证/权限/参数/响应/错误码/校验/幂等/分页/限流）
2. `OPENAPI.yaml` — **必须被 `@redocly/cli lint` 或 `swagger-parser` 解析零 error**
3. `ERROR_CODES.md` — 1xxx 通用 / 11xx 认证 / 12xx Agent / 13xx 会话 / 14xx 记忆 / 15xx 知识 / 16xx 模型 / 17xx 额度 / 18xx 媒体 / 19xx 任务 / 20xx 后台
4. `API_EXAMPLES.md` — 字段与 854 列一一对应
5. `STAGE4_ACCEPTANCE_REPORT.md`

**出口**：OpenAPI 可解析无 error；错误码双向全覆盖（规范里出现的 code 都有定义，定义的 code 都被用到）；用户确认后才进阶段 5。

---

## 五、环境快照（阶段 3 实测）

| 项 | 值 |
| --- | --- |
| OS | Ubuntu 24.04.4 LTS（WSL2），20 核 / 15 GB 内存（可用 13G）/ 922 GB 可用 |
| 工作区 | `/home/wangchong/projects/diewei`（UNC：`\\wsl.localhost\Ubuntu-24.04\home\wangchong\projects\diewei`） |
| 属主 | wangchong:wangchong（root 属主问题已由 D-017 修复） |
| JDK | OpenJDK 21.0.13.1 |
| Maven | 3.9.9（/opt/apache-maven-3.9.9，`/usr/local/bin/mvn`） |
| Node / npm | v22.22.0 / 10.9.4 |
| Docker | 29.9.3（Docker Desktop），Compose v5.7.0 |
| **验证用 PG 容器** | `diewei-pg-verify` = `pgvector/pgvector:pg16`，端口 `55432:5432`，用户 `diewei` / 库 `diewei` + `diewei_ddl_test` |
| **PostgreSQL 实测版本** | **16.16** (Debian 16.16-1.pgdg12+1)，**pgvector 0.8.7** |
| Git | 2.43.0，user.name=WangChong，user.email=17638357663@163.com |
| **缺失** | flutter、pnpm、redis-cli、`unzip`；无 macOS/Xcode |

### 5.1 环境与工具链经验（后续复用）

- **psql 不再需要装在宿主**：用 Docker Desktop 起 `pgvector/pgvector:pg16`，`docker cp` + `psql -f` 即可跑全部 DDL 与断言。这是用户 m00552 的直接指示。
- `mmdc`（mermaid-cli）不可用（puppeteer Chromium 下载超时、缓存 zip 损坏、系统无 `unzip`）；替代方案 `jsdom + mermaid`，需给 `getBBox` / `getComputedTextLength` / `getScreenCTM` / `CSSStyleSheet` / `CSS.escape` 打垫片。
- PowerShell 调 WSL 时 `$`、反引号、`|`、中文、嵌套引号都会被 pwsh 抢先解析 → **复杂脚本一律用 write 工具落盘到 `/tmp/mmd/`，再 `bash -lc "python3 /tmp/x.py"`**。`sed -i` 只对纯 ASCII 简单替换可靠。
- psql 脚本里不要写 `NOTICE xxx` 伪语句（会报语法错），用 `SELECT 'marker' AS m;` 或 `DO $$ ... RAISE NOTICE ... $$`。
