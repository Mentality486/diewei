# 阶段 6 第 6 批验收报告：记忆与用户认知 + 人格生成

> 批次：阶段 6 第 6 批（记忆与用户认知 10 端点 + 补做 `POST /personas/generate`）
> 完成时间：2026-12-05
> 门禁：`bash database/scripts/gate_stage6_batch6.sh` → `ALL_GATES_PASSED`
> 提交：`feat(memory): 记忆与用户认知 + 人格生成 + 异步任务链路（第 6 批）`

---

## 1 本批目标与计划任务

### 1.1 目标

让 Agent 真的"记得住"：对话结束后从上下文抽取可长期保留的事实、偏好、边界，落库、可管理、可确认、可删除，并在后续对话里被注入系统提示词。同时补做第 3 批按 D-070 推迟的 `POST /personas/generate`（SSE 流式生成人格草案）。

这是第一次把"异步链路"真正跑通：此前仓库里 `JobQueue` 只有死信一支在用，**没有任何入队生产者**，`WorkerRuntime` 起的 21 个消费循环消费的是一个永远空的队列。

### 1.2 开工前的待决问题

| # | 问题 | 结论 |
| --- | --- | --- |
| 1 | `fallback_model_id` 做不做、记账记给谁 | 用户拍板：谁的备用模型区分清楚即可（m12958），落成 D-092 `credentialMode` |
| 2 | 记忆抽取触发时机（每轮后 / 会话结束 / 定时） | 定为"每轮结算后异步"，落成 D-093 |
| 3 | 向量化在本环境能否真实跑通 | 3425 网关**无 embedding 模型**（`/v1/embeddings` 对 `text-embedding-3-small` 返 404、对 `group/never-stuck` 返 500 `11351:embedding model [deepseek-v4.1-flash] not found`）→ 按 AGENTS §5 禁令 10 标"待验证"，代码路径与错误码（1509）打通，真实向量留待有 embedding 上游的环境 |
| 4 | `ctk_async_job_type` 没有 `MEMORY_DELETE` | 复用 `JobType.DELETION` + `payload.scopeType` 分派，落成 D-095 |

### 1.3 计划交付物

- 记忆 7 端点（列表 / 新增 / 详情 / 编辑 / 删除 / 检索 / 锁定）
- 待确认 3 端点 + 冲突 2 端点
- 删除任务 3 端点
- `POST /personas/generate`（SSE）
- `JobQueue` 端口 + `RedisJobQueue` 实现 + `async_job` 状态机
- 三个 JobHandler（抽取 / 向量化 / 删除）
- 记忆注入上下文
- 冒烟 `smoke_memory.sh` / `smoke_worker.sh`
- 门禁 `gate_stage6_batch6.sh`

### 1.4 实际交付（无删减）

全部交付。端点数量从计划的 10 个增至 **15 个**（实际拆出删除任务 3 个与冲突 2 个独立端点，计划时未细分）。

---

## 2 规模

以 `git archive HEAD`（`3f0ddc3`）解到 `/tmp/_headtree` 与工作区逐文件对比实测。

| 指标 | 本批前 | 本批后 | 增量 |
| --- | --- | --- | --- |
| main 文件数 | 228 | 272 | **+44** |
| main 行数 | 21995 | 28294 | **+6299** |
| test 文件数 | 15 | 19 | **+4** |
| test 行数 | 2549 | 3331 | **+782** |
| 单测用例 | 152 | **196** | **+44** |
| 迁移文件 | 10 | 10 | 0（本批无 DDL） |
| fat jar 字节 | 64892547 | 65027175 | +134628 |

分模块（main，HEAD → NOW）：

| 模块 | 文件 | 行数 | 说明 |
| --- | --- | --- | --- |
| `diewei-common` | 32 → 33 | 2591 → 2643 | `port/JobQueue.java` 52 行 |
| `diewei-domain` | 58 → 77 | 4902 → **6833** | +19 文件 +1931 行，最大增量 |
| `diewei-security` | 19 → 20 | 2141 → 2278 | `queue/RedisJobQueue.java` 137 行 |
| `diewei-gateway` | 10 → 10 | 1686 → 1702 | `ModelRoute` 加 `credentialMode` |
| `diewei-application` | 68 → 76 | 7895 → **10542** | +8 文件 +2647 行 |
| `diewei-api` | 33 → 45 | 1931 → 2635 | +12 文件 +704 行 |
| `diewei-worker` | 7 → 10 | 819 → **1631** | +3 文件 +812 行 |
| `diewei-boot` | 1 → 1 | 30 → 30 | 仅改 `application-api.yml` / `application-worker.yml` 之外的 profile 已有配置 |

新增 48 个 Java 文件 / 6643 行，分布在：

- `api/memory/` 11 文件 513 行（3 Controller + `dto/` 8 个）
- `api/persona/PersonaGenerateController.java` 191 行
- `application/memory/` 6 文件 2111 行（`MemoryAudit` / `MemoryConfirmService` / `MemoryExtractService` / `MemoryService` / `MemoryVectorizer` / `MemoryViews`）
- `application/persona/PersonaGenerateService.java` 241 行
- `application/usage/ModelUsageRecorder.java` 120 行
- `domain/memory/` 15 文件 1473 行（8 实体 + 7 Mapper）
- `domain/system/` 4 文件 417 行（`AsyncJob` 95 / `ModelUsage` 97 / `AsyncJobMapper` 179 / `ModelUsageMapper` 46）
- `security/queue/RedisJobQueue.java` 137 行
- `worker/job/handler/` 3 文件 606 行
- `common/port/JobQueue.java` 52 行
- test 4 文件 782 行

改动 8 个已有文件，`455 insertions(+), 17 deletions(-)`：

| 文件 | 改动 | 原因 |
| --- | --- | --- |
| `application/chat/ApiKeyService.java` | +3 | BYOK 路由固定 `credentialMode=BYOK` |
| `application/chat/ChatService.java` | +120 | 记忆注入 + 抽取入队 |
| `application/chat/ModelRouteResolver.java` | +68 | 新增 `resolveForPurpose(...)` |
| `domain/agent/entity/AgentModelConfig.java` | +15 | 用途级绑定字段 |
| `domain/model/mapper/ModelDefinitionMapper.java` | +26 | `findDefaultByType(modelType)` |
| `gateway/route/ModelRoute.java` | +20 | 第 13 参 `credentialMode` |
| `worker/job/StreamConsumer.java` | +22 | `publish` + `claimStale` 参数修正 |
| `worker/runtime/WorkerRuntime.java` | +198 | 状态机收尾 + PEL 回收 + 失败重投 |

---

## 3 技术决策

### 3.1 D-091：异步任务的 XADD 必须推迟到事务提交之后

**背景**：`RedisJobQueue.enqueue` 原本在 `insertIgnoreDuplicate` 成功后立刻 `XADD`。而所有调用点都在 `@Transactional` 内（`ChatService.settle`、`MemoryService` 的新增/编辑/删除）。

**实测证据**：`async_job id=26/27` 的 `created_at` 分别是 `16:13:57.442` / `16:13:57.503`，worker 处理它们的日志时刻是 `00:13:57.460` / `00:13:57.519`——**只差 16~18ms**。worker 用另一条连接读，看不到未提交的行：

```
MemoryEmbeddingJobHandler - 非记忆向量化任务，跳过：jobId=26 target=null
MemoryDeletionJobHandler  - 非记忆删除任务，跳过：jobId=27 scopeType=null
```

载荷明明在库里（`payload::text` 用 psql 直接查得到完整 JSON），handler 拿到的是空。失败链条是：`findById` 返回 null → `loadPayload` 兜底 `"{}"` → `target/scopeType` 为 null → 当成不认识的任务 `return` → `closeJobAsSucceeded` 打不到行（行还没提交）→ `ack` 掉消息 → **事务提交后行留在 PENDING，永远不会被重投**。

**决策**：用 `TransactionSynchronizationManager` 在 `afterCommit` 里 `XADD`；无事务时立即投递。回调内必须 try/catch——`afterCommit` 抛异常不会回滚业务，但会打断同批其它回调。

**为什么不用 `@TransactionalEventListener(AFTER_COMMIT)`**：只有一个动作要延迟，为此引入事件类 + 监听器 + 事件发布器不值得；而且事件监听器默认同步执行，失败语义与这里的"只记日志"不同。

**已钉住**：`smoke_worker.sh` 第 6 节（删除任务终态 = SUCCEEDED / 记忆真被软删 / `deletedMemoryCount=1` / 对应 `async_job` 已收尾）。

### 3.2 D-092：用量记账主体由 `credentialMode` 决定

**背景**：`model_provider` / `model_definition` 都有 `fallback_model_id` 列，但代码零引用；它决定 `model_usage` 的记账主体（备用模型的用量记给用户还是平台）。

**决策**：`ModelRoute` 加第 13 个分量 `credentialMode`（`MODE_PLATFORM` = `"PLATFORM"` / `MODE_BYOK` = `"BYOK"`），由 `ModelRouteResolver` 按租户是否有可用 BYOK Key 决定，`ApiKeyService` 路径固定 `BYOK`。`model_usage.credential_mode` 落该值，于是"平台承担"与"用户 BYOK"天然可区分，`fallback_model_id` 无需单独判定——备用模型也按同一 purpose 绑定解析，BYOK 就记用户、平台就记平台。

**已钉住**：`ModelUsageRecorder.record(...)` 对 `tenantId/userId` 做 null 守卫（列 NOT NULL），insert 包 try/catch 不让记账失败打断主流程；`smoke_memory.sh` 第 17 节断言人格生成后 `model_usage` 落 1 行 `PLATFORM` 且**不扣用户额度**。

### 3.3 D-093：记忆抽取在每轮结算后异步入队

**背景**：三种候选（每轮后异步 / 会话结束时 / 定时批量）对成本可见性与 `job` 表设计影响完全不同。

**决策**：`ChatService.settle(...)` 在助手消息落库、用量结算之后入队 `MEMORY_EXTRACT`，`dedupKey = "chat:" + userMessage.getIdempotencyKey()`。

**理由**：①每轮抽取让"记住"的延迟最小，符合产品定义里"随长期交互持续进化"；②幂等键绑用户消息，重复结算（重试、regenerate）不会重复抽取；③成本按轮次可归因，`async_job` 与 `model_usage` 都能对上具体对话轮。会话结束时抽取会让长会话在结束前什么都不记；定时批量则成本滞后不可见。

### 3.4 D-094：记忆注入上下文的三个约束

**背景**：本批之前 `composeSystemPrompt` 里**完全没有记忆注入**——记忆写进去了但从不使用，功能是半截的。

**决策**：`ChatService.appendMemories(sb, tenantId, agentId, setting)`，三条约束：

1. 只注入经用户确认、非敏感、`fact_status=ACTIVE` 的记忆（`listInjectable`，上限 `MAX_INJECTED_MEMORIES=20`）；
2. `setting.memoryEnabled = false` 时整段不注入；
3. 读取失败只 `log.warn` 并跳过本轮注入，**绝不阻断对话**。

注入文案带明确边界："以下是你此前记住的、经用户确认的信息，回答时自然地运用，**不要逐条复述**"。

**已钉住**：`ChatServiceInjectionRulesTest` 5 用例（关闭开关不注入 / 无记忆不注入 / 有记忆追加标题 / 异常不阻断 / 上限 20）。

### 3.5 D-095：记忆删除复用 `JobType.DELETION`

**背景**：`async_job` 的 `ck_async_job_type` 只有 10 个值，**没有 `MEMORY_DELETE`**；改约束要新增迁移并回填。

**决策**：记忆删除与账号删除共用 `JobType.DELETION`（`stream:user:delete`），按 `payload.scopeType` 分派：`SINGLE_MEMORY` / `MESSAGE_RANGE` 走记忆删除，其它（如 `FULL_ACCOUNT`）跳过。向量化复用 `JobType.EMBEDDING`，按 `payload.target=MEMORY` 分派。

**为什么不是新增 JobType**：加一个 enum 值就要改 DDL 约束、改生成器源数据、重跑迁移，而分派逻辑本来就必须写（一个 handler 处理多种 scope）。用载荷分派比用类型分派更贴合"同一张表同一套状态机"。

### 3.6 D-096：敏感记忆只遮列表，不遮单条详情

**背景**：敏感记忆（`is_sensitive=true`）在列表里显示原文会泄露，但详情接口也遮会让人无法确认/编辑自己写的内容。

**决策**：列表与待确认队列返回 `SENSITIVE_MASK = "[敏感内容已隐藏]"`；单条响应（创建 / 详情 / 编辑 / 确认）回原文。

**已钉住**：`MemoryViewsRulesTest` 8 用例；`smoke_memory.sh` 第 10 节断言"列表遮、详情不遮"。

### 3.7 D-097：`reject` 置状态但不写 `deleted_at`

**决策**：拒绝一条待确认记忆时置 `confirmation_status=REJECTED` + `fact_status=DELETED`，但**不写 `deleted_at`**。

**理由**：`deleted_at` 是 MyBatis-Plus 的逻辑删除字段，写上之后该行对所有查询不可见，接口就**返回不了"当前是已拒绝状态"**——用户点拒绝会拿到 404 而不是"已拒绝"。软删由删除任务负责，拒绝只是状态流转。

### 3.8 D-098：锁定只改 `is_locked`，不动 `confirmation_status`

**决策**：锁定/解锁只写 `is_locked`；批量锁超过 50 条**整批拒绝**而不是部分成功。

**理由**：①改 `confirmation_status` 会让"用户确认过这条"的记录凭空消失，审计链断掉；②只锁一半比直接失败更难排查——用户看到 200 却发现有些没锁上。

### 3.9 补齐的真实功能缺口（非决策，但属本批实质改进）

| 缺口 | 修法 |
| --- | --- |
| 记忆从未注入上下文 | `ChatService.appendMemories`（见 D-094） |
| `jobQueue` 生产方式不存在 | `RedisJobQueue` + `JobQueue` 端口 |
| `async_job` 状态机无人维护 | 归 `WorkerRuntime.handleOne` 统一收尾 |
| `claimStale` 定义了但从未被调用 | `WorkerRuntime.consumeLoop` 每 30s 扫一次 PEL 孤儿 |
| 失败后消息滞留 PEL 无法重投 | `onFailure` = `ack` + `XADD` 重投 / 次数用尽才进 DLQ |
| `MemoryViews` 列表把**所有**记忆都遮成占位符 | `maskContent && Boolean.TRUE.equals(isSensitive)` |

---

## 4 验证记录

### 4.1 八组门禁

`bash database/scripts/gate_stage6_batch6.sh` → `ALL_GATES_PASSED`

| 组 | 内容 | 结果 |
| --- | --- | --- |
| 1 | `mvn -o -B test`（含 ArchUnit AR-01~AR-08） | **196 用例全绿** |
| 2 | `mvn -o -B clean package -DskipTests` | jar **65027175** 字节 |
| 3 | 三个生成器 `--check` | 157 接口 / 112 错误码 / 219 schema 一致 |
| 4 | `pnpm build` | 通过 |
| 5 | `flutter analyze` + `flutter test` | No issues / 2 passed |
| 6 | `smoke_memory.sh` | **PASS=107 FAIL=0** |
| 7 | `smoke_worker.sh` | **PASS=32 FAIL=0** |
| 8 | 上游 `3425` `/v1/models` | 3 个模型；`/v1/embeddings` 404，**非门禁失败**（已知环境缺口） |

单测构成（19 个测试类 / 196 用例）：

| 模块 | 类数 | 用例 |
| --- | --- | --- |
| common | 3 | 26 |
| domain | 2 | 9 |
| security | 3 | 32 |
| gateway | 1 | 18 |
| application | 9 | **103** |
| boot（ArchitectureTest） | 1 | 8 |

本批新增 44 个用例：`MemoryServiceRulesTest` 19 / `MemoryExtractRulesTest` 12 / `MemoryViewsRulesTest` 8 / `ChatServiceInjectionRulesTest` 5。

### 4.2 冒烟范围

`smoke_memory.sh` 22 节 / 107 断言：

0 健康检查 · 1 造账号与 Agent · 2 列表初始为空 · 3 手动新增 201 · 4 同槽位再建 1406 · 5 参数校验 · 6 详情含原文与版本数 · 7 列表过滤与游标 · 8 编辑 versionNo 乐观锁 · 9 锁定后编辑 1404 / 跨 Agent 1401 · 10 敏感记忆列表遮详情原文 · 11 待确认队列确认与拒绝 · 12 冲突裁决 `KEEP_EXISTING` 与重复裁决 1403 · 13 删除单条 202 与幂等 · 14 删除任务查询与列表 · 15 按消息区间删除 · 16 语义检索必须 1509 不是 500 · 17 人格生成 SSE `meta → delta → done` + `model_usage` · 18 跨租户越权 404 · 19 归档 Agent 后 1202/1203 · 20 审计与用量兜底。

`smoke_worker.sh` 8 节 / 32 断言：

0 清残留 · 1 起 api · 2 起 worker · 3 造账号 · 4 真实对话入队 · 5 抽取产物落库 · 6 删除任务 · 7 向量化不卡死 · 8 日志残留。

### 4.3 真实上游实测

人格生成打 `group/never-stuck`（3425 本机网关，无需鉴权）：

```
data:{"modelCode":"never-stuck","phase":"PERSONA_GENERATE"}
data:{"identityText":"我是小迭，一个陪你处理事情的工作搭档。…","personalityTraits":["简洁","稳重","务实","耐心","有分寸"],"behaviorRules":["先说结论，需要时再补细节",…]}
```

`model_usage` 落 1 行 `credential_mode=PLATFORM`，**不扣用户额度**（符合"平台功能"的定性）。

### 4.4 断言背后真正验证了什么

| 断言 | 真正验证的机制 |
| --- | --- |
| 删除任务终态 = SUCCEEDED | 事务提交后才投递（D-091），否则永远是 PENDING |
| `attempts` 到 3 上限 | 失败重投路径真的跑了（EMBEDDING 1509 稳定失败，正好用作重试探针） |
| 语义检索返回 1509 而不是 500 | `BizException` 原样抛出不被打包成 `IllegalStateException` |
| 跨租户 404 而不是 403 | 不泄露存在性（AGENTS §9.2） |
| 人格生成不扣额度 | `ModelUsageRecorder` 与 `quotaService` 是两条独立路径 |

---

## 5 实现要点

### 5.1 `JobQueue` 端口的实现契约

`com.diewei.common.port.JobQueue`（52 行）放在 `common` 而不是 `application`，因为 `application` 模块不依赖 `security`（Redis 在这里）与 `spring-data-redis`。实现 `RedisJobQueue` 在 `security/queue/`（`security` 已依赖 `spring-boot-starter-data-redis`）。

方法签名：`boolean enqueue(JobType type, String dedupKey, String payloadJson, int priority, int maxAttempts)`。

契约写在接口 javadoc 里（四条），其中第 2 条是本批踩出来的：**XADD 必须推迟到事务提交之后**。

### 5.2 `async_job` 状态机归 runtime，不归 handler

`WorkerRuntime.handleOne` 是唯一的状态机维护点：

```
openJob (markRunning) → dispatcher.dispatch → closeJobAsSucceeded (markSucceededFromAny) → ack
```

失败路径 `onFailure`：

```
log.error → retryOrFailJob (markRetry，返回 boolean) → ack → (retryable ? republish : deadLetter)
```

**为什么重投是 `ack + 重新 XADD` 而不是不 ack 留在 PEL**：不 ack 要等 `CLAIM_MIN_IDLE`（2 分钟）才轮到回收，而多数失败是上游抖一下，200ms~2s 重试就够；换一个 recordId 也无影响，因为真相源是 `async_job.id` 而不是 Stream 消息 id。

**为什么死信只在次数用尽时才写**：DLQ 的语义是"需人工介入"。第一版每次失败都写，结果 EMBEDDING 的预期 1509 把 DLQ 塞满，冒烟断言"抽取失败没有进死信"直接误报。

### 5.3 PEL 孤儿回收

`StreamConsumer.claimStale` 原本 `pending(...)` 传的是 `Consumer.from(group, consumerName)`——而 `consumerName` 默认带 `HOSTNAME`，重启就换名字，按名字查只能回收"自己这一世"的孤儿，上一个容器崩掉留下的消息永远没人管。改为**只传组名**。

`WorkerRuntime.consumeLoop` 每 `CLAIM_INTERVAL_MS = 30s` 扫一次，`CLAIM_MIN_IDLE = 2min`（抽取要打上游，给公网调用留余量）。之所以不是每轮都扫：21 个循环 × XPENDING + XCLAIM 会白烧 Redis。

### 5.4 载荷真相源：库，Stream 只是叫醒信号

Stream 消息只带三个字段（`jobType` / `jobId` / `tenantId`），业务载荷只在 `async_job.payload` 列。三个 handler 统一 `readPayload(job, envelope)`：库优先，Stream 兜底，都没有给 `"{}"`。

这条是第 5 批 worker 冒烟抓出来的——原实现从 Stream 字段读 payload，永远读不到。

### 5.5 jsonb 与手写 SQL

| 场景 | 必须的写法 |
| --- | --- |
| 手写 `@Insert` 写 jsonb | `CAST(#{payload} AS jsonb)`（实体的 typeHandler 对手写 SQL 不生效） |
| 手写 `@Select` 读 jsonb | `payload::text AS payload`（**否则静默 null，不报错**） |
| `<script>` 里的不等号 | 写 `!=`；`&lt;&gt;` 只在 `<script>` 包裹内可用 |
| 区间条件 | 行比较 `(a,b) < (?,?)` |

`AsyncJobMapper` 用 `COLUMNS` 常量统一带上 `payload::text AS payload` / `result::text AS result`。

### 5.6 用途级模型解析

`ModelRouteResolver` 原本只解析 `CHAT`（内部写死 `PURPOSE_CHAT`）。本批新增 `resolveForPurpose(tenantId, userId, agentId, purpose, requestedCode)` 与 `modelTypeOfPurpose(...)`，旧签名保留并委托 `CHAT`。

`ModelDefinitionMapper.findDefaultByType(modelType)` 必须加 `is_platform = TRUE` 限定——`text-embedding-3-small` 是 `is_platform = FALSE`，不加限定会把它当成平台默认模型。

### 5.7 记忆抽取的判定逻辑

`MemoryExtractService.apply(...)`：

```
findBySlot → 同内容 reinforce（返回 false，不新建）
           → 不同值 recordConflict（返回 true）
           → 否则 new AgentMemory + insert + writeSource + writeVersion + (PENDING 时) writeConfirmation
```

`decideConfirmation`：敏感 → `PENDING`；有 slot 且 `confidence ≥ 0.850` → `AUTO_SAVED`；否则 `PENDING`。

常量：`MAX_CANDIDATES=8` / `CONTENT_MAX=1000` / `KEY_MAX=64` / `EXCERPT_MAX=500` / `AUTO_SAVE_CONFIDENCE=0.850` / `TEMPERATURE=0.20` / `MAX_TOKENS=2048`。

**`writeVersion` 是漏掉后补的**：第一版只写 `memory_source` 与 `memory_confirmation`，`memory_version` 一行没有——而 `memory_version` 表挂着 append-only 触发器（V5:355），谁能写进去就是审计链的起点。

### 5.8 `MemoryService` 的职责边界

类注释写明三件事的分工：**同步写要立刻给用户确定答复 / 异步任务允许多次重试 / 确认流程要守状态机**。

常量：`PAGE_DEFAULT=20` / `PAGE_MAX=100` / `CONTENT_MAX=1000` / `KEY_MAX=64` / `LOCK_MAX=50` / `QUERY_MAX=500` / `SEARCH_MAX=50` / `SEARCH_DEFAULT=10` / `EMBED_COOLDOWN_TTL=60s`；`MEMORY_TYPES` 8 值 / `LAYERS` 4 值。

---

## 6 缺陷与修正

### 6.1 实现缺陷（6 个，全部有实测证据）

| # | 缺陷 | 表现 | 修法 |
| --- | --- | --- | --- |
| 1 | XADD 早于事务提交 | DELETION/EMBEDDING 任务永远 PENDING，handler 打印"跳过" | `afterCommit` 投递（D-091） |
| 2 | `memory_version` 从不写入 | 「抽取写了 CREATE 版本快照」断言红 | `MemoryExtractService.writeVersion` |
| 3 | `claimStale` 从未被调用 | 「失败留在 PEL 等重投」是假注释 | `consumeLoop` 每 30s 回收 |
| 4 | 失败后不 ack 也不重投 | 消息永久滞留 PEL | `onFailure` = ack + republish |
| 5 | `MemoryViews` 遮罩条件写错 | 列表里**所有**记忆都变占位符 | `maskContent && Boolean.TRUE.equals(isSensitive)` |
| 6 | `claimStale` 按 consumerName 查 | 重启后回收不到上一世的孤儿 | 只传组名 |

### 6.2 冒烟脚本自身的假断言（4 个）

| 断言 | 为什么错 | 改成 |
| --- | --- | --- |
| 「删除瞬间记忆还在（异步未跑）」期望 1 | worker 与 api 同机，几十毫秒就删完了；断言的是**设计上不保证的时序**。修完 afterCommit 后从"侥幸绿"变稳定红 | 断言 `async_job` 里有 `dedup_key='memory-deletion:<id>'` 的 DELETION 行，验证"走了异步队列" |
| 「worker 日志无 ERROR」期望 0 | EMBEDDING 的 1509 是**预期失败**，而且正是重投路径生效的证据 | `grep ' ERROR ' \| grep -v 'jobType=EMBEDDING'` 期望 0 |
| 「抽取失败没有进死信」期望 DLQ 长度 0 | DLQ 里有 3 条 EMBEDDING 死信（jobId 36/37/41），没有一条 MEMORY_EXTRACT | 按类型精确过滤：`XRANGE ... \| grep -A1 '^failedJobType$' \| grep -c '^MEMORY_EXTRACT$'` 期望 0 |
| 契约无 1001 的端点断言 1001 | 参数校验组只有部分端点有 | 按契约逐端点对齐 |

### 6.3 环境与构建陷阱

| 陷阱 | 表现 | 处理 |
| --- | --- | --- |
| 服务运行中打包 | fat jar 懒加载类抛 `ClassNotFoundException`，curl 拿 `HTTP=000`，`/proc/PID/fd` 指向 `...jar.original (deleted)` | 门禁脚本开头 `pkill` + 30×1s 等端口 + `kill -9` |
| 陈旧 worker 持旧 jar 占队列 | DLQ 里出现"当前支持 [GROWTH_REFRESH]"——旧字节码不认识新 JobType | 同上，先杀进程再打包 |
| jar 内嵌模块 jar 才是真相 | 只对比源码 mtime 会误判"jar 是新的" | 用 `python3 zipfile` 扒 `BOOT-INF/lib/diewei-*.jar` 里的 class 字节串核对 |
| 隔离探针缺环境变量 | `The server requested SCRAM-based authentication, but no password was provided` | 从 `docker/.env` 取 6 个变量导出 |

### 6.4 决策编号

`D-091` 被 7 处代码引用，但实际指向**两件不同的事**：

- "XADD 必须 afterCommit"：`common/port/JobQueue.java:35`、`security/queue/RedisJobQueue.java:77`
- "credentialMode 是记账主体"：`gateway/route/ModelRoute.java:33`、`domain/system/entity/ModelUsage.java:20`、`application/usage/ModelUsageRecorder.java:15`、`application/chat/ModelRouteResolver.java:162`、`application/chat/ChatService.java:344`

拆成 **D-091（投递时序）/ D-092（记账主体）** 两条登记；代码引用不改（同号语义可容纳），但决策日志必须两条都写清，否则 `RedisJobQueue` 的注释"理由见类注释与 D-091"会指向一条讲记账的决策。

---

## 7 质量自检（对照 AGENTS.md §5 十条禁令）

| # | 禁令 | 本批情况 |
| --- | --- | --- |
| 1 | 不建空文件冒充完成 | 48 个新文件每个都有实际逻辑；无空类、无 TODO 占位 |
| 2 | 不用假数据冒充真实数据 | 记忆全部来自真实抽取（真打 3425）；无预置 fixture 进生产路径 |
| 3 | 不用 Mock 冒充真实模型调用 | 单测里的 Mapper 桩全部在 `src/test` 内，用 `Proxy.newProxyInstance` 构造；生产路径无桩 |
| 4 | 不构建就声称完成 | `mvn clean package` 通过，jar 65027175 字节 |
| 5 | 不测试就声称通过 | 196 单测 + 107 + 32 冒烟，全部实跑 |
| 6 | 不硬编码密钥 | 无新增硬编码；探针脚本从 `docker/.env` 读 |
| 7 | 不跳过权限校验 | 15 个端点全部走 `SecurityContext` 取租户；跨租户一律 404 |
| 8 | 不忽略异常 | handler 失败必须抛（`JobHandler` 契约）；`afterCommit` 回调内 try/catch 后 log.error |
| 9 | 不未确认修改产品边界 | 三处边界（敏感遮罩范围 / reject 不写 deleted_at / 锁定不动确认状态）都登记为 D-096~D-098 |
| 10 | 不确定的第三方能力标待验证 | 3425 **无 embedding 模型**，向量化真实路径标待验证（见 §9） |

---

## 8 出口条件逐条核对

| 出口条件 | 结果 |
| --- | --- |
| 记忆 7 端点可用 | ✅ `smoke_memory.sh` 2~16 节 |
| 待确认 / 冲突 5 端点可用 | ✅ 11~12 节 |
| 删除任务 3 端点可用 | ✅ 13~15 节 |
| `POST /personas/generate` SSE | ✅ 17 节，真实上游出字 |
| 异步链路端到端 | ✅ `smoke_worker.sh` 32/32，`async_job` 状态机与 Stream 同步 |
| 记忆注入上下文 | ✅ `ChatServiceInjectionRulesTest` 5 用例 |
| 单测全绿 | ✅ 196 |
| 架构门禁 | ✅ AR-01~AR-08（`mvn test` 与 `clean package` 两阶段都验） |
| 生成器 `--check` | ✅ 157 / 112 / 219 |
| 三端构建 | ✅ jar + pnpm + flutter |
| 冒烟全绿 | ✅ 107/0 + 32/0 |

---

## 9 缺口与风险

| # | 缺口 | 影响 | 处置 |
| --- | --- | --- | --- |
| 1 | **本环境无 embedding 上游** | 语义检索走 1509，向量落库路径未真实跑通 | 代码与错误码打通；有 embedding 上游的环境需补一次真实检索验证（R-EXT-09） |
| 2 | `model_usage.amount` 恒 `ZERO` | 计量有记录无金额 | 第 8 批（订阅/额度/用量）补 |
| 3 | `SCOPE_FULL_ACCOUNT` 删除未实现 | 全账号删除留空 | 第 8 批（账号域） |
| 4 | 记忆抽取只取 8 个候选 | 超长对话可能漏掉后段事实 | 观察，若有漏抽再调 `MAX_CANDIDATES` |
| 5 | 额度并发仍无压测 | R-ARC-04 未关闭 | 留到第 8 批一并做 |

---

## 10 下一批

第 7 批：**知识库与媒体 + 真实 JobHandler**。

- 文档上传 → `DOCUMENT_PARSE` → 切块 → `EMBEDDING`（复用本批的向量化骨架）
- 媒体生命周期与 `MEDIA_CLEANUP`
- 知识库检索与记忆检索共用检索层

开工前需注意：本批建立的 `JobQueue` / `async_job` 状态机 / 载荷分派三件套可直接复用，**不要另起一套**；`ck_async_job_type` 已用满 10 个值，第 7 批若要新类型必须先上迁移。

---

## 附：本批命令速查

```bash
# 八组门禁
bash database/scripts/gate_stage6_batch6.sh

# 单独跑冒烟
bash database/scripts/smoke_memory.sh     # PASS=107
bash database/scripts/smoke_worker.sh     # PASS=32

# 停服务 → 打包 → 重启（服务必须停着打包）
bash database/scripts/dev_rebuild.sh

# 只看单测
cd diewei-server && mvn -o -B test
```
