# PROJECT_PROGRESS — DIEWEI 进度真相源

> 本文件是进度的**唯一真相源**。每轮工作结束必须更新：做了什么 / 没做什么 / 下一步。
> 任何 Agent 接手项目时，先读本文件恢复到当前状态，不得从零开始。

**最后更新**：阶段 2 完成
**当前阶段**：阶段 2（系统架构设计）— **已完成，等待用户确认**
**下一阶段**：阶段 3（数据库设计）

---

## 一、阶段总览

| 阶段 | 内容 | 状态 | 出口条件 | 确认状态 |
| --- | --- | --- | --- | --- |
| 1 | 需求分析 + PRD | ✅ 完成 | docs/01-product 齐备 | ✅ 用户已确认（m00209） |
| 2 | 系统架构设计 | ✅ 完成 | Mermaid 图 + 选型理由 | ⏳ 等待用户确认 |
| 3 | 数据库设计 | ⬜ 未开始 | 空库一次性执行成功 | — |
| 4 | API 设计 | ⬜ 未开始 | OpenAPI 可解析 | — |
| 5 | 工程结构落地 | ⬜ 未开始 | 编译/构建/compose 通过 | — |
| 6 | 模块开发（11 批） | ⬜ 未开始 | 每批 DoD 通过 | — |
| 7 | 集成测试 + 业务闭环 | ⬜ 未开始 | E2E 13 条全绿 | — |
| 8 | 部署上线 + 交付 | ⬜ 未开始 | 备份恢复演练通过 | — |

---

## 二、阶段 2 完成明细

### 2.1 产出文件（`docs/02-architecture/`，共 8 份 3436 行 158626 字节）

| 文件 | 规模 | 内容要点 |
| --- | --- | --- |
| `ARCHITECTURE.md` | 430 行 / 24033 B | 目标 G1–G7、系统上下文图、分层图 + ArchUnit R-01~R-08、Maven 9 模块与依赖表、**TenantContext 放 common 的成环论证**、运行时视图（虚拟线程 / 200 SSE / TTL 防串号）、8 个限界上下文、AD-01~AD-10（含被否方案）、失败降级表 + fail-closed、可演进性、质量属性↔AC 映射、8 项不做、**C1–C14 逐条落地 14/14**、**TBD-01~06 挂接 6/6**、**§14 表级归属索引 63/63** |
| `MODULE_DESIGN.md` | 589 行 / 26172 B | 逐模块契约：`ApiResponse<T>` / `CursorPage<T>` / `TenantContext` / `TenantPrincipal` 真实签名、ErrorCode 10 段、`MessageStateMachine.ALLOWED`、seq 用 `SELECT … FOR UPDATE`、记忆 locked→建议、`QuotaLedgerService` reserve/settle/release/reconcile、过滤器链顺序、双密钥 audience、gateway 3 适配器 + 重试/熔断/信号量、ContextBuilder 预算与裁剪顺序、6 个领域事件 `AFTER_COMMIT`、9 消费者、6 定时任务、ArchUnit AR-01~AR-08 |
| `SEQUENCE_DIAGRAMS.md` | 900 行 / 35930 B | F-01~F-13 实现级时序 + 后台 Agent 列表 = **20 个 Mermaid 图**；不变量 I-1~I-5；SSE 约束 SQ-01~SQ-07；注册 6 次写；refresh 重放→吊销该设备全会话；删除 7 天冷静期 + 4 项校验 |
| `DATA_FLOW.md` | 442 行 / 18388 B | 数据分层、生命周期表、记忆 7 步流水线、提取 JSON Schema（**evidenceQuote 必须是原文子串**）、评分公式 `0.55*cosine+0.20*recency+0.15*confidence+0.10*reinforce`、ContextBuilder 14 区块预算表、CB-01~CB-07、规模预估（万用户首年 ≈260GB）+ 分区结论 |
| `DEPLOYMENT_ARCHITECTURE.md` | 381 行 / 14786 B | 单机 Compose 6 容器、15G 内存实际配比与 JVM 参数、Nginx SSE 三项必配、`.env` 清单 + 启动强校验、备份 RPO 24h/RTO 2h + 恢复 5 步、监控 7 项阈值、L-01~L-06 |
| `TECH_STACK_DECISION.md` | 210 行 / 11251 B | 三端选型与版本、不用 WebFlux 的理由、Lombok 禁 `@Data`、被否方案表 9 项、环境补齐计划 |
| `NON_FUNCTIONAL_DESIGN.md` | 328 行 / 15819 B | NFR 逐条落地、延迟预算（上下文 5 路并行 60ms vs 串行 150ms）、DB 策略、缓存表（不缓存正文）、连接池、幂等矩阵、优雅关闭、STRIDE + Prompt 注入防护、指标、容量、NF-01~NF-08 |
| `ARCHITECTURE_REVIEW.md` | 156 行 / 12247 B | 15 项交付物核对、Q1–Q20 自检、26 行一致性核对、**10 条自我批评**、6 个待决项、AD-01~AD-15 清单、给用户的 5 个关注点 |
| `STAGE2_ACCEPTANCE_REPORT.md` | — | 阶段 2 验收报告：15 项任务、文件清单、23 项真实验证、判定「有条件通过」 |

### 2.2 关键架构决策（D-019~D-034，详见 DECISION_LOG）

| 编号 | 决策 | 一句话理由 |
| --- | --- | --- |
| AD-01 | 单体 + api/worker 同镜像双 profile | 单人可维护，避免分布式事务 |
| AD-02 | `TenantContext` 放 `diewei-common` | 打断 `domain ↔ security` 循环依赖 |
| AD-03 | 模型调用只走 `ModelGateway` | 计量口径不能分叉 |
| AD-04 | 上下文只由 `ContextBuilder` 拼 | 换模型后行为不漂移 |
| AD-05 | Redis Stream + `async_job` 落库 | 至少一次 + 可观测 + 事务回滚不发幽灵消息 |
| AD-06 | 消息先落库再调模型 | 上游故障不丢用户输入 |
| AD-07 | SSE 而非 WebSocket | 单向流够用，穿透代理简单 |
| AD-08 | 额度预扣 + 结算 | 并发下不透支 |
| AD-09 | pgvector 与业务同库 | 一次查询做租户过滤 + 相似度 |
| AD-10 | 媒体只存对象存储 | 库不被大对象撑爆 |
| AD-11 | 不用 WebFlux（MVC + 虚拟线程） | MyBatis 阻塞式会污染事件循环 |
| AD-12 | 禁 Lombok `@Data` | 实体 `equals/hashCode` 是陷阱 |
| AD-13 | App 用 Riverpod | `AsyncValue` 天然对齐"每页 6 态" |
| AD-14 | 不引入 OTel | 15G 内存跑不下可观测栈 |
| AD-15 | 后台不做 SSR | 登录后内部工具，无 SEO |

### 2.3 本阶段真实执行过的验证

| 验证 | 方式 | 结果 |
| --- | --- | --- |
| Mermaid 图块提取 | Python 扫描 mermaid 围栏 | 33 个图块（5+6+2+20） |
| Mermaid 语法解析 | `mermaid.parse()` | OK 33/33 |
| **Mermaid 真渲染** | jsdom + mermaid `render()` → SVG | **RENDERED 33/33**，SVG 合计 1,210,156 字节 |
| 图结构有效性 | 统计 node/flowchart-link/messageText/actor | 异常 0 |
| 无错误产物 | 剔除 `<style>` 后查 `Syntax error`/`error-icon` | 0 命中 |
| 中文标签存活 | SVG 文本关键词断言 | 4 项断言全通过 |
| FR 覆盖 | 19 个 FR 分组逐一检查 | 19/19（首次缺 6 组，已补） |
| 冲突覆盖 | C1–C14 逐个检查 | 14/14（首次缺 C6，已补） |
| TBD 覆盖 | TBD-01~06 逐个检查 | 6/6（首次缺 TBD-03/04，已补） |
| **表清单覆盖** | 63 张表逐一检查 | **63/63**（首次 53/63，缺 10 张，已补 §14 归属索引） |
| 表格列数一致 | 解析 206 张表分隔行 | 0 不一致（首次 1 处，已修 `PROJECT_PROGRESS.md:41`） |
| 表格行合并 | 扫描 `\|\|` | 0 问题（首次 1 处，已修 `MVP_SCOPE.md`） |
| 代码围栏闭合 | 逐文件检查 | 全部闭合 |
| 标识符清点 | 正则统计 | R/AR 各 8 条、CB 7、I 5、SQ 7、NF 8、L 6、消费者 9 + 定时任务 6 |
| API 路径 | 正则 `/api/v1/...` | 39 条，前缀与 AGENTS §2 一致 |
| 环境复核 | `java -version` / `mvn -v` / `node -v` / `docker compose version` | JDK 21.0.13.1、Maven 3.9.9、Node v22.22.0、Compose v5.7.0 |
| 缺失项复核 | `which pnpm flutter psql redis-cli` | 四项仍缺失（阶段 5 前必须补 pnpm/flutter） |

### 2.4 本阶段主动发现并修复的真实缺陷

1. `ARCHITECTURE.md` **Maven 模块图依赖箭头方向写反**（原图 A→B 画成了"B 依赖 A"）→ 已改为 `A --> B` 表示 A 依赖 B。
2. `ARCHITECTURE.md` §12 冲突只覆盖 10/14（缺 C2/C4/C5/C6）→ 已补齐 14/14。
3. `ARCHITECTURE.md` §13 TBD 只挂接 4/6（缺 TBD-03/TBD-04）→ 已补齐 6/6。
4. **PRD 63 张表中 10 张从未被架构提及**（`billing_rule`、`credit_rule`、`subscription_plan`、`knowledge_space`、`role_permission`、`user_role`、`reminder`、`reminder_execution_log`、`system_config_history`、`channel_capability`）→ 新增 §14 表级归属索引，63/63。
5. `MVP_SCOPE.md` 一处表格行合并（Pro 支付行与 iOS 行粘连）→ 已拆开。
6. `PROJECT_PROGRESS.md:41` 表格列数 3≠4 → 已修。
7. `RISK_REGISTER.md` TBD 编号错位（R-EXT-02 误指 TBD-03/04、R-EXT-03 误指 TBD-05）→ 已按 PRD §10 真实映射改为 TBD-02 / TBD-04。

---

## 三、未完成 / 明确不做（当前阶段）

- 未写任何业务代码（**按流程要求**，阶段 1–5 不写代码，见 D-014）。
- 未创建 `diewei-server` / `diewei-app` / `diewei-admin-web`（阶段 5 起）。
- 未建数据库、未写 DDL、未写 OpenAPI（阶段 3 / 4）。
- **ArchUnit R-01~R-08 / AR-01~AR-08 目前只是规则文本，尚无任何代码被检查。**
- 200 并发 SSE、首 token P95 ≤ 3s、260GB 容量：**设计目标，非实测值**。
- iOS 真机包、推送、支付、邮件：环境无凭据，已降级并登记。
- 6 项待决（D-034）：`agent_draft` 介质、`quota_transaction`/`audit_log` 注销处理、记忆提取触发策略、平台模型清单与额度数值、向量维度与 halfvec、ASR/TTS 供应商。

---

## 四、下一步（阶段 3 计划）

进入阶段 3 后产出 `docs/03-database/` 与 `database/migrations/`：

1. `ER_DIAGRAM.md` — 按 10 个域分组的 ER 图（一张 63 表总图不可读）
2. `DATA_DICTIONARY.md` — 63 张表逐表字段/类型/约束/索引/枚举/软删/保留策略
3. `DDL.sql` — 可空库一次性执行（含扩展、schema、注释）
4. `INDEXES_AND_CONSTRAINTS.md` — 索引设计理由、复合索引列顺序论证、分区策略
5. `INIT_DATA.sql` — 角色、权限、Provider/Definition/Capability、系统配置、计费规则
6. `MIGRATION_PLAN.md` — Flyway 版本命名与 V1 基线
7. `VECTOR_DESIGN.md` — 维度、halfvec 取舍、HNSW 参数（关 TBD-05）
8. `STAGE3_ACCEPTANCE_REPORT.md` — 含空库真实执行日志

**出口**：宿主无 psql，须用 `docker exec` 起 `pgvector/pgvector:pg16` 容器真实执行 DDL；ER 图与表一致；索引与约束齐全；用户确认后才进阶段 4。

---

## 五、环境快照（阶段 2 实测）

| 项 | 值 |
| --- | --- |
| OS | Ubuntu 24.04.4 LTS（WSL2），20 核 / 15 GB 内存（可用 13G）/ 922 GB 可用 |
| 工作区 | `/home/wangchong/projects/diewei`（UNC：`\\wsl.localhost\Ubuntu-24.04\home\wangchong\projects\diewei`） |
| 属主 | wangchong:wangchong（root 属主问题已由 D-017 修复） |
| JDK | OpenJDK 21.0.13.1 |
| Maven | 3.9.9（/opt/apache-maven-3.9.9，`/usr/local/bin/mvn`） |
| Node / npm | v22.22.0 / 10.9.4 |
| Docker | 29.9.3，Compose v5.7.0；已有容器 aihub-mysql、aihub-redis |
| Git | 2.43.0，user.name=WangChong，user.email=17638357663@163.com |
| **缺失** | flutter、pnpm、psql、redis-cli；无 `unzip`；puppeteer Chromium 下载不完整 |
| 无 macOS/Xcode | 影响 iOS 交付范围（C11） |

### 5.1 阶段 2 遇到的环境坑（后续复用）

- `mmdc`（mermaid-cli）需要可用 Chromium：本机 puppeteer 下载超时、缓存里只有未解压且损坏的 zip、系统无 `unzip` → **不可用**；替代方案是 `jsdom + mermaid` 在 Node 里直接渲染到 SVG 字符串（需要给 `getBBox`/`getComputedTextLength`/`getScreenCTM` 打垫片）。
- PowerShell 调 WSL 时 `$`、反引号、`|` 会被 PowerShell 抢先解析 → 复杂脚本必须写成文件再 `bash -lc "python3 /tmp/x.py"`。
