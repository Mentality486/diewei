# DIEWEI 系统架构设计

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-ARCH-001 |
| 版本 | v1.0 |
| 状态 | 阶段 2 交付物 · 待用户审核 |
| 上游 | [PRD.md](../01-product/PRD.md)、[MVP_SCOPE.md](../01-product/MVP_SCOPE.md)、[AGENTS.md](../../AGENTS.md) |
| 关联 | [MODULE_DESIGN.md](MODULE_DESIGN.md)、[SEQUENCE_DIAGRAMS.md](SEQUENCE_DIAGRAMS.md)、[DATA_FLOW.md](DATA_FLOW.md)、[DEPLOYMENT_ARCHITECTURE.md](DEPLOYMENT_ARCHITECTURE.md)、[TECH_STACK_DECISION.md](TECH_STACK_DECISION.md)、[NON_FUNCTIONAL_DESIGN.md](NON_FUNCTIONAL_DESIGN.md) |

---

## 1. 架构目标与约束

### 1.1 目标（按优先级排序）

| # | 目标 | 可验证判据 |
| --- | --- | --- |
| G1 | **租户隔离不可绕过** | `tenant_id` 只从 `TenantContext` 取；任何 Controller/Application 层方法签名中不出现 `tenantId` 入参（用 ArchUnit 规则强制） |
| G2 | **上下文构建单入口** | 全仓只有 `ContextBuilder` 一处拼接 system prompt（ArchUnit：禁止 `domain/application` 之外引用 `PromptAssembler`） |
| G3 | **模型调用单出口** | 只有 `ModelGateway` 能发起对上游 Provider 的 HTTP 调用（ArchUnit：`gateway` 模块之外禁止依赖 WebClient） |
| G4 | **异步任务可观测可重试** | 每个异步任务在 `async_job` 有记录、在 `job_execution_log` 有执行轨迹、失败可经后台重试且业务幂等 |
| G5 | **聊天数据永不因上游故障丢失** | 上游失败时消息状态为 `FAILED` 且原文在库（AC-CONV-06） |
| G6 | **模块边界可机械检查** | Maven 模块依赖单向；ArchUnit 在 CI 中阻断反向依赖 |
| G7 | **单人可维护** | 模块数 ≤ 9；无服务发现、无分布式事务、无消息中间件（D-006、D-007） |

### 1.2 硬约束

- **Modular Monolith**，不拆微服务（D-006）。
- **Java 21 + Spring Boot 3.x**（D-005 / C10）。
- **PostgreSQL 16 + pgvector 为唯一向量存储**（D-008）。
- **Redis 同时承担缓存、限流、异步队列（Stream）**（D-007）。
- **无工具执行能力**：进程内不存在 Shell/ProcessBuilder/SSH/Docker Socket 的调用路径（AC-SEC-04 静态扫描）。
- 第一阶段只有两个客户端：Flutter App、Vue 管理后台。无 Web 聊天端（D-002）。

---

## 2. 系统上下文

```mermaid
graph TB
    subgraph Clients["客户端层"]
        APP["Flutter App<br/>Android / iOS<br/>端用户使用"]
        ADM["Vue3 管理后台<br/>运营与管理员使用"]
    end

    subgraph Platform["DIEWEI 平台（自建，Docker Compose）"]
        NGX["Nginx<br/>TLS 终止 / 静态资源 / 反向代理"]
        API["diewei-api<br/>/api/v1/**<br/>含 /api/v1/admin/**"]
        WORKER["diewei-worker<br/>Redis Stream 消费者<br/>定时任务"]
        DB[("PostgreSQL 16<br/>+ pgvector")]
        RDS[("Redis 7<br/>缓存 / 限流 / Stream")]
        S3[("MinIO<br/>S3 兼容对象存储")]
    end

    subgraph External["外部依赖（第三方）"]
        LLM["模型 Provider<br/>OpenAI 兼容 / Anthropic / 国内"]
        ASR["ASR 服务<br/>（TBD-02）"]
        TTS["TTS 服务<br/>（TBD-02）"]
        SMTP["SMTP 邮件<br/>（TBD-06）"]
    end

    APP -->|HTTPS / SSE| NGX
    ADM -->|HTTPS| NGX
    NGX --> API
    API --> DB
    API --> RDS
    API --> S3
    API -->|签名 URL 下发| APP
    WORKER --> DB
    WORKER --> RDS
    WORKER --> S3
    API -->|Model Gateway| LLM
    WORKER -->|ASR / TTS| ASR
    WORKER -->|ASR / TTS| TTS
    API --> SMTP
```

**说明**

- `api` 与 `worker` 是**同一个可执行 jar 的两种启动 profile**（`--spring.profiles.active=api` / `worker`），镜像同一份，便于部署与版本一致；也允许单进程同时启用两者（开发态）。
- 外部 Provider 调用只出现在 `diewei-gateway` 与 `diewei-worker` 的媒体适配器里，业务模块不得直连。
- App 不直连对象存储：上传走 API 换取预签名 PUT，下载走 API 签发 GET，避免桶公开（AC-MM-06）。

---

## 3. 分层架构

```mermaid
graph TB
    subgraph L1["接入层"]
        C1["REST Controller<br/>diewei-api"]
        C2["SSE Controller<br/>流式输出"]
        C3["Admin Controller<br/>diewei-admin"]
        C4["Stream Consumer<br/>diewei-worker"]
    end

    subgraph L2["应用层"]
        A1["Application Service<br/>用例编排 / 事务边界"]
        A2["ContextBuilder<br/>上下文构建与预算裁剪"]
        A3["ModelGateway<br/>路由/重试/熔断/计量"]
    end

    subgraph L3["领域层"]
        D1["Domain Service<br/>记忆/人格/额度/会话状态机"]
        D2["Entity / ValueObject"]
        D3["Mapper（MyBatis-Plus）"]
    end

    subgraph L4["基础设施层"]
        I1["PostgreSQL + pgvector"]
        I2["Redis"]
        I3["MinIO"]
        I4["Provider Adapters"]
    end

    C1 --> A1
    C2 --> A1
    C3 --> A1
    C4 --> A1
    A1 --> A2
    A1 --> A3
    A1 --> D1
    A2 --> D1
    A3 --> I4
    D1 --> D2
    D1 --> D3
    D3 --> I1
    D3 --> I2
    A1 --> I3
```

**分层纪律（ArchUnit 强制）**

| 规则 | 说明 |
| --- | --- |
| R-01 | `controller` 不得依赖 `mapper`；只能依赖 `application` |
| R-02 | `application` 不得依赖 `controller` 的 DTO；请求/响应 DTO 属于接入层 |
| R-03 | `domain` 不得依赖 `application`、`controller`、`gateway` |
| R-04 | 实体（Entity）不得出现在 Controller 方法签名中 |
| R-05 | 除 `application` 外，任何模块不得直接调用 `ModelGateway` |
| R-06 | 除 `ContextBuilder` 外，任何类不得组装 system prompt 字符串 |
| R-07 | 跨模块只能调用对方的 `*ApplicationService` 接口或订阅领域事件，禁止跨模块 Mapper |

---

## 4. Maven 模块划分与依赖方向

```mermaid
graph LR
    COMMON["diewei-common<br/>基础类型/错误码/工具/租户上下文"]
    DOMAIN["diewei-domain<br/>实体/Mapper/领域服务"]
    SEC["diewei-security<br/>认证/鉴权/RBAC/审计切面"]
    GW["diewei-gateway<br/>模型网关/Provider 适配器"]
    APP["diewei-application<br/>用例编排/ContextBuilder"]
    API["diewei-api<br/>端用户 REST + SSE"]
    ADMIN["diewei-admin<br/>管理端 REST"]
    WORKER["diewei-worker<br/>Stream 消费者/定时任务"]
    BOOT["diewei-boot<br/>启动模块/装配"]

    DOMAIN --> COMMON
    SEC --> COMMON
    SEC --> DOMAIN
    GW --> COMMON
    APP --> DOMAIN
    APP --> SEC
    APP --> GW
    API --> APP
    ADMIN --> APP
    WORKER --> APP
    BOOT --> API
    BOOT --> ADMIN
    BOOT --> WORKER
```

> 箭头方向为「A --> B = A 依赖 B」（编译期）。`diewei-boot` 只做装配，不承载业务。

| 模块 | 职责 | 允许依赖 | 禁止依赖 |
| --- | --- | --- | --- |
| `diewei-common` | `ApiResponse`、`ErrorCode`、`BizException`、`TenantContext`、`RequestContext`、脱敏工具、时间工具、分页模型、JSON 配置 | 仅第三方库 | 任何 `diewei-*` 模块 |
| `diewei-domain` | 所有实体与 Mapper、领域服务（会话状态机、记忆状态机、额度账本、人格版本）、仓储接口 | `common` | `security`、`application`、`api` |
| `diewei-security` | JWT 签发校验、`SecurityFilterChain`、RBAC、`@RequirePermission`、审计切面、密码编码、限流切入 | `common`、`domain`（只读用户/角色 Mapper） | `application`、`api` |
| `diewei-gateway` | Provider 适配器、流式解析、重试/熔断、usage 归一化、Key 解密调用 | `common` | `domain`、`application` |
| `diewei-application` | 各领域 `*ApplicationService`、`ContextBuilder`、事务、领域事件派发 | `common`、`domain`、`security`、`gateway` | `api`、`admin`、`worker` |
| `diewei-api` | 端用户 Controller、SSE、DTO、参数校验、全局异常处理、拦截器 | `application` | `domain` 的 Mapper |
| `diewei-admin` | 管理端 Controller 与应用服务（只在 `application` 不够用时本地编排） | `application`、`security` | 端用户 Controller |
| `diewei-worker` | Stream 消费者、定时任务、媒体处理编排 | `application` | Controller |
| `diewei-boot` | `spring-boot-maven-plugin` 打包、`application-*.yml`、Bean 装配 | 全部 | — |

### 4.1 为什么 `TenantContext` 放在 `common`

`domain` 的 Mapper 需要 `tenant_id` 做行级过滤，而写入 `TenantContext` 的是 `security` 的过滤器。若把 `TenantContext` 放 `security`，则 `domain → security → domain` 形成环。

**解法**：`TenantContext` 作为纯 `ThreadLocal` 持有者放在 `common`（无任何依赖），`security` 负责写入与清理，`domain` 通过 MyBatis 拦截器读取。`security` 单向依赖 `domain`（读用户/角色表），环被打破。

> 这是 D-013 的具体落地方式，也是 `C13` 裁决的实施细节。

### 4.2 为什么 `gateway` 不依赖 `domain`

`diewei-gateway` 只做"把归一化的请求发给上游，把响应解析成归一化结果"，不感知业务实体（不带 `Agent`、`Memory`）。它接收 `ChatRequest`（网关自己的 DTO），返回 `ChatChunk` 流。这样替换 Provider 或单测网关时不需要构造任何领域对象。

模型配置（用哪家、用哪个 Key）由 `application` 查库后以参数传入，`gateway` 不做数据库访问。

---

## 5. 运行时视图

### 5.1 进程与线程模型

| 进程 | 启动参数 | 承担 | 并发模型 |
| --- | --- | --- | --- |
| `diewei-api` | `--spring.profiles.active=api` | HTTP/SSE 请求 | Tomcat 线程池 + 虚拟线程（`spring.threads.virtual.enabled=true`）处理阻塞式上游调用 |
| `diewei-worker` | `--spring.profiles.active=worker` | Stream 消费、定时任务 | 每类任务独立 `StreamMessageListenerContainer`，消费者组内并发度按任务类型配置 |
| `diewei-admin-web` | Nginx 静态资源 | 后台页面 | — |

**SSE 与虚拟线程**：流式请求生命周期长（数十秒），用虚拟线程避免占用平台线程。每个 SSE 连接持有 1 个虚拟线程 + 1 条上游 HTTP 连接。

### 5.2 请求进入路径

```mermaid
sequenceDiagram
    participant C as Client
    participant N as Nginx
    participant F as FilterChain
    participant CT as Controller
    participant AS as ApplicationService
    participant DB as PostgreSQL

    C->>N: HTTPS 请求
    N->>F: 转发（X-Request-Id 透传或生成）
    F->>F: RequestIdFilter（MDC 写入）
    F->>F: AuthFilter（解析 JWT → AuthPrincipal）
    F->>F: TenantContext.set(tenantId)
    F->>F: RateLimitFilter（Redis 计数）
    F->>CT: 已认证请求
    CT->>CT: @Valid 参数校验
    CT->>AS: 调用用例（不含 tenantId 参数）
    AS->>DB: 查询（租户拦截器自动加 tenant_id）
    AS-->>CT: 领域结果
    CT-->>C: ApiResponse
    F->>F: finally: TenantContext.clear()
```

**关键点**：`TenantContext` 必须在 `finally` 中清理，且使用 `TransmittableThreadLocal` 或显式传递给虚拟线程，避免池化复用导致租户串号。

---

## 6. 领域模块划分（Bounded Context）

```mermaid
graph TB
    subgraph Core["核心领域"]
        AG["Agent 域<br/>agent / persona / version / growth"]
        CV["会话域<br/>conversation / message / part / summary"]
        MM["记忆域<br/>memory / version / conflict / retrieval"]
    end
    subgraph Support["支撑领域"]
        US["用户域<br/>tenant / user / device / session"]
        KB["知识域<br/>space / document / chunk / embedding"]
        MD["媒体域<br/>asset / analysis / transcript / speech"]
        BL["计费域<br/>quota / transaction / subscription / entitlement"]
        SY["系统域<br/>config / audit / async_job / deletion"]
    end

    CV --> MM
    CV --> AG
    MM --> AG
    KB --> AG
    MD --> CV
    BL --> US
    SY --> US
```

| 领域 | 聚合根 | 对外能力 | 说明 |
| --- | --- | --- | --- |
| 用户域 | `Tenant` / `User` | 注册、登录、设备、资料、注销 | 租户是隔离边界，用户属于租户 |
| Agent 域 | `Agent` | 创建、人格版本、归档、成长档案 | 人格版本只追加（AC-AGENT-04） |
| 会话域 | `Conversation` | 消息收发、状态机、摘要、分页 | 消息序号 `seq` 单调递增 |
| 记忆域 | `AgentMemory` | 提取、去重、冲突、确认、检索 | 三种删除粒度在此收口 |
| 知识域 | `KnowledgeSpace` | 上传、解析、切片、向量、检索 | 双空间隔离（个人库/Agent 库） |
| 媒体域 | `MediaAsset` | 上传、分析、转写、合成、清理 | 生命周期由清理任务驱动 |
| 计费域 | `QuotaAccount` | 预扣、结算、流水、订阅权益 | 余额 = 流水求和 |
| 系统域 | `AsyncJob` / `SystemConfig` | 任务、配置、审计、删除编排 | 审计只追加 |

**跨域协作原则**：只经 `*ApplicationService` 接口同步调用，或经领域事件异步化。**禁止**跨域直接查对方表。

---

## 7. 关键架构决策

| 编号 | 决策 | 理由 | 被否方案 |
| --- | --- | --- | --- |
| AD-01 | 单体 + 模块化，`api`/`worker` 同镜像不同 profile | 单人可维护；避免服务发现与分布式事务 | 微服务拆分（运维成本 > 收益） |
| AD-02 | `TenantContext` 放 `common` | 打断 `domain ↔ security` 循环依赖 | 放 `security`（形成环）；靠参数传（可伪造） |
| AD-03 | 模型调用全部经 `ModelGateway` | 统一重试/熔断/计量/脱敏；换 Provider 不动业务 | 各业务直连 SDK（计量口径必然分叉） |
| AD-04 | 上下文构建全部经 `ContextBuilder` | 保证注入顺序与预算一致；单测可断言 | 各 service 自拼 Prompt（必然漂移） |
| AD-05 | 异步统一 Redis Stream + `async_job` 落库 | 至少一次投递 + 数据库留痕，可重试可观测 | RabbitMQ（多一个中间件）、内存队列（重启丢失） |
| AD-06 | 消息先落库再调模型 | 保证上游故障不丢消息（G5） | 先调模型后落库（用户消息可能丢） |
| AD-07 | SSE 而非 WebSocket | 单向流足够；穿透代理简单；断线用 `Last-Event-ID` 续传 | WebSocket（双向能力用不上，运维更复杂） |
| AD-08 | 额度预扣 + 结算 | 并发下不超支 | 事后扣（可能透支） |
| AD-09 | 向量与业务同库（pgvector） | 一次查询内做租户过滤 + 相似度；无数据同步问题 | 独立向量库（双写不一致） |
| AD-10 | 媒体只存对象存储 + 库里存 ID | 数据库不被大对象撑爆；可独立清理 | 存 BLOB（备份与迁移灾难） |

---

## 8. 失败与降级设计（全局）

| 依赖 | 故障表现 | 平台行为 | 用户可见 |
| --- | --- | --- | --- |
| 模型上游 | 超时/5xx/429 | 指数退避重试（最多 2 次）→ 归一化错误码 → 消息 `FAILED` | "回复失败，可重试"；已发消息不丢 |
| 模型上游 | 持续失败 | 熔断打开（默认 60s 冷却） | 快速失败并提示切换模型 |
| Redis | 不可用 | 限流降级为本地令牌桶；Stream 暂停消费并告警 | 聊天仍可用（同步链路不依赖 Redis 队列） |
| 对象存储 | 不可用 | 上传/下载返回明确错误；已有媒体不可读 | 明确提示重试 |
| pgvector 检索 | 超时 | 跳过知识注入，继续对话（记 WARN + 指标） | 回答质量下降但可用 |
| 记忆提取 | 失败 | 任务重试；达上限进死信 | 无感（不影响聊天，AC-MEM-14） |
| TTS | 失败 | `speech_generation` 置 FAILED，可重试 | 文本正常展示（AC-MM-04） |
| 额度服务 | 不可用 | **拒绝**平台模型调用（fail-closed） | 明确提示稍后重试（不允许免费透支） |
| 审计写入 | 失败 | 同步失败则整体回滚；异步失败落本地兜底文件 + 告警 | 敏感操作不静默通过 |

> **fail-closed 原则**：涉及资金（额度）与安全（鉴权、合同审计）的依赖，故障时选择拒绝而非放行。

---

## 9. 可演进性设计（为 V1.1 / V2 预留）

| 未来能力 | 当前预留 | 无需重构的点 |
| --- | --- | --- |
| 多 Agent | `agent` 表无单例约束；配额可配；页面按列表设计（D-004） | 数据模型、接口路径 |
| 组织租户 | `tenant` + `tenant_member`；所有表带 `tenant_id` | 主键结构 |
| 用户 Web 聊天端 | 同一套 `/api/v1/**`；鉴权用同域 token | 后端零改动 |
| 桌面端 | 同上 | 后端零改动 |
| 微信接入 | `channel_binding` / `channel_session` / `channel_message_mapping` 预留 | 会话模型 |
| break-glass 排障 | `audit_log` 已有 actor/原因字段；接口未开 | 只需加受控接口 + 双人审批 |
| 多模态扩展（视频） | `media_asset` 按 `media_type` 扩展；分析结果表通用 | 上传/清理链路 |
| 拆分微服务 | 模块边界已按领域划分且单向依赖 | 按模块提取即可 |

---

## 10. 质量属性与检验手段

| 质量属性 | 场景 | 检验 |
| --- | --- | --- |
| 安全性 | 用户 B 拿 A 的 `conversation_id` 请求 | 自动化越权扫描（AC-SEC-01） |
| 安全性 | 日志中出现完整 API Key | `grep -r 'sk-' logs/` 必须无命中（AC-SEC-05） |
| 可靠性 | 上游 500 | 消息落 `FAILED`，原文在库（AC-CONV-06） |
| 可靠性 | 生成中断网 5s | 重连补齐增量，最终内容与库一致（AC-CONV-05） |
| 性能 | 1000 条历史分页 | 第 50 页 < 300ms（AC-CONV-08） |
| 性能 | 200 并发 SSE | 单实例压测通过（NFR-PERF-02） |
| 一致性 | 额度并发扣减 | 余额不为负、对账差额 0（AC-BILL-03/10） |
| 可维护 | 新增一个 Provider | 只改 `gateway` 一个适配器 + 后台配置，业务零改动 |
| 可维护 | 新增一个异步任务 | 复用 `async_job` + 新 Consumer，不改框架 |

---

## 11. 明确不做（架构层面）

| 不做 | 原因 |
| --- | --- |
| 服务注册与发现 | 单体不需要 |
| 分布式事务（Seata 等） | 单体本地事务 + 幂等即可 |
| CQRS / Event Sourcing | V1 无此复杂度需求；`agent_persona_version` 等已满足审计诉求 |
| 独立向量数据库 | 见 AD-09 |
| 消息中间件（Kafka/RabbitMQ） | 见 AD-05 |
| 多租户分库分表 | 1 万用户规模单库足够（NFR-PERF-02） |
| GraphQL | 两套客户端、接口形态固定，REST 更简单 |
| 工具执行沙箱 | 产品红线：Agent 无工具执行能力（NFR-SEC-02） |

---

## 12. 与阶段 1 裁决的对应关系

| 阶段 1 裁决 | 本架构的落地 |
| --- | --- |
| C1 / D-003 一人一租户 | `Tenant` 为聚合根；`tenant_id` 贯穿全部业务表；`tenant_member` 只写一条 OWNER |
| C2 多设备同步按多端设计 | 设备与会话体系（`user_device`/`user_session`）按多端设计；`FR-SYNC` 的增量游标以 `(conversation_id, seq)` 为键，与客户端类型无关；未来 Web/桌面端零改动接入 |
| C3 / D-009 推送降级 | 架构中无推送服务组件；`FR-SYNC-05` 由 App 侧前台轮询实现（TBD-03 挂起） |
| C4 TTS 异步 | `speech_generation` 独立状态机（PENDING/GENERATING/READY/FAILED），由 `TtsConsumer` 异步产出；文本流式返回不等待 TTS，TTS 失败不回滚消息 |
| C5 删除聊天但记忆可追溯 | 记忆侧保存 `memory_source` 的原文快照（提取时复制的最小片段），与 `source_message_id` 解耦；删除聊天只置消息 `deleted_at`，不动快照；删除单条记忆才级联删快照与向量 |
| C6 成长中心不做游戏化 | 成长域只暴露 `agent_growth_profile`（人格版本差异、偏好累计、关键事件时间线）；数据模型**无**等级/经验值字段，架构层杜绝游戏化 |
| C7 / D-011 管理员不可读正文 | `diewei-admin` 的 Controller 只映射元数据 DTO；不存在正文查询方法（AR-07 强制） |
| C8 / D-004 单 Agent 硬限 | 限制在 `AgentApplicationService` 的配额检查中，非表约束 |
| C9 能力来自数据库 | `gateway` 接收 `ModelCapability` 参数，不按模型名判断 |
| C10 / D-005 Java 21 | `pom.xml` 的 `maven.compiler.release=21`；启用虚拟线程 |
| C11 / D-018 iOS 范围 | 部署架构只定义 Android 构建产物；iOS 见阶段 8 文档 |
| C12 额度耗尽只停平台模型 | `ModelGateway` 的鉴权阶段区分 `PLATFORM` / `BYOK` 两条计量路径 |
| C13 / D-013 模块职责 | 见 §4.1、§4.2 |
| C14 锁定记忆转建议 | 记忆域 `applyAutoUpdate()` 在 `locked=true` 时产生 `pending_suggestion` 而非写值 |

---

## 13. 待验证与风险挂接

| 项 | 挂接风险 | 验证时点 |
| --- | --- | --- |
| 虚拟线程下 SSE 的稳定性与内存占用 | R-ARC-03 | 阶段 6 第三批压测 |
| pgvector HNSW 参数（m / ef_construction）在真实数据下的召回率 | R-ARC-05、TBD-05 | 阶段 3 建表 + 阶段 6 第七批 |
| OpenAI 兼容层流式协议差异 | R-EXT-01、TBD-01 | 阶段 6 第四批 |
| Redis Stream 消费积压与重试风暴 | R-ARC-06 | 阶段 6 第一批（框架落地即压测） |
| 无 FCM/APNs 凭据，推送链路不可端到端验证 | R-EXT-04、TBD-03 | 阶段 7 E2E 时降级为前台通知；真机推送推迟 V1.1 |
| 无商户资质，支付通道不可接入 | R-EXT-03、TBD-04 | 阶段 6 第十批；仅做订阅状态与后台开通，不接支付 SDK |
| ASR/TTS 供应商未定 | R-EXT-02、TBD-02 | 阶段 6 第八批前必须选定，否则该批只能交付"未配置"错误路径 |

---

## 14. 表级归属索引（63 张表 → 拥有者模块）

PRD §6 清单共 63 张表。每张表**只有一个**拥有者模块，其他模块只能经应用服务访问，禁止跨模块直连 Mapper（NFR-MAINT-01、ArchUnit R-05）。

| 拥有者模块 | 表 | 张数 |
| --- | --- | --- |
| 用户与认证域 | `tenant`、`user`、`user_profile`、`user_setting`、`user_device`、`user_session`、`role`、`permission`、`role_permission`、`user_role` | 10 |
| Agent 域 | `agent`、`agent_persona`、`agent_persona_version`、`agent_growth_profile`、`agent_setting` | 5 |
| 会话语义域 | `conversation`、`message`、`message_part`、`message_media`、`conversation_summary`、`channel_message_mapping` | 6 |
| 记忆域 | `agent_memory`、`memory_source`、`memory_version`、`memory_conflict`、`memory_confirmation`、`key_event`、`memory_retrieval_log`、`memory_deletion_task` | 8 |
| 知识域 | `knowledge_space`、`knowledge_document`、`knowledge_chunk`、`knowledge_embedding` | 4 |
| 模型域 | `model_provider`、`model_definition`、`model_capability`、`agent_model_config`、`user_api_key`、`model_usage` | 6 |
| 媒体域 | `media_asset`、`media_analysis`、`audio_transcript`、`audio_processing_job`、`speech_generation`、`media_cleanup_task` | 6 |
| 渠道预留域 | `channel_binding`、`channel_session`、`channel_capability` | 3 |
| 商业化域 | `quota_account`、`quota_transaction`、`billing_rule`、`credit_rule`、`entitlement`、`subscription_plan`、`subscription` | 7 |
| 系统与运维域 | `audit_log`、`data_deletion_request`、`async_job`、`job_execution_log`、`reminder`、`reminder_execution_log`、`system_config`、`system_config_history` | 8 |

**合计 10+5+6+8+4+6+6+3+7+8 = 63 张，与 PRD §6 清单逐条对齐。**

几点说明：

- `billing_rule` / `credit_rule` / `subscription_plan` 是**配置表**（只读为主、后台维护、变更进 `system_config_history` 同款审计），运行期计费逻辑读缓存，不直连查表。
- `reminder` / `reminder_execution_log` 属系统域：V1 只做"时间提醒"的最小闭环（到点生成一条会话内消息 + 本地通知），不做复杂调度规则；表先建好，避免 V1.1 迁移。
- `channel_capability` 属渠道预留域：V1 无任何渠道适配器，表存在但恒为空（`channel_binding`/`channel_session` 同理）。
- `knowledge_space` 是知识域聚合根，`knowledge_document` 必须带 `space_id` + `tenant_id`；向量表 `knowledge_embedding` 与 `agent_memory` 的向量分开存放，删除任一方必须级联清向量（PRD §7 第 7 条）。
- `user_role` / `role_permission` 虽为关联表，也归用户与认证域拥有，后台 RBAC 只经 `PermissionEvaluator` 读取。
