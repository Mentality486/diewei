# 阶段 2 验收报告

| 项 | 内容 |
| --- | --- |
| 报告编号 | DW-RPT-P2 |
| 阶段 | 阶段 2 · 系统架构设计 |
| 状态 | 已完成，等待用户确认 |
| 判定 | **有条件通过**（条件见 §9，均为用户侧确认事项，无技术阻塞） |

---

## 1. 阶段名称与目标

**阶段 2：系统架构设计**

目标：把阶段 1 的 127 条功能需求、126 条验收标准、14 条冲突裁决，转化为可据以编码的架构设计——模块划分与依赖方向、数据流与上下文构建算法、关键时序、部署拓扑、技术选型理由、非功能指标落地方式。

**本阶段不写任何业务代码**（依据 D-014）。仓库中仍无 `diewei-server` / `diewei-app` / `diewei-admin-web`，这是流程要求，不是遗漏。

**出口条件**（ACCEPTANCE_CRITERIA §1）：架构文档含 Mermaid 图、选型有理由、用户确认 → 未达成则不得建表。

---

## 2. 计划任务（总控提示词第十一章要求的架构产出）

| # | 任务 | 落点 | 结果 |
| --- | --- | --- | --- |
| 1 | 总体架构图 | ARCHITECTURE §2 系统上下文图、§3 分层图 | ✅ 2 图 |
| 2 | 技术架构 | ARCHITECTURE §3、§5；TECH_STACK_DECISION 全篇 | ✅ |
| 3 | 模块划分（前后端） | ARCHITECTURE §4（9 个 Maven 模块）、§6（8 个限界上下文） | ✅ |
| 4 | 后端模块职责 | MODULE_DESIGN §2–§10 | ✅ 含真实签名与错误码分段 |
| 5 | 数据流 | DATA_FLOW §1–§12 | ✅ 6 图 |
| 6 | 请求流 | SEQUENCE_DIAGRAMS §1–§14 | ✅ 20 图 |
| 7 | 上下文构建流程 | DATA_FLOW §5（预算算法 + CB-01~CB-07 不变量） | ✅ |
| 8 | 记忆处理流程 | DATA_FLOW §4（7 步流水线）；SEQUENCE §4、§5 | ✅ |
| 9 | 模型调用流程 | MODULE_DESIGN §5；SEQUENCE §3、§6、§7 | ✅ 含重试/熔断/降级 |
| 10 | 异步任务架构 | MODULE_DESIGN §9（9 个消费者 + 6 个定时任务） | ✅ |
| 11 | 鉴权与租户隔离 | MODULE_DESIGN §4；ARCHITECTURE §4.1 | ✅ 含过滤器链顺序 |
| 12 | 部署架构 | DEPLOYMENT_ARCHITECTURE §1–§10 | ✅ 含 15G 内存实际配比 |
| 13 | 技术选型理由 | TECH_STACK_DECISION §2–§5（含被否方案与被否理由） | ✅ |
| 14 | 非功能设计 | NON_FUNCTIONAL_DESIGN §1–§10 | ✅ 含 8 个已知缺口 |
| 15 | 风险与待验证 | ARCHITECTURE §13（TBD-01~06 逐条挂接） | ✅ 6/6 |

---

## 3. 真实文件清单（全部经 `wc -l` / `wc -c` 核实）

### 3.1 `docs/02-architecture/`（阶段 2 交付物，8 份）

| 文件 | 行数 | 字节 | 核心内容 |
| --- | --- | --- | --- |
| `ARCHITECTURE.md` | 430 | 24033 | 架构目标 G1–G7 + 硬约束；系统上下文图；分层图 + ArchUnit R-01~R-08；Maven 9 模块依赖表；**§4.1 论证 TenantContext 放 common 以打断 domain↔security 循环**；运行时视图（虚拟线程 / 200 SSE）；8 个限界上下文；AD-01~AD-10 含被否方案；失败降级表 + fail-closed；可演进性；质量属性↔AC 映射；8 项明确不做；**§12 C1–C14 逐条落地（14/14）**；**§13 TBD-01~06 逐条挂接（6/6）**；**§14 表级归属索引（63 张表 → 10 个域，逐条对齐 PRD §6）** |
| `MODULE_DESIGN.md` | 589 | 26172 | 逐模块契约：`ApiResponse<T>` / `CursorPage<T>` / `TenantContext` / `TenantPrincipal` 真实签名；ErrorCode 10 个分段（通用 1xxx / 认证 11xx / … / 后台 20xx）；`MessageStateMachine.ALLOWED`；`seq` 分配用 `SELECT … FOR UPDATE`；`MemoryDomainService.applyAutoUpdate` 在 locked 时返回建议；`QuotaLedgerService` reserve/settle/release/reconcile；security 过滤器链顺序；双密钥 audience 隔离；gateway 3 个适配器 + 重试 2 次 + 熔断 5 次/60s + 信号量 50；ContextBuilder 预算算法与裁剪顺序；6 个领域事件用 `@TransactionalEventListener(AFTER_COMMIT)`；9 个消费者（并发/超时/重试）；6 个定时任务；ArchUnit AR-01~AR-08 |
| `SEQUENCE_DIAGRAMS.md` | 900 | 35930 | F-01~F-13 实现级时序 + 后台 Agent 列表 = **20 个 Mermaid 图**；不变量 I-1~I-5；SSE 约束 SQ-01~SQ-07；注册事务 6 次写；refresh 重放→吊销该设备全部会话；账号删除 7 天冷静期 + 分步事务 + 删完 4 项校验 |
| `DATA_FLOW.md` | 442 | 18388 | 数据分层（原始层可删 / 派生层长期）；生命周期表；记忆 7 步流水线 + 提取 JSON Schema（**evidenceQuote 必须是原文子串否则丢弃**）；评分公式 `0.55*cosine + 0.20*recency + 0.15*confidence + 0.10*reinforce`；ContextBuilder 14 区块预算表；CB-01~CB-07 不变量；规模预估（1 万用户首年 消息 3 亿 / 向量 2000 万 ≈ 120GB / 合计 ≈260GB）+ 4 条分区结论 |
| `DEPLOYMENT_ARCHITECTURE.md` | 381 | 14786 | 单机 Compose 6 容器；**15G 内存实际配比与 JVM 参数**；Nginx SSE 必须 `proxy_buffering off` + `gzip off` + `proxy_read_timeout 600s`；`.env` 清单 + 启动强校验；备份 RPO 24h / RTO 2h + 恢复 5 步；监控 7 项阈值；已知限制 L-01~L-06 |
| `TECH_STACK_DECISION.md` | 210 | 11251 | 后端/App/后台三端选型与版本；**§2.4 不用 WebFlux 的理由**；§2.3 Lombok 禁 `@Data`；§5 被否方案表（JPA / NestJS / MongoDB / 独立向量库 / ES / RabbitMQ / Bloc / GraphQL 等）；§8 环境补齐计划 |
| `NON_FUNCTIONAL_DESIGN.md` | 328 | 15819 | NFR 逐条落地表；延迟预算（首 token 关键：上下文 **5 路 CompletableFuture 并行** 60ms vs 串行 150ms）；DB 策略（禁 offset 深分页）；缓存表（**不缓存正文类数据**）；连接池；幂等矩阵；优雅关闭；STRIDE 威胁表；**Prompt 注入防护：用户内容永不进 system 区块**；日志与指标；容量；NF-01~NF-08 已知缺口 |
| `ARCHITECTURE_REVIEW.md` | 156 | 12247 | 15 项交付物核对；**Q1–Q20 架构自检问答**；阶段 1 一致性核对（26 行）；**10 条自我批评**；**6 个挂起待决项**；AD-01~AD-15 清单；给用户的 5 个关注点 |
| **合计** | **3436** | **158626** | — |

### 3.2 同步更新的既有文档

| 文件 | 变更 |
| --- | --- |
| `docs/DECISION_LOG.md` | 追加 D-019~D-033（AD-01~AD-15 逐条）+ D-034（6 项挂起，不编造） |
| `docs/TODO.md` | 阶段 2 任务全勾选；新增"Mermaid 渲染校验 / 验收报告 / 用户确认"三项；新增 6 条挂起待决 |
| `docs/01-product/RISK_REGISTER.md` | 修正 TBD 编号错位（R-EXT-02→TBD-02，R-EXT-03→TBD-04） |
| `docs/01-product/MVP_SCOPE.md` | 修正一处表格行合并 |
| `docs/PROJECT_PROGRESS.md` | 修正一处表格列数 |
| `docs/02-architecture/ARCHITECTURE.md` | 修正 Maven 模块图依赖箭头方向（原图方向与实际依赖相反） |

---

## 4. 实际测试与验证结果

与阶段 1 不同，本阶段有可执行验证项：**33 个 Mermaid 图全部做了真实渲染验证**（不是"看起来没问题"）。

### 4.1 环境准备（真实执行）

| # | 动作 | 命令 | 结果 |
| --- | --- | --- | --- |
| E-01 | 探测 npm registry | `npm view mermaid version` | `12.4.1`（可访问） |
| E-02 | 安装渲染工具 | `npm i @mermaid-js/mermaid-cli` | 首次因 puppeteer 下载 Chromium 超时（`SIGTERM`）；改用 `PUPPETEER_SKIP_DOWNLOAD=true` 后 **192 包 15s 安装成功** |
| E-03 | 补充解析依赖 | `npm i jsdom mermaid` | 40 包成功 |
| E-04 | Chromium 可执行文件 | 检查 `~/.cache/puppeteer` | 只有未解压的 zip，且 `unzip` 命令不存在；**放弃浏览器渲染路线** |

**因缺少可用的 Chromium 与 `unzip`，改用 `jsdom` + mermaid 库做真实渲染（render 到 SVG 字符串）**，并补 SVG 布局所需的 `getBBox` 等垫片。这是"真渲染"，不是"语法检查"——渲染失败会抛错。

### 4.2 Mermaid 验证结果（真实执行）

| # | 验证项 | 方式 | 实测结果 |
| --- | --- | --- | --- |
| V-01 | 图块提取 | Python 扫描 `docs/02-architecture/*.md` 的 ```` ```mermaid ```` 围栏 | **33 个图块**（ARCHITECTURE 5 / DATA_FLOW 6 / DEPLOYMENT_ARCHITECTURE 2 / SEQUENCE_DIAGRAMS 20） |
| V-02 | 语法解析 | `mermaid.parse()` 逐块 | **OK 33/33** |
| V-03 | 完整渲染 | `mermaid.render()` 逐块输出 SVG | **RENDERED 33/33**，SVG 合计 1,210,156 字节 |
| V-04 | 结构有效性 | 逐 SVG 统计 node / flowchart-link / messageText / actor | 全部符合图类型（流程图为 nodes≥8 且 links≥7；时序图 messageText≥6 且 actor≥12），**异常 0** |
| V-05 | 无语法错误产物 | 剔除 `<style>` 后检查 `Syntax error` / `error-icon` | **0 个文件命中** |
| V-06 | 中文与标签存活 | 抽取 SVG 文本做关键词断言 | `ARCHITECTURE_01` 含 Flutter/Nginx ✅；`ARCHITECTURE_02` 含 ContextBuilder ✅；`DATA_FLOW_01` 含 ContextBuilder ✅；`DEPLOYMENT_ARCHITECTURE_01` 含 postgres ✅；渲染文本可读（如"外部依赖（第三方） DIEWEI 平台（自建，Docker Compose） 客户端层 …"） |

### 4.3 文档一致性验证（真实执行，脚本化）

| # | 验证项 | 方式 | 实测结果 |
| --- | --- | --- | --- |
| V-07 | PRD FR 总数复核 | 正则抽取 `docs/01-product/PRD.md` | **127**（与阶段 1 报告一致） |
| V-08 | 架构是否覆盖全部 FR 分组 | 19 个 FR 分组逐一检查 | **19/19 全覆盖**，无遗漏分组 |
| V-09 | 冲突 C1–C14 覆盖 | 逐个 `\bC1\b`…`\bC14\b` | **14/14**，无遗漏（修正前缺 C2/C4/C5/C6，已补） |
| V-10 | TBD-01~06 覆盖 | 逐个检查 | **6/6**，无遗漏（修正前缺 TBD-03/TBD-04，已补） |
| V-11 | **PRD 表清单 63 张是否都被架构引用** | 63 个表名逐一检查 | 修正前 **53/63**，缺 10 张（`billing_rule`、`credit_rule`、`subscription_plan`、`knowledge_space`、`role_permission`、`user_role`、`reminder`、`reminder_execution_log`、`system_config_history`、`channel_capability`）；**补 `ARCHITECTURE §14` 表级归属索引后 63/63** |
| V-12 | 表归属张数自洽 | 10+5+6+8+4+6+6+3+7+8 | **= 63**，与 PRD §6 逐条对齐 |
| V-13 | Markdown 表格列数一致性 | 脚本解析 206 张表的 `\|` 计数 | 修正 `docs/PROJECT_PROGRESS.md:41` 后 **0 个不一致** |
| V-14 | 表格行合并检测 | 逐行检查 `\|\|` | 修正 `docs/01-product/MVP_SCOPE.md` 后 **0 个** |
| V-15 | 代码围栏闭合 | 逐文件检查 | **全部闭合**，无未闭合 |
| V-16 | AD 决策条数 | 统计 `\| AD-` 行 | ARCHITECTURE **10 行**（AD-01~AD-10）+ REVIEW **15 行**（AD-01~AD-15 清单）= 一致（REVIEW 含 AD-11~AD-15 的补充项） |
| V-17 | ArchUnit 规则编号 | 抽取 `R-0x` / `AR-0x` | R-01~R-08、AR-01~AR-08，**各 8 条** |
| V-18 | 不变量编号 | 抽取 `CB-0x` / `I-x` / `SQ-0x` | CB-01~CB-07、I-1~I-5、SQ-01~SQ-07 |
| V-19 | 已知缺口编号 | 抽取 `NF-0x` / `L-0x` | NF-01~NF-08、L-01~L-06 |
| V-20 | 消费者与定时任务 | 统计 `Consumer` / `Job` | 11 处 Consumer 提及（9 个消费者 + 2 处说明）；6 个定时任务 |
| V-21 | API 路径抽取 | 正则 `/api/v1/...` | **39 条**路径，格式与 AGENTS §2 的 `/api/v1` 前缀一致 |
| V-22 | 环境快照复核 | `java -version` / `mvn -v` / `node -v` / `docker compose version` | JDK 21.0.13.1、Maven 3.9.9（/opt/apache-maven-3.9.9）、Node v22.22.0、Compose v5.7.0、Docker 29.9.3、Ubuntu 24.04.4 LTS、20 核 / 15G（可用 13G）/ 922G 可用 |
| V-23 | 缺失项复核 | `which pnpm flutter psql redis-cli` | **四项仍缺失**（未因阶段 2 引入新依赖要求；仍为阶段 3/5 阻塞） |

### 4.4 未验证项（如实声明）

| 项 | 为什么未验证 | 影响 |
| --- | --- | --- |
| 无 `mvn` 编译 | 阶段 2 不产出 Java 代码 | ArchUnit R-01~R-08 / AR-01~AR-08 只是规则文本，**尚未有任何代码被检查** |
| 无任何单元测试 | 同上 | ContextBuilder 的 CB-01~CB-07 不变量是设计约束，**未被执行验证** |
| 无压测 | 无服务可压 | "200 并发 SSE""首 token P95 ≤ 3s" 均为**设计目标，非实测值** |
| 无 pgvector 实测 | 阶段 3 才建库 | HNSW 参数与召回率全是待验证（TBD-05） |
| 无真实 Provider 调用 | 无 API Key | 三家适配器只是设计，**未验证任何真实上游差异**（TBD-01） |

**明确声明**：本报告不出现"编译通过""测试通过""压测达标"这类表述，因为没有依据。

---

## 5. 需求覆盖核对

| 原始需求章节 | 架构承接 | 状态 |
| --- | --- | --- |
| 2.1 用户系统 | MODULE_DESIGN §4 认证域 + SEQUENCE §1 | 覆盖 |
| 2.2 Agent 系统 | MODULE_DESIGN §3.2 + SEQUENCE §2 | 覆盖 |
| 2.3 对话系统 | MODULE_DESIGN §3.2.1 + SEQUENCE §3 | 覆盖（含 seq 分配与状态机） |
| 2.4 记忆系统 | DATA_FLOW §4 + SEQUENCE §4/§5 | 覆盖（12 条记忆规则逐条落设计） |
| 2.5 成长档案 | ARCHITECTURE §12 C6 + 表归属索引 Agent 域 | 覆盖（**数据模型无等级/经验字段**） |
| 2.6 知识库 | DATA_FLOW §6 + SEQUENCE §8 + 知识域 4 表 | 覆盖 |
| 2.7 多模型 | MODULE_DESIGN §5 + SEQUENCE §6/§7 | 覆盖（能力表驱动 + 3 适配器） |
| 2.8 Context Builder | DATA_FLOW §5（14 区块 + 预算 + 7 不变量） | 覆盖 |
| 2.9 多模态 | DATA_FLOW §7 + SEQUENCE §9/§10 | 覆盖（TTS 异步状态机见 C4） |
| 2.10 多端与设备 | DATA_FLOW §3.2 + SEQUENCE §12 | 覆盖（推送降级见 C3） |
| 2.11 商业化 | MODULE_DESIGN §3.2.3 + SEQUENCE §11 | 覆盖（预扣结算 + fail-closed） |
| 4.2 后台功能 | MODULE_DESIGN §8 + SEQUENCE §12/§14 | 覆盖（AR-07 禁正文 DTO） |
| 5 技术架构 | ARCHITECTURE + TECH_STACK_DECISION 全篇 | 覆盖 |
| 6 数据库要求 | **ARCHITECTURE §14 表级归属 63/63** + DATA_FLOW §11 分区要求 | 覆盖到"归属与约束"层级；**DDL 属阶段 3**（按流程不提前） |
| 7 API 要求 | MODULE_DESIGN 错误码 + 39 条路径 | 覆盖到"契约与错误码"层级；**OpenAPI 属阶段 4** |
| 8 工程结构 | ARCHITECTURE §4 的 9 模块 + 依赖表 | 覆盖到"模块图"层级；**pom 与骨架属阶段 5** |
| 10 安全要求 | NON_FUNCTIONAL_DESIGN §4 STRIDE + 6 条红线落地 | 覆盖 |
| 11 质量规则 | ARCHITECTURE §4 ArchUnit R-01~R-08 | 覆盖（规则文本） |

---

## 6. 关键架构决策摘要（详见 `DECISION_LOG.md` D-019~D-034）

| 编号 | 决策 | 为什么（一句话） | 被否方案 |
| --- | --- | --- | --- |
| AD-01 | 单体 + api/worker 同镜像双 profile | 单人可维护，避免分布式事务 | 微服务 |
| AD-02 | `TenantContext` 放 `diewei-common` | 打断 `domain ↔ security` 循环依赖 | 放 security（成环）/ 参数传（可伪造） |
| AD-03 | 模型调用只走 `ModelGateway` | 计量口径不能分叉 | 各业务直连 SDK |
| AD-04 | 上下文只由 `ContextBuilder` 拼 | 换模型后行为不漂移 | 各 service 自拼 |
| AD-05 | Redis Stream + `async_job` 落库 | 至少一次 + 可观测 + 事务回滚不发幽灵消息 | RabbitMQ / 内存队列 |
| AD-06 | 消息先落库再调模型 | 上游故障不丢用户输入 | 先调后落 |
| AD-07 | SSE 而非 WebSocket | 单向流够用，穿透代理简单 | WebSocket |
| AD-08 | 额度预扣 + 结算 | 并发下不透支 | 事后扣 |
| AD-09 | pgvector 与业务同库 | 一次查询做租户过滤 + 相似度 | 独立向量库 |
| AD-10 | 媒体只存对象存储 | 库不被大对象撑爆 | 存 BLOB |
| AD-11 | 不用 WebFlux（MVC + 虚拟线程） | MyBatis 阻塞式会污染事件循环 | WebFlux |
| AD-12 | 禁 Lombok `@Data` | 实体 `equals/hashCode` 是陷阱 | 全量 Lombok |
| AD-13 | App 用 Riverpod | `AsyncValue` 天然对齐"每页 6 态" | Bloc / Provider |
| AD-14 | 不引入 OTel | 15G 内存跑不下可观测栈 | OTel Stack |
| AD-15 | 后台不做 SSR | 登录后内部工具，无 SEO | Nuxt |

---

## 7. 未完成事项（如实列出）

| # | 事项 | 原因 | 何时处理 |
| --- | --- | --- | --- |
| 1 | 未写任何 Java / Dart / TS 代码 | 流程要求，阶段 5 起 | 阶段 5 |
| 2 | 未建数据库、未写 DDL | 流程要求，阶段 3 | 阶段 3 |
| 3 | 未产出 OpenAPI | 流程要求，阶段 4 | 阶段 4 |
| 4 | ArchUnit 规则未被任何代码执行 | 无代码 | 阶段 5 落地时 |
| 5 | 6 项待决事项未定（D-034） | 需数据或用户输入，**不编造** | 见下条 |
| 6 | Flutter / pnpm / psql / redis-cli 仍缺失 | 未安装 | 阶段 3 前装 psql（或用 `docker exec`），阶段 5 前装 pnpm + Flutter |

---

## 8. 风险清单（本阶段新增/变化）

| 风险 | 变化 | 说明 |
| --- | --- | --- |
| R-ARC-03（虚拟线程下 TenantContext 可靠性） | **风险升高** | 架构选择强依赖 `TransmittableThreadLocal` + 虚拟线程，这个组合**未经验证**，阶段 6 必须实测；若不稳需改为显式传参 |
| R-ARC-05（向量检索质量） | 维持 | 评分权重 0.55/0.20/0.15/0.10 是经验初始值，需真实数据调参 |
| R-ARC-06（Redis Stream 积压） | 维持 | 单 Redis 同时承担缓存/限流/队列，故障面大 |
| R-DLV-02（单机内存吃紧） | **风险升高** | 6 容器实际配比已算到 5.5G 余量，**没有为 pgvector HNSW 建索引时的内存峰值留够空间** |
| R-EXT-02（ASR/TTS 未定） | 维持 | TBD-02，阶段 6 第八批前必须选定 |
| 新：无灰度发布 | 新增 NF-08 | 只有"健康检查失败回滚"，无流量灰度 |
| 新：表归属 63 张但 DDL 未写 | 新增 | 归属已明确，但字段级设计可能在阶段 3 暴露新问题（如 `message_part` 的分片策略） |

完整 35 条见 `docs/01-product/RISK_REGISTER.md`；本阶段新增项将在阶段 3 前回写。

---

## 9. 质量评估与判定

### 9.1 逐项自查（对应 ACCEPTANCE_CRITERIA §1 阶段 2 关卡）

| 自查项 | 判据 | 结论 |
| --- | --- | --- |
| AC-P2-01 架构文档含 Mermaid 图 | 33 个图块 | ✅ |
| AC-P2-02 Mermaid 可渲染 | 真渲染 33/33 + 结构校验 0 异常 | ✅ |
| AC-P2-03 选型有理由 | TECH_STACK_DECISION §2–§5，含 9 项被否方案 | ✅ |
| AC-P2-04 模块划分明确 | 9 个 Maven 模块 + 依赖允许/禁止表 + 8 个限界上下文 | ✅ |
| AC-P2-05 关键流程有时序 | F-01~F-13 全覆盖，20 图 | ✅ |
| AC-P2-06 数据流清晰 | DATA_FLOW 全篇 + 63 表归属索引 | ✅ |
| AC-P2-07 部署可落地 | Compose + 内存配比 + 备份恢复 + 监控阈值 | ✅ |
| AC-P2-08 非功能有指标 | NFR 逐条落地 + 延迟预算 + 容量估算 | ✅ |
| AC-P2-09 与阶段 1 一致 | C1–C14 全覆盖、TBD-01~06 全覆盖、FR 分组 19/19、表 63/63 | ✅ |
| AC-P2-10 已知缺口如实声明 | NF-01~NF-08 + L-01~L-06 + §4.4 未验证项 | ✅ |
| AC-P2-11 决策入日志 | D-019~D-034 | ✅ |
| AC-P2-12 用户确认 | — | ⏳ **待用户确认** |

### 9.2 判定

**有条件通过。**

- 架构交付物齐备，且经过真实渲染与脚本化一致性验证，不是"写完就说完成"。
- 条件为三项用户侧事项：
  1. 确认 §9.3 的三个"需拍板"问题的处理方式；
  2. 确认 D-034 挂起的 6 项可以延后（而非现在必须给出）；
  3. 书面确认进入阶段 3。

### 9.3 需要用户拍板的三件事（其余可延后）

| # | 问题 | 现状 | 不给答案的后果 |
| --- | --- | --- | --- |
| 1 | `quota_transaction` / `audit_log` 注销后：**脱敏保留**还是**删除**？ | 架构倾向"脱敏保留 + `actor_id_hash`"（财务与合规可追溯） | 阶段 3 建表时字段设计要定稿，届时会再问一次 |
| 2 | 平台模型清单与初始额度数值 | 完全空白 | 阶段 3 初始化数据无法填；阶段 6 计费批次阻塞 |
| 3 | 记忆提取触发策略：每条消息都提 or 阈值触发 | 架构写"可配置，默认每条消息" | 默认值会影响成本估算，可阶段 6 再调 |

### 9.4 诚实声明

1. 本阶段的工作是**设计**，不是实现。文中所有"必须""禁止"是给阶段 6 的约束，**目前没有任何一行代码在遵守它们**。
2. 33 个图是真渲染验证的，但渲染在 jsdom 里完成（无布局引擎，用了 bbox 垫片），因此**验证的是"图能解析并成功生成 SVG"，不是"布局美观、无重叠"**。视觉效果需在支持 Mermaid 的编辑器/IDE 中人工看一遍。
3. 文中数字（15G 内存配比、200 并发、3 亿消息、260GB）均为**估算或设计目标**，无一为实测值。
4. `ARCHITECTURE_REVIEW.md §4` 的 10 条自我批评是真实缺陷，不是谦虚修辞——特别是第 1、2、3、6 条会在阶段 6/7 变成实际返工风险。

---

## 10. 下一阶段计划（阶段 3：数据库设计）

进入阶段 3 后产出 `docs/03-database/` 与 `database/migrations/`：

| # | 文件 | 内容 |
| --- | --- | --- |
| 1 | `ER_DIAGRAM.md` | 全库 ER 图（Mermaid，按 10 个域分组出图，避免一张图 63 表不可读） |
| 2 | `DATA_DICTIONARY.md` | 63 张表逐表：用途、字段名、类型、NULL、默认值、主键/外键/唯一约束、索引、枚举、软删除、保留策略 |
| 3 | `DDL.sql` | 可空库一次性执行的建表脚本（含扩展、schema、注释） |
| 4 | `INDEXES_AND_CONSTRAINTS.md` | 索引设计理由（含复合索引的列顺序论证）、分区策略 |
| 5 | `INIT_DATA.sql` | 角色、权限、模型 Provider/Definition/Capability、系统配置、计费规则初始数据 |
| 6 | `MIGRATION_PLAN.md` | Flyway 版本命名、V1 基线、后续迁移约定 |
| 7 | `VECTOR_DESIGN.md` | 向量维度、`halfvec` 取舍、HNSW 参数、分区与清理（关 TBD-05） |
| 8 | `STAGE3_ACCEPTANCE_REPORT.md` | 验收报告（含**空库真实执行 DDL 的日志**） |

**阶段 3 出口**：DDL 在空库一次性执行成功（用 `docker exec` 起 pgvector 容器验证，因为宿主无 psql）；ER 图与表一致；索引与约束齐全。

**阶段 3 必须先解决的环境问题**：起一个 `pgvector/pgvector:pg16` 容器用于 DDL 试跑（宿主无 psql，且阶段 3 的验证要求是"真实执行"，不能用伪执行代替）。

---

## 附：本报告可信度声明

- 所有行数、字节数来自 `wc -l` / `wc -c`，非估计。
- 所有"Mermaid 渲染 33/33"来自实际执行 `node render.cjs`，日志为 `RENDERED 33/33`。
- 所有"覆盖率"数字来自 `python3 trace_check.py` 的实测输出，其中 V-11 修正前为 53/63，是本报告主动发现并修复的真实缺陷。
- 未验证项集中列在 §4.4，未在正文任何位置以完成态描述。
