# DIEWEI 模块详细设计

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-ARCH-002 |
| 版本 | v1.0 |
| 状态 | 阶段 2 交付物 · 待用户审核 |
| 上游 | [ARCHITECTURE.md](ARCHITECTURE.md) §4、§6；[PRD.md](../01-product/PRD.md) §5 |
| 说明 | 本文定义 Maven 模块与领域模块的**职责、接口、事务边界、事件**。类名与签名是阶段 5/6 的实现契约，**不是示意性伪代码**。 |

---

## 1. 总览

| Maven 模块 | 领域模块承载 | 主要输出 |
| --- | --- | --- |
| `diewei-common` | — | 横切基础设施类型 |
| `diewei-domain` | 用户 / Agent / 会话 / 记忆 / 知识 / 媒体 / 计费 / 系统 | 实体、Mapper、领域服务 |
| `diewei-security` | 认证与授权 | Filter、Token、RBAC、审计切面 |
| `diewei-gateway` | 模型网关 | Provider 适配器、流式解析、重试 |
| `diewei-application` | 用例编排 | `*ApplicationService`、`ContextBuilder`、事件派发 |
| `diewei-api` | 端用户接入 | REST + SSE Controller |
| `diewei-admin` | 管理端接入 | Admin Controller |
| `diewei-worker` | 异步执行 | Stream Consumer、Scheduler |
| `diewei-boot` | 装配 | 启动类、配置、打包 |

依赖铁律：**`common ← domain ← security ← application ← {api, admin, worker} ← boot`**，`gateway` 只依赖 `common`（详见 ARCHITECTURE §4）。

---

## 2. `diewei-common`

### 2.1 包结构

```
com.diewei.common
├── api          ApiResponse, PageResult, CursorPage, ErrorCode, BizException
├── context      TenantContext, AuthContext, RequestContext(MDC), DeviceContext
├── enums        MessageStatus, MemoryType, MemoryStatus, FactStatus, JobStatus,
│                MediaType, QuotaType, TransactionType, AdminRole, PlanCode
├── util         IdGenerator, TimeUtils, MaskUtils, HashUtils, JsonUtils, SseUtils
├── validation   @StrongPassword, @SafeText, @EnumValue
└── config       JacksonConfig, ClockConfig, ThreadPoolConfig
```

### 2.2 关键类型

```java
public record ApiResponse<T>(String code, String message, T data, String requestId, long timestamp) {
    public static <T> ApiResponse<T> ok(T data);
    public static <T> ApiResponse<T> fail(ErrorCode code);
    public static <T> ApiResponse<T> fail(ErrorCode code, String detail);
}

public record CursorPage<T>(List<T> items, String nextCursor, boolean hasMore) {}

public final class TenantContext {
    private static final ThreadLocal<TenantPrincipal> HOLDER = new TransmittableThreadLocal<>();
    public static void set(TenantPrincipal p);
    public static TenantPrincipal require();          // 缺失则抛 UNAUTHENTICATED
    public static Long tenantId();                    // 便捷取 tenant_id
    public static void clear();                       // Filter finally 必调
}

public record TenantPrincipal(Long tenantId, Long userId, Long agentIdHint,
                              String deviceId, String requestId) {}
```

### 2.3 `ErrorCode` 约定

```java
public enum ErrorCode {
    OK("0", HttpStatus.OK),
    // 通用 1xxx
    INVALID_PARAM("1001", BAD_REQUEST),
    UNAUTHENTICATED("1002", UNAUTHORIZED),
    FORBIDDEN("1003", FORBIDDEN),
    NOT_FOUND("1004", NOT_FOUND),          // 越权也用它，不泄露存在性
    RATE_LIMITED("1005", TOO_MANY_REQUESTS),
    CONFLICT("1006", CONFLICT),
    // 认证 11xx / Agent 12xx / 会话 13xx / 记忆 14xx / 知识 15xx
    // 模型 16xx / 额度 17xx / 媒体 18xx / 任务 19xx / 后台 20xx
    MODEL_UPSTREAM_TIMEOUT("1603", GATEWAY_TIMEOUT),
    QUOTA_EXHAUSTED("1702", PAYMENT_REQUIRED),
    ...
}
```

**强制**：错误码以 `docs/04-api/ERROR_CODES.md` 为准（阶段 4 已产出，共 111 个业务码，由 `tools/api/api_errors.py` 单一事实源生成）；新增错误码必须同时更新该源文件并重新生成（AGENTS 铁律 8）。

- 业务码分段：`1xxx` 通用、`11xx` 认证与账号、`12xx` Agent、`13xx` 会话与消息、`14xx` 记忆、`15xx` 知识库、`16xx` 模型与 API Key、`17xx` 额度与订阅、`18xx` 媒体与语音、`19xx` 异步任务与数据删除、`20xx` 管理后台。
- 业务码与 HTTP 状态码**同时**设置：业务码给客户端判分支，HTTP 码给网关/监控/浏览器。
- 越权一律 `1004 NOT_FOUND`（不泄露资源存在性）；已认证但缺能力/权限码用 `1003 FORBIDDEN`。
- 框架级（`1007` `1008` `1009` `1010` `1013`）由全局异常处理器与过滤器链统一产出，不在每个接口逐条声明。

---

## 3. `diewei-domain`

### 3.1 包结构（按领域划分，而非按层）

```
com.diewei.domain
├── tenant/      Tenant, TenantMember, TenantMapper, TenantMemberMapper
├── user/        User, UserProfile, UserSetting, UserDevice, UserSession,
│                UserMapper..., UserDomainService, DeviceDomainService
├── agent/       Agent, AgentPersona, AgentPersonaVersion, AgentGrowthProfile,
│                AgentSetting, AgentDomainService, PersonaVersionService
├── conversation/Conversation, Message, MessagePart, MessageMedia, ConversationSummary,
│                ConversationDomainService, MessageStateMachine, SeqAllocator
├── memory/      AgentMemory, MemorySource, MemoryVersion, MemoryConflict,
│                MemoryConfirmation, KeyEvent, MemoryRetrievalLog,
│                MemoryDomainService, MemoryDedupService, MemoryConflictResolver,
│                MemoryScoringService
├── knowledge/   KnowledgeSpace, KnowledgeDocument, KnowledgeChunk, KnowledgeEmbedding,
│                KnowledgeDomainService, ChunkingService
├── media/       MediaAsset, MediaAnalysis, AudioTranscript, AudioProcessingJob,
│                SpeechGeneration, MediaCleanupTask, MediaDomainService
├── billing/     QuotaAccount, QuotaTransaction, BillingRule, CreditRule, Entitlement,
│                SubscriptionPlan, Subscription, QuotaLedgerService, SubscriptionService
├── channel/     ChannelBinding, ChannelSession, ChannelCapability   （V1 不启用，仅表与接口）
└── system/      AuditLog, DataDeletionRequest, MemoryDeletionTask, AsyncJob,
                 JobExecutionLog, Reminder, ReminderExecutionLog,
                 SystemConfig, SystemConfigHistory, SystemConfigCache
```

### 3.2 关键领域服务契约

#### 3.2.1 会话域

```java
public interface ConversationDomainService {
    /** 创建会话，初始化 seq=0 */
    Conversation create(Long agentId, String title);

    /** 追加消息：分配 seq（DB 事务内 UPDATE conversation SET next_seq = next_seq + 1 RETURNING） */
    Message appendMessage(Long conversationId, MessageRole role, String content,
                          List<Long> mediaAssetIds, String idempotencyKey);

    /** 合法状态迁移，非法迁移抛 CONFLICT */
    void transit(Long messageId, MessageStatus from, MessageStatus to);

    /** 为流式增量落库（STREAMING 状态追加 part，不改变状态） */
    void appendDelta(Long messageId, String delta);
}

public final class MessageStateMachine {
    private static final Map<MessageStatus, Set<MessageStatus>> ALLOWED = Map.of(
        PENDING,    Set.of(STREAMING, COMPLETED, FAILED, CANCELLED),
        STREAMING,  Set.of(COMPLETED, FAILED, CANCELLED),
        COMPLETED,  Set.of(),          // 终态
        FAILED,     Set.of(),          // 重试创建新记录，不复用
        CANCELLED,  Set.of()
    );
    public static void assertTransit(MessageStatus from, MessageStatus to);
}
```

**seq 分配并发安全**：`SELECT next_seq FROM conversation WHERE id=? FOR UPDATE` 后 `seq = next_seq`、`next_seq+1`。同一会话串行化，跨会话并行。**不使用** `max(seq)+1`（并发会撞号）。

#### 3.2.2 记忆域

```java
public interface MemoryDomainService {
    /** 幂等写入候选记忆：去重（同槽位 + 同值 → 计数 +1 不改版本） */
    MemoryUpsertResult upsertCandidate(MemoryCandidate candidate);

    /** 状态判定：低风险自动 CONFIRMED；重要事实 PENDING_CONFIRMATION；冲突置 CONFLICTED */
    MemoryStatus decideStatus(MemoryCandidate candidate, AgentMemory existing);

    /** 用户纠正：旧值 SUPERSEDED，新值 CONFIRMED 且 confidence=1.0 */
    void applyCorrection(Long memoryId, String correctedValue, Long sourceMessageId);

    /** 自动更新入口：locked=true 时转 pending_suggestion，不写值 */
    AutoUpdateResult applyAutoUpdate(Long memoryId, String newValue, double confidence);

    /** 双通道召回：向量 + 结构化，按 score = w1*similarity + w2*recency + w3*confidence 排序 */
    List<ScoredMemory> retrieve(RetrievalQuery query);
}
```

**锁定语义（C14 / D-012）**：`autoUpdateResult` 返回 `{applied=false, suggestionId=...}`，建议写入 `memory_version` 的 `PENDING_SUGGESTION` 状态，等待用户接受。

#### 3.2.3 计费域

```java
public interface QuotaLedgerService {
    /** 预扣：余额不足抛 QUOTA_EXHAUSTED；乐观锁 + 唯一幂等键 */
    Reservation reserve(Long tenantId, QuotaType type, long amount, String idemKey);

    /** 结算：实扣 = min(reserved, actual)，差额返还 */
    void settle(String reservationId, long actualAmount, String usageRef);

    /** 释放：调用失败时全额返还 */
    void release(String reservationId);

    /** 流水对账：余额必须等于流水求和 */
    ReconciliationResult reconcile(Long tenantId);
}
```

**余额计算**：`quota_account.balance` 为物化列，任何写入必须在同一事务内更新，并写 `quota_transaction`（只追加）。**对账任务**每日比对，不一致告警（R-ARC-04）。

#### 3.2.4 系统域

```java
public interface AsyncJobService {
    Long submit(JobType type, String payloadJson, String dedupKey);   // dedupKey 非空则幂等
    void markRunning(Long jobId);
    void markSuccess(Long jobId, String resultJson);
    void markFailed(Long jobId, ErrorCode code, String message, boolean retryable);
    /** 重试：受 max_attempts 限制，超出进死信 */
    void scheduleRetry(Long jobId, Duration backoff);
}

public interface SystemConfigService {
    <T> T get(String key, Class<T> type);          // 带本地 Caffeine + Redis 二级缓存
    void set(String key, String value, Long actorId, String reason);  // 写 history
    void reload();                                  // 后台配置变更后广播
}
```

---

## 4. `diewei-security`

### 4.1 过滤器链顺序

```
1. RequestIdFilter         生成/透传 X-Request-Id → MDC
2. CorsFilter
3. AdminOrUserTokenFilter  解析 JWT → AuthPrincipal（audience 区分 USER / ADMIN）
4. TenantContextFilter     写入 TenantContext（USER 域）；ADMIN 域写 AdminContext
5. RateLimitFilter         Redis 令牌桶（Lua 原子）
6. AuthorizationFilter     URL 级 + @RequirePermission 方法级
--- 进入 Controller ---
finally: TenantContext.clear(); MDC.clear();
```

**Token 域隔离（NFR-SEC-04）**：`USER` 与 `ADMIN` 使用不同的 `audience` 与不同的签名密钥（`jwt.user.secret` / `jwt.admin.secret`）。`/api/v1/admin/**` 的过滤器只接受 `ADMIN` audience，反之亦然。端用户 token 访问后台必然 401。

### 4.2 授权模型

```java
@Target(METHOD) @Retention(RUNTIME)
public @interface RequirePermission {
    String value();        // 权限码，如 "user:ban"、"config:update"
    boolean audit() default true;
}
```

权限码规范 `domain:action`，与后台菜单权限一致（[ADMIN_PAGE_LIST.md](../01-product/ADMIN_PAGE_LIST.md)）。

### 4.3 审计切面

```java
@Aspect @Component
public class AuditAspect {
    @Around("@annotation(requirePermission) || @annotation(audit)")
    public Object around(ProceedingJoinPoint pjp) {
        // 记录 actor/action/target/result/ip/ua/requestId；失败也记录（NFR-OBS-02）
    }
}
```

**审计写入策略**：同步写 `audit_log`；若 DB 写失败，落本地 `logs/audit-fallback.jsonl` 并告警（ARCHITECTURE §8）。

### 4.4 与 `domain` 的依赖

`security` 依赖 `domain` 仅为读取 `user` / `role` / `permission` / `admin_account` 的 Mapper。**禁止**在 `security` 中写业务数据（除 `user_session`、`audit_log`）。

---

## 5. `diewei-gateway`

### 5.1 抽象

```java
public interface ModelProviderAdapter {
    ProviderType type();
    ChatStream stream(ChatRequest request, ProviderCredential credential);
    EmbeddingResult embed(EmbeddingRequest request, ProviderCredential credential);
    CapabilityProbe probe(ProviderCredential credential);   // Key 测试连接
}

public record ChatRequest(String modelName, List<GatewayMessage> messages,
                          double temperature, int maxTokens, boolean stream,
                          Map<String, Object> extra) {}

public record ChatChunk(String delta, String finishReason, Usage usage, boolean last) {}
```

### 5.2 适配器清单（V1）

| 适配器 | 覆盖 | 备注 |
| --- | --- | --- |
| `OpenAiCompatibleAdapter` | OpenAI / 国内兼容层 / 自建 Base URL | 主力适配器，配置 `baseUrl` 即可接入多数厂商 |
| `AnthropicAdapter` | Claude 系列 | 消息格式与 OpenAI 不同，单独解析 |
| `GeminiAdapter` | Gemini | TBD-01 待验证流式差异 |

**能力不猜**：适配器不根据模型名推断能力，`ModelCapability` 由调用方（`application` 查库）传入。

### 5.3 弹性策略

| 机制 | 参数（默认，可配置） |
| --- | --- |
| 连接/读取超时 | connect 10s / read 120s（流式按 chunk 间隔 60s 判活） |
| 重试 | 最多 2 次，指数退避 500ms → 1500ms + 抖动 ±20% |
| 可重试条件 | 连接失败、5xx、429；**不重试** 4xx（除 429）与内容审核拒绝 |
| 熔断 | 同一 `provider+model` 连续 5 次失败 → 打开 60s |
| 并发限制 | 每 Provider 信号量（默认 50），超出直接排队上限后快速失败 |

### 5.4 usage 归一化

不同厂商 usage 字段名不同（`prompt_tokens` / `input_tokens` / 无 usage）。`UsageNormalizer` 负责：

1. 优先取上游返回；
2. 缺失时用本地 tokenizer 估算并标记 `estimated=true`；
3. 统一为 `{inputTokens, outputTokens, cachedTokens, estimated}`。

**为什么重要**：额度结算依赖 usage；估算值必须可识别，避免对账时把估算当真实（R-BIL-02）。

---

## 6. `diewei-application`

### 6.1 应用服务清单

| 服务 | 主要方法 | 事务 |
| --- | --- | --- |
| `AuthApplicationService` | register / login / refresh / logout / resetPassword | 有 |
| `UserApplicationService` | profile / settings / devices / export / deleteAccount | 有 |
| `AgentApplicationService` | createFromGuide / createFromPrompt / createFromTemplate / updatePersona / archive / restore | 有 |
| `ConversationApplicationService` | list / create / sendMessage / streamReply / cancel / regenerate / delete | 有 |
| `MemoryApplicationService` | listByType / confirm / edit / lock / delete / conflicts | 有 |
| `KnowledgeApplicationService` | createSpace / upload / listDocuments / delete / search | 有 |
| `ModelApplicationService` | listAvailable / switch / testKey / saveKey / deleteKey | 有 |
| `MediaApplicationService` | presignUpload / analyzeImage / transcribe / synthesize / cleanup | 有 |
| `BillingApplicationService` | usage / quota / plans / subscribe | 有 |
| `AdminApplicationService` | 后台各域只读/操作 | 有 |
| `ContextBuilder` | build(BuildContextRequest) → PromptPlan | 无（纯计算 + 只读查询） |

### 6.2 消息发送 → 流式回复主链路（核心）

```java
@Transactional
public SendResult sendMessage(SendMessageCommand cmd) {
    // 1) 幂等检查（idempotency_key 唯一索引）
    // 2) 幂等命中直接返回原结果
    // 3) 落库用户消息 PENDING→COMPLETED（seq 分配）
    // 4) 额度预扣（平台模型才扣）
    // 5) 提交事务；返回 messageId + streamTicket
}

public Flux<SseEvent> streamReply(String streamTicket) {
    // 6) 事务外：ContextBuilder.build() → 预算裁剪
    // 7) ModelGateway.stream()  → 每 chunk：Redis 暂存 + 直推 SSE
    // 8) 结束：落库 assistant 消息（COMPLETED / CANCELLED / FAILED）
    // 9) 额度结算（实际 usage）；释放或补扣
    // 10) 派发领域事件 MessageCompletedEvent → 触发记忆提取/摘要/成长
}
```

**为什么拆两步**：用户消息必须先落库（AD-06、G5）；模型调用耗时数十秒，不能持有数据库事务（不能长事务占用连接）。

**流式期间暂存**：chunk 先写 Redis List（key `stream:{messageId}`，TTL 1h），SSE 完成后整体落 `message_part`。这样断线重连可回放（FR-CONV-07）。

### 6.3 `ContextBuilder`

```java
public interface ContextBuilder {
    PromptPlan build(BuildContextRequest req);
}

public record BuildContextRequest(Long conversationId, Long agentId, Long userMessageId,
                                  String currentInput, List<Long> mediaAssetIds,
                                  String modelCode, int contextWindow) {}

public record PromptPlan(List<PromptBlock> blocks, int estimatedTokens,
                         List<String> droppedForBudget, String traceId) {}

public record PromptBlock(BlockType type, String content, int priority, int tokens) {}
```

**预算分配算法**（FR-CTX-03）：

```
total = contextWindow - reservedOutput - safetyMargin
按 priority 从高到低分配：
  1 PERSONA + RULES       固定（不可裁剪，超限则报错并提示换大窗口模型）
  2 USER_PROFILE + PREF   最多 total*10%
  3 FACTS + RELATIONS     最多 total*20%
  4 KEY_EVENTS            最多 total*10%
  5 MEMORY_RETRIEVED      Top-K，最多 total*15%
  6 SUMMARY               最多 total*15%
  7 RECENT_MESSAGES       剩余空间，从最新往回塞
  8 CURRENT_INPUT         固定（必须保留）
  9 MEDIA_ANALYSIS/ASR    最多 total*10%
 10 KB_CHUNKS             Top-K，用剩余
超限裁剪顺序：KB → MEDIA → MEMORY → RECENT（从最旧）→ KEY_EVENTS → SUMMARY
禁止裁剪：PERSONA / RULES / CURRENT_INPUT
```

**不变量（单测断言）**：`sum(blocks.tokens) <= contextWindow - reservedOutput`；`PERSONA` 与 `CURRENT_INPUT` 必在 `blocks` 中；同一输入 + 同一模型 → 输出确定性一致。

### 6.4 领域事件

| 事件 | 发布者 | 订阅者 | 异步 |
| --- | --- | --- | --- |
| `MessageCompletedEvent` | 会话应用服务 | 记忆提取、摘要生成、成长档案 | 是（Stream） |
| `MemoryConfirmedEvent` | 记忆应用服务 | 成长档案、向量索引 | 是 |
| `DocumentUploadedEvent` | 知识应用服务 | 解析 → 切片 → 向量化 | 是（链式任务） |
| `MediaUploadedEvent` | 媒体应用服务 | 图片分析 / ASR | 是 |
| `QuotaExhaustedEvent` | 计费领域服务 | 通知、模型可用性标记 | 是 |
| `UserDeletionRequestedEvent` | 用户应用服务 | 删除编排任务 | 是（延时 7 天） |

**派发方式**：`ApplicationEventPublisher`（进程内）+ 事务提交后（`@TransactionalEventListener(AFTER_COMMIT)`）写入 `async_job`，由 worker 消费。**不直接用 Redis 发消息**，避免"事务回滚但消息已发"。

---

## 7. `diewei-api`

### 7.1 包结构

```
com.diewei.api
├── user/         AuthController, ProfileController, DeviceController
├── agent/        AgentController, PersonaController, GrowthController
├── conversation/ ConversationController, MessageController, StreamController
├── memory/       MemoryController
├── knowledge/    KnowledgeController
├── media/        MediaController
├── model/        ModelController, ApiKeyController
├── billing/      UsageController, SubscriptionController
├── dto/          请求/响应 DTO（record + @Valid）
├── advice/       GlobalExceptionHandler, ResponseWrapperAdvice
└── interceptor/  IdempotencyInterceptor
```

### 7.2 统一异常处理

```java
@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(BizException.class)      → 对应 ErrorCode + 原 message
    @ExceptionHandler(MethodArgumentNotValidException.class) → INVALID_PARAM + 字段错误明细
    @ExceptionHandler(AccessDeniedException.class)          → FORBIDDEN
    @ExceptionHandler(Exception.class)         → INTERNAL_ERROR + requestId，日志 ERROR（不泄露堆栈给客户端）
}
```

### 7.3 SSE 约定

```
GET /api/v1/conversations/{id}/messages/stream?ticket=xxx
Accept: text/event-stream
```

| 事件 | data 结构 |
| --- | --- |
| `meta` | `{"messageId":123,"model":"gpt-4o","conversationId":1}` |
| `delta` | `{"text":"..."}` |
| `usage` | `{"inputTokens":12,"outputTokens":88}` |
| `done` | `{"finishReason":"stop","messageId":123}` |
| `error` | `{"code":"1603","message":"..."}` |

**心跳**：每 15s 发 `:\n\n` 注释行防代理断连。`id:` 字段为事件序号，支持 `Last-Event-ID` 续传。

---

## 8. `diewei-admin`

### 8.1 与端用户 API 的隔离清单

| 隔离点 | 端用户 API | 管理端 API |
| --- | --- | --- |
| 路径 | `/api/v1/**`（除 admin） | `/api/v1/admin/**` |
| Token audience | `USER` | `ADMIN` |
| 签名密钥 | `jwt.user.secret` | `jwt.admin.secret` |
| 权限模型 | 租户归属 + 资源归属 | RBAC 权限码 |
| 数据可见性 | 本人全部数据 | **仅元数据**（无聊天/记忆/文档正文，C7/D-011） |
| 限流维度 | 用户 + IP | 管理员账号 |

### 8.2 后台 DTO 的"无正文"约束

```java
// ✅ 允许
public record AdminMessageMeta(Long id, Long conversationId, String role,
                               String status, int tokenCount, Instant createdAt) {}

// ❌ 禁止：任何包含 content / prompt / memoryContent / documentText 的 admin DTO
```

**机械检查**：ArchUnit 规则禁止 `com.diewei.admin..` 下的 record 出现名称为 `content`、`text`、`memoryContent`、`documentText`、`prompt` 的组件字段。

---

## 9. `diewei-worker`

### 9.1 消费者清单

| 消费者 | Stream | 并发 | 超时 | 失败重试 |
| --- | --- | --- | --- | --- |
| `MemoryExtractConsumer` | `stream:memory:extract` | 4 | 60s | 3 次 |
| `SummaryConsumer` | `stream:conv:summary` | 2 | 120s | 3 次 |
| `DocumentParseConsumer` | `stream:kb:parse` | 2 | 300s | 3 次 |
| `EmbeddingConsumer` | `stream:kb:embed` | 4 | 120s | 3 次 |
| `AsrConsumer` | `stream:media:asr` | 2 | 300s | 3 次 |
| `TtsConsumer` | `stream:media:tts` | 2 | 120s | 3 次 |
| `MediaCleanupConsumer` | `stream:media:cleanup` | 1 | 600s | 5 次 |
| `ExportConsumer` | `stream:user:export` | 1 | 600s | 2 次 |
| `DeletionConsumer` | `stream:user:delete` | 1 | 1800s | 5 次 |

### 9.2 消费骨架

```java
public abstract class AbstractStreamConsumer<T> {
    protected abstract JobType jobType();
    protected abstract void handle(T payload, JobContext ctx) throws Exception;

    public void onMessage(MapRecord<String,String,Map<String,String>> rec) {
        // 1) XACK 前不删（至少一次）；用 async_job 状态做业务幂等
        // 2) markRunning → handle → markSuccess → XACK
        // 3) 异常：markFailed(retryable) → 重新投递（延迟）或进死信
    }
}
```

**幂等**：`async_job` 的 `(type, dedup_key)` 唯一索引；重复消费先查状态，`SUCCESS` 直接 XACK 返回。

### 9.3 定时任务

| 任务 | 频率 | 说明 |
| --- | --- | --- |
| `MemoryExpireJob` | 每日 03:00 | `expires_at` 到期降权/失效（FR-MEM-10） |
| `MediaCleanupJob` | 每小时 | 扫描过期媒体（FR-MEDIA-07） |
| `QuotaResetJob` | 每月 1 日 00:10 | 月度额度重置（FR-BILL-01） |
| `ReconcileJob` | 每日 04:00 | 额度对账（AC-BILL-10） |
| `DeletionSweepJob` | 每日 02:00 | 冷静期到期账号物理删除 |
| `ConfigReloadJob` | 每 5 分钟 | 配置缓存刷新 |

**多实例防重**：使用 `ShedLock` 或 Redis `SETNX` 分布式锁，锁 TTL 略大于任务最长耗时。

---

## 10. `diewei-boot`

- 唯一带 `@SpringBootApplication` 的模块。
- `application.yml`（公共）+ `application-api.yml` + `application-worker.yml` + `application-dev.yml`。
- `spring.profiles.group.dev = dev`；启动时校验必需环境变量（DB/Redis/S3/JWT 密钥），缺失即启动失败（不静默用默认弱密钥）。
- 打包：`spring-boot-maven-plugin` 产物 `diewei-server.jar`，单 jar 双 profile。

---

## 11. 模块间交互禁令（ArchUnit 可执行）

| 编号 | 规则 |
| --- | --- |
| AR-01 | `com.diewei.domain.knowledge..` 不得依赖 `com.diewei.domain.conversation..`，反之亦然（跨域用 application 编排） |
| AR-02 | `com.diewei.api..` 不得依赖 `com.diewei.domain..**.mapper..` |
| AR-03 | 任何 `@RestController` 不得出现在 `domain`、`application`、`worker`、`gateway` 包 |
| AR-04 | 任何 `@Mapper` 不得出现在 `api`、`admin`、`application` 包 |
| AR-05 | `com.diewei.gateway..` 不得依赖 `com.diewei.domain..` |
| AR-06 | `application` 之外的包不得引用 `ModelGateway` 与 `ContextBuilder` 实现类 |
| AR-07 | `admin` 包下的 DTO 不得含正文类字段（§8.2） |
| AR-08 | 禁止 `ProcessBuilder`、`Runtime.getRuntime().exec`、`java.net.http.HttpClient` 在 `gateway` 之外出现（安全红线静态扫描） |

---

## 12. 跨模块事务边界

| 场景 | 事务范围 | 说明 |
| --- | --- | --- |
| 发送消息 | 单事务：消息插入 + seq 更新 + 额度预扣 | 三者必须原子 |
| 流式结束落库 | 单事务：assistant 消息 + part + usage + 结算标志 | 结算在事务后补偿 |
| 记忆确认 | 单事务：memory 状态 + version + 向量更新标记 | 向量实际重建异步 |
| 文档删除 | 单事务：document 软删 + chunk 标记删除；向量删除异步 | 检索侧需立即过滤 |
| 账号删除 | 任务编排多次独立事务 | 大事务不可行，用状态机推进 |
| 管理员额度调整 | 单事务：流水 + 余额 + 审计 | 审计失败整体回滚 |

**禁止**：跨模块的大事务（如"删除账号"包在一个事务里）。统一用"任务 + 状态机 + 幂等"。

---

## 13. 与阶段 3 的接口约定

本文档定义了实体名与字段语义，阶段 3 建表时必须满足：

1. 实体名 → 表名：驼峰转下划线（`AgentPersonaVersion` → `agent_persona_version`）。
2. 所有业务表含 `tenant_id BIGINT NOT NULL`（平台级表除外，见 PRD §7）。
3. 所有表含 `created_at`、`updated_at`（`timestamptz`）、`deleted_at`（可空）。
4. 枚举落库用 `VARCHAR` + `CHECK` 约束，**不用** PostgreSQL `ENUM` 类型（迁移成本高）。
5. `id` 统一 `BIGINT`（雪花或序列），不使用 UUID 作主键（索引局部性与外键开销）。
6. 需要"不可变"的表（`quota_transaction`、`audit_log`、`memory_version`、`agent_persona_version`）不建 `updated_at`，且用触发器或权限禁止 UPDATE/DELETE。
