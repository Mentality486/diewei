# 阶段 6 第 5 批验收报告：会话与消息 + SSE 流式 + BYOK

> 批次范围：会话 CRUD 与归档、消息发送/查询/取消/重生成/删除、SSE 流式对话（票据鉴权 + 续传 + 取消感知）、用户自带 Key 的四个端点、额度预扣与结算、真实上游网关接入。
> 验收对象：`diewei-server`（18 个新端点）+ `diewei-gateway`（首个真实实现）+ 两个新冒烟脚本 + 八组门禁。
> 结论：**全部出口条件通过**。`mvn test` **152 个用例**全绿、`smoke_chat.sh` **77 条断言**全绿、`smoke_byok.sh` **48 条断言**全绿、八组门禁 `ALL_GATES_PASSED`。

---

## 1. 本批目标与计划任务

### 1.1 目标

让「打开 App 能真的和一个 Agent 对话」这件事成立——不是返回 Mock，不是返回占位文本，而是真的打到上游模型、真的按 token 扣额度、真的把回复流式吐出来、真的能中途取消。

这是整个项目**第一次产生真实上游调用**。前四批都是「把库里的东西读写正确」，本批开始涉及时间、并发、断线、外部服务不可用这些真正会让系统出问题的地方。

用户本轮给的授权（原文）：**「接真实供应商和网关中转 http://127.0.0.1:3425。按照你的理解先做一版出来。开始实现」**。

### 1.2 开工前的五个问题

| # | 问题 | 结论 |
| --- | --- | --- |
| 1 | `ModelGateway` 只有接口没有实现（R-EXT-01 挂了三批） | 本批写 `DefaultModelGateway` + `OpenAiCompatibleAdapter`，真实发 HTTP |
| 2 | 上游没有 Key、也没有 `platform_secret` 表 | 3425 中转实测**无需鉴权**；平台 Key 只走环境变量，不落库（D-087） |
| 3 | SSE 若强制 Bearer，浏览器原生 `EventSource` 用不了 | 一次性票据 + `AuthorizationFilter` 放行该路径（票据自带主体） |
| 4 | `chat.stream` 是并发型限流策略，但 `RateLimitFilter` 对并发型直接放行 | 1310 由 `ChatStreamService` 用信号量自己实现 |
| 5 | 额度预扣了但用户取消/断线，钱会不会白扣 | 取消与超时都释放预扣；PENDING 超过 5 分钟由 `StaleTurnReaper` 兜底 |

### 1.3 计划交付物

- `diewei-gateway`：`DefaultModelGateway`、`OpenAiCompatibleAdapter`（含 SSE 解析）、`GatewayProperties`、熔断与退避
- `diewei-security`：`AesGcmSecretCipher`（AES-256-GCM）、`AuthorizationFilter` 票据放行
- `diewei-application`：`ChatService` / `ChatStreamService` / `MessageService` / `ConversationService` / `ApiKeyService` / `ModelRouteResolver` / `QuotaService` / `StaleTurnReaper`
- `diewei-domain`：`Conversation` / `Message` / `MessagePart` 实体与三个 Mapper
- `diewei-api`：`ConversationController` / `MessageController` / `StreamController` / `ApiKeyController` + 4 个 DTO
- 迁移：`V9__local_gateway_provider.sql`、`V10__align_signup_grant.sql`
- 测试：4 个单测文件（**59 个新用例**：`OpenAiCompatibleAdapterSseTest` 18 / `ChatServiceRulesTest` 16 / `ConversationCursorRulesTest` 12 / `AesGcmSecretCipherTest` 13）、`smoke_chat.sh`、`smoke_byok.sh`、`gate_stage6_batch5.sh`

### 1.4 实际交付（无删减）

计划项全部完成。额外修复 3 个产品缺陷（§6.1）与 3 个冒烟脚本自身的假断言（§6.2）。

**未做且必须说明的一项**：契约里 `POST /messages/{id}/speech` 与 `GET /messages/{id}/speech` 两个语音合成端点**本批未实现**。原因：TBD-02（ASR/TTS 供应商）至今未定，`model_definition` 里没有任何 TTS 模型可绑定，硬做只能返回假音频——那正是禁令 2/3 禁止的。已登记 §9.1 G1。

---

## 2. 规模

| 维度 | 第 4 批末 | 第 5 批末 | 增量 |
| --- | --- | --- | --- |
| main 文件 | 191 | **228** | +37 |
| main 行数 | 17086 | **21995** | +4909 |
| test 文件 | 11 | **14** | +3 |
| test 行数 | 1596 | **2220** | +624 |
| 单测用例 | 93 | **152** | +59 |
| 端点 | 37 | **55** | +18 |
| 迁移 | 8 | **10** | +2 |

分模块（main）：

| 模块 | 文件 | 行数 | 增量说明 |
| --- | --- | --- | --- |
| diewei-common | 32 | 2591 | `SecretCipher` 端口 |
| diewei-domain | 58 | 4902 | 三个会话实体 + 三个 Mapper |
| diewei-security | 19 | 2141 | `AesGcmSecretCipher`、过滤器改票据放行 |
| diewei-gateway | 10 | 1686 | **从 342 行涨到 1686 行**：首个真实实现 |
| diewei-application | 68 | 7895 | 八个服务类 |
| diewei-api | 33 | 1931 | 四个 Controller + 四个 DTO |
| diewei-worker | 7 | 819 | 未动 |
| diewei-boot | 1 | 30 | 未动 |

本批新增文件 41 个（main 37 + test 4），改动 9 个。

`diewei-gateway` 是本批增长最陡的模块（342 → 1686 行，约 5 倍），因为前四批它只有接口和空实现。

---

## 3. 技术决策

### 3.1 D-085：库存 `OPENAI_COMPATIBLE`，Java 枚举叫 `OPENAI`

库上 `model_provider.protocol` 的取值域是 `OPENAI_COMPATIBLE`（V4 建的 `ck_model_provider_protocol`），而网关侧枚举写作 `ProviderProtocol.OPENAI`。

两边各自保留原名，只在一处做映射（`ModelRouteResolver` 解析库值 → `OpenAiCompatibleAdapter.supports()` 认枚举）。不改库（要新增迁移 + 重算约束，收益是零），也不改枚举名（`OPENAI_COMPATIBLE` 作为 Java 常量名会让人误以为还存在「不兼容」的分支）。

代价是多一个需要维护的映射点，已由单测钉住：`OpenAiCompatibleAdapterSseTest` 断言 `DB_PROTOCOL_OPENAI_COMPATIBLE` 的常量值，改任一侧都会红。

### 3.2 D-086：`partType` 契约有 `CITATION`，库上没有

契约枚举是 `TEXT/IMAGE/AUDIO/FILE/CODE/CITATION`，库上 `ck_message_part_type` 只有前五个。

契约保留 `CITATION`、库不加。理由是**引用角标不是一种 part 类型**：一次回答可以有多个角标，若把它做成 part_type，一条回答就要插多行 part，而它们共享同一段正文。角标的正确落点是 `message_part.metadata` 里的引用数组。

当前批次没有任何代码产出 `partType=CITATION`，故不违反禁令 1（不建空实现）。等知识库批次落地时复核落点。

### 3.3 D-087：3425 网关的实测事实

这些不是设计选择，是**实测结论**，直接决定了一批实现细节：

| 实测项 | 结论 | 影响 |
| --- | --- | --- |
| 鉴权 | **无需鉴权**，不带 `Authorization` 也成功 | `local-gw` 供应商无平台 Key；BYOK 测试走通链路但不代表真有校验 |
| 探活 | `/health` 与 `/status` **都 404** | 只能用 `GET /v1/models`（`ApiKeyService.test()` 与门禁第 8 组都据此） |
| 模型 id | 形如 `provider/model`（`group/never-stuck`） | `upstream_name` 必须存完整 id |
| 推理模型 | `message.content` **可能为 null**，正文在 `reasoning_content`，`finish_reason` 常为 `length` | 适配器必须「推理内容不直接下发，只在 content 为空时兜底为正文」 |
| 未知模型 | HTTP 404 + `magpie knows no model "..."` | 映射 `1604` 且**不重试**（重试一万次还是 404） |

### 3.4 D-088：`user_api_key` 状态，库三值 → 契约三值，语义不同名

库是 `ACTIVE/INVALID/DISABLED`，契约是 `UNVERIFIED/VERIFIED/INVALID`。出口做语义映射：

- `ACTIVE` + `last_verified_at IS NULL` → `UNVERIFIED`
- `ACTIVE` + 有验证时间 → `VERIFIED`
- `INVALID` / `DISABLED` → `INVALID`

**为什么不直接透传**：契约的 `VERIFIED` 表达的是「测过且通过」，而库的 `ACTIVE` 只是「没被禁」。透传会让前端在用户还没点「测试连接」时就显示绿色对勾——**那是对用户撒谎**。

已知缺口：`DISABLED`（管理员禁用）在契约里没有对应值，目前折叠进 `INVALID`，用户看到的文案会是「密钥无效」而不是「已被停用」。登记为遗留。

### 3.5 D-089：注册赠送额度改取套餐而非硬编码 500

第 1 批读 `credit_rule` 的 `cr:signup`（D-062），查不到赠 0。本批接真实计费后实测发现：V6 种子给 `cr:signup` 写的是 500，而 `subscription_plan` 的 FREE 档月额度是 200000。

**500 token 意味着什么**：本批实测一条普通对话消耗 173 输入 + 24 输出 = 197 token，新用户第二句话就 402 额度不足；而且第一轮预扣 `min(2048, 500)` 会把余额整段占住。

决策：注册额度以 `subscription_plan.monthly_token_quota` 为准，`cr:signup` 停用（保留行便于追溯）。`smoke_auth.sh` 与 `smoke_chat.sh` 里原先写死的 500 改为从库读实际值再比。

### 3.6 D-090：`contentFormat` 词表漂移

库 `ck_message_format` 是 `('TEXT','MARKDOWN')`，契约枚举是 `["MARKDOWN","PLAIN"]`——**两个集合只有 `MARKDOWN` 相交**。

出口映射：`TEXT → PLAIN`、`MARKDOWN → MARKDOWN`、null 与未知 → `MARKDOWN` 并 warn。

**为什么不透传**：契约枚举是闭集，前端按 `switch (contentFormat)` 分支渲染；透传出 `TEXT` 会让客户端落进 default 分支。当前库里 115 行全是 `MARKDOWN`，所以透传也看不出问题——**这种「今天恰好不出错」的漂移正是最该现在修掉的**。已由两条单测钉住。

### 3.7 为什么 `ChatStreamService` 自己管并发闸

`chat.stream` 在契约里是 `CONCURRENCY` 型策略，而 `RateLimitFilter` 对并发型**直接放行**——源码注释写明了原因：占用与释放必须配对，过滤器拿不到「流结束」的时刻，也无法在连接被掐断时可靠归还许可。

所以 1310 只能由持有着流的这一层实现：`ConcurrentHashMap<Long, AtomicInteger>` 按用户计数，`acquireSlot` / `releaseSlot` 成对出现，且 `onCompletion` / `onTimeout` / `onError` 三个回调**都必须挂**——缺 `onCompletion` 时连接正常关闭不会归还名额，用户连开 3 次对话后就永久 1310。

### 3.8 为什么 SSE 不给数据库事务

架构约束 I-2 明确禁止。一条流可能挂 10 分钟，期间持续持有数据库连接会把连接池耗尽、并让 MVCC 快照长期不回收。

所以只有「写助手消息状态」那几次短暂操作各自开事务，转发阶段一个事务都不开。`ChatService` 的 `prepare` / `finish` 也因此被拆成两个独立事务。

---

## 4. 验证记录

### 4.1 八组门禁

`bash database/scripts/gate_stage6_batch5.sh` → **`ALL_GATES_PASSED`**

| 组 | 内容 | 结果 |
| --- | --- | --- |
| 1 | `mvn -o -B test` | ✅ **152 用例**（common 26 / domain 9 / security 32 / gateway 18 / application 59 / boot 8） |
| 2 | `mvn -o -B clean package` | ✅ jar **64892547** 字节 |
| 3 | 三个生成器 `--check` | ✅ 112 错误码 / 19 限流策略 / 157 接口 111 错误码 219 schema |
| 4 | `pnpm build` | ✅ 5.67s |
| 5 | `flutter analyze` + `flutter test` | ✅ 零 issue + 2/2 |
| 6 | `smoke_chat.sh` | ✅ **PASS=77 FAIL=0** |
| 7 | `smoke_byok.sh` | ✅ **PASS=48 FAIL=0** |
| 8 | 上游网关连通性 | ✅ `group/never-stuck, workbuddy/hy4flash-free, workbuddy/deepseek-v4.1-flash` |

**第 1 组与第 2 组刻意分开**：`ArchitectureTest` 在 test 阶段看到的是兄弟模块的 `target/classes` 目录，在 package 阶段看到的是 jar，两者可见性不同。阶段 5 踩过「`mvn test` 绿而 `mvn clean package` 红」，所以两道都跑。

**第 8 组为什么单独存在**：第 6/7 组失败时，这一组能立刻区分「代码错了」还是「3425 网关没开」。上游是外部进程，不带这个判别项，每次失败都要先去猜环境。

### 4.2 `smoke_chat.sh`：77 条断言，18 节

| 节 | 验证内容 |
| --- | --- |
| 0~1 | 健康检查、建号建 Agent |
| 2~4 | 会话列表初始为空、创建 201、GET/PATCH、**越权 404** |
| 5~6 | 缺 `Idempotency-Key` → 1013；超长内容 → 1307 |
| 7~8 | **非流式真实调用上游**，助手正文非空 + `promptTokens/completionTokens/latencyMs` 全部 > 0 |
| 9 | 幂等重放：同键返回同一 `assistantMessageId`，库里仍是 2 条 |
| 10 | 列表正序/倒序/`afterSeq` 过滤、`messageCount`/`lastSeq`/`lastMessagePreview` |
| 11 | **流式：拿票据 → 只凭票据消费 SSE（不带 Bearer）** |
| 12 | 票据一次性：重放 → 410 |
| 13 | 取消 PENDING 消息 → 退回预扣；重复取消幂等 |
| 14 | 删 COMPLETED → 1312；删 CANCELLED → 成功；已删 → 1302 |
| 15 | 重生成：产生新 `assistantMessageId` 且正文非空 |
| 16 | 归档 / 归档幂等 / 归档后发消息 1309 / `?archived=true` 能查到 / 取消归档 |
| 17 | 软删后 GET 1301 且行还在；硬删后库里无行 |
| 18 | **额度与审计**：`reserved=0`、`used>0`、`audit_chat=4` |

### 4.3 流式实测的八帧

```
id:1  event:meta    {"messageId":119,"model":"never-stuck","seq":4,"conversationId":45}
id:2  event:delta   {"text":"1"}
id:3  event:delta   {"text":" "}
id:4  event:delta   {"text":"2"}
id:5  event:delta   {"text":" "}
id:6  event:delta   {"text":"3"}
id:7  event:usage   {"inputTokens":202,"outputTokens":29,"estimated":false}
id:8  event:done    {"finishReason":"stop"}
```

`estimated:false` 是这一批最值得看的一个字段——它证明 token 数是**上游返回的真实用量**，不是本地估算。估算计费会让用户在长回复上多付或少付，而这个错误只有在有真实上游时才可能被验证。

### 4.4 `smoke_byok.sh`：48 条断言，11 节

关键几节：

| 节 | 验证内容 |
| --- | --- |
| 3 | 创建 201，`masked=****3456`，`status=UNVERIFIED`，**响应不含明文** |
| 4 | 库里是密文、密文不含明文片段、密文长度远大于明文、`key_last4=3456` |
| 5 | Key 太短 1001 / 供应商不存在 1610 / 重复别名 1608 / 缺 provider 1001 |
| 6 | **test 真打 `/v1/models`**：`VERIFIED`、45ms、3 个模型、`last_verified_at` 非空 |
| 7 | **BYOK 真的能对话**：切 BYOK → 库里 `credential_mode=BYOK` + `user_api_key_id` 指向该 Key → 发消息正文非空 |
| 8 | 删除连带降级：绑定回 `PLATFORM`、`user_api_key_id` 清空、重复删 1609 |
| 9 | 降级后仍能正常对话（平台兜底生效） |
| 10 | 审计只记 hint，**审计里没有明文** |

第 7 节是这一批的核心证据：它证明 BYOK 不是「能存进去」而是「能用起来」——Key 被解密、被塞进上游请求、上游真的认了。

### 4.5 断言背后真正验证了什么

有三条断言值得单独说，因为它们验证的是「机制」而不是「字段」：

1. **`reserved=0`**（第 18 节）：对话完成后预扣必须归零。若某条路径忘记结算，这个数会一直涨，而界面上「可用额度」看起来还正常——直到某天用户发现钱不见了。
2. **票据重放 410**（第 12 节）：票据是一次性的。这不是防重放攻击（票据只活 5 分钟），而是防止「刷新页面时浏览器自动重连」把同一条消息生成两遍。
3. **`audit_chat=4`**（第 18 节）：审计与业务同事务，不是「事后补记」。审计里有的就是真发生了。

---

## 5. 实现要点

### 5.1 SSE 只凭票据鉴权

票据存在的全部理由，就是浏览器原生 `EventSource` 不能设请求头。如果仍然强制 Bearer，前端唯一的出路是把长期 Token 拼进 URL——那会进浏览器历史、代理日志、Referer。

实现上分四处：

- `MessageService.consumeTicket(String)`：只解析不校验主体，**先 `expiringStore.delete` 再解析**（先删才能保证一次性；先解析后删会在解析失败时留下可用票据）
- `ChatStreamService.open(...)`：有 `resumeMessageId` 时 tenantId/userId 必须非空；有 ticket 时主体空则消费票据，否则带主体校验。**归属校验移到拿到主体之后**
- `AuthorizationFilter`：新增 `TICKET_AUTH_PATHS = List.of("/api/v1/conversations/*/messages/stream")`，在 PUBLIC_PATHS 检查后、401 前放行
- `StreamController`：用 `TenantContext.peek()`（可空）而非 `Identity.tenantId()`

### 5.2 取消感知为什么不能每帧查库

一次对话几百个分片，每个分片查一次库就是几百次查询，而其中 99% 的答案是「没取消」。

用「最多每秒查一次」的节流：用户点取消到生效最多晚 1 秒，代价是每条流过百次查询降到十几次。这个取舍写在代码注释里，因为它看起来像「实现得不够及时」，实际上是有意的。

### 5.3 `seq` 为什么不能用 `SELECT MAX(seq)+1`

`conversation.last_seq` 在 `ConversationMapper.lockOwned` 里已被 `FOR UPDATE` 锁住，所以「读 last_seq → +1 → 写回」在事务内是串行的。

改成 `SELECT MAX(seq)+1` 的话，两个并发请求会读到同一个 max，然后插两条同 seq 的消息——而 `ux_message_conversation_seq` 唯一索引会让其中一个报 500，用户看到的是「发送失败」而不是「请稍后重试」。

### 5.4 额度预扣的重试逻辑

`QuotaService.reserve` 用 `version_no` 乐观锁 + `WHERE total_granted - used - reserved >= amount`，冲突表现为 0 行受影响，本类重读重试（最多 3 次）。

**不用 MyBatis-Plus 的 `@Version` 插件**：它只对 `updateById` 生效，而这里需要把「够不够」和「版本对不对」放进同一条 WHERE 才有原子性。分成两步查再更新，中间窗口足够让两个请求都通过余额检查。

### 5.5 预扣的释放路径有三条

这是本批最容易漏的地方。预扣发生在 `prepare`，而它之后有三条出口：

1. 正常完成 → `finish` 里结算
2. 用户取消 → `MessageService.cancel` 里 `releaseReservation`
3. 进程崩溃/断线不取消 → `StaleTurnReaper` 每分钟扫一次 PENDING 超过 5 分钟的消息

第 3 条容易被忘掉，忘了的后果是「服务重启时正在生成的对话永久占着额度」。`releaseReservation` 的实现有个细节：助手消息的幂等键是 `<userKey>:assistant`，所以要反推 `"chat:" + prefix` 才能拿到用户的预扣流水。

### 5.6 `StaleTurnReaper` 的抢占

多实例部署时两个实例可能同时扫到同一条 PENDING。用 `transitionStatus(PENDING → FAILED)` 抢占：0 行受影响就跳过。这样不需要分布式锁。

### 5.7 熔断与重试的边界

| 上游状态 | 映射 | 是否重试 |
| --- | --- | --- |
| 404 未知模型 | `1604 MODEL_NOT_AVAILABLE` | **否**（重试还是 404） |
| 429 限流 | `1601 MODEL_READY_LIMITED` | 是（带退避） |
| 401 / 402 | `1601 APIKEY_INVALID` | **否**（Key 错了，重试也是错） |
| 5xx | `1606` 上游错误 | 是 |
| 连接失败 / 超时 | `1603` 上游不可达 | 是 |

「不重试」的三条与「重试」的两条分开判定，写在 `OpenAiCompatibleAdapter.toUpstreamException` 里，单测覆盖了 6 种情况。

### 5.8 为什么 `SendMessageRequest` 去掉了 `content` 的 `@Size`

`@Size(max=8000)` 在 `@Valid` 阶段就拦成 `1001`，而契约给该端点定义的是 `1307 MESSAGE_TOO_LONG`。

1001 的语义是「参数格式不对」，1307 是「内容太长」。前端拿到 1001 会去高亮字段格式，拿到 1307 才知道该提示「你的消息太长了」。长度判定交给 `ChatService.validateContent`。

---

## 6. 缺陷与修正

### 6.1 三个产品缺陷（全部由单测抓出）

| # | 缺陷 | 根因 | 后果 | 修法 |
| --- | --- | --- | --- | --- |
| 1 | **SSE usage 静默丢失** | `parseSseFrame` 收到 `finish_reason` 立即收尾；而官方 OpenAI 的 `stream_options.include_usage` 把 usage 放在 **finish_reason 之后的独立尾帧**（`choices: []`） | 真实用量被丢弃 → 整条消息退化成估算计费 | 只在已拿到 usage 时提前收尾，否则继续读到 `[DONE]`/EOF |
| 2 | **反射辅助方法吞掉被测异常** | 两个测试文件的 `invoke` 用 `catch (ReflectiveOperationException)` 包装 | 「游标非法应 1001」「缺幂等键应 1013」永远断言不到真实错误码（实际抛的是 `IllegalStateException`） | 先 `catch (InvocationTargetException)`，`cause instanceof RuntimeException → throw` |
| 3 | **`contentFormat` 词表漂移** | 直接透传库值 `TEXT/MARKDOWN`，契约是 `MARKDOWN/PLAIN` | 库里一旦写入 `TEXT`，响应就冒出契约外枚举 → 前端落进 default 分支 | 出口映射 + 2 条单测钉住（D-090） |

**第 1 条最值得记**：它只有在「上游把 usage 放尾帧」时才会暴露，而本机 3425 网关恰好是「塞在终止帧里」。如果不是单测里造了官方格式的帧，这个缺陷会一路带到生产，表现是「计费比实际少一点」——一个没人会主动去查的现象。

失败用例原文：`usageOnlyFrameIsAttachedToTerminalChunk:152 终止帧必须带 usage ==> expected: not <null>`。

### 6.2 三个冒烟脚本自身的假断言

| # | 现象 | 根因 | 教训 |
| --- | --- | --- | --- |
| 1 | 取消消息返回 `1001`「不支持的请求方法」 | curl **漏了 `-X POST`**，发的是 GET → 405 | **看到 1001 先确认 HTTP 方法**：在这种场景下它指的是「方法不对」而不是「参数不对」 |
| 2 | 重生成后助手消息停在 PENDING、正文空 | 契约里 regenerate **没有 `stream` 字段**（一律走流式），脚本没消费返回的票据 | 返回了票据就必须消费掉，否则消息永远不结束、预扣不退 |
| 3 | 「重复取消应 1303」 | 契约 `api_endpoints.py:490` 的 idem 明写「已取消再取消返回当前状态（幂等）」 | 断言要对着契约写，不能凭「状态机直觉」写 |

第 3 条改成了两条断言：`重复取消幂等 code=0` + `重复取消仍 CANCELLED`。

另外 `jget` 拿不到值返回字符串 `"None"`，拼进 URL 得到 `/messages/None/cancel` → 1001，指向完全无关的原因。已用 `[ -n "$X" ] && [ "$X" != "None" ]` 包住。

### 6.3 改注释触发 Flyway 校验和失败

改 `V9`/`V10` 注释（把决策编号从 D-082/D-084 更正为 D-087/D-089）后重启报：

```
Migration checksum mismatch for migration version 9
-> Applied to database : 556426803
-> Resolved locally    : -879333562
```

处理：V9/V10 是第 5 批新增、**尚未 git 提交（未交付任何环境）**的迁移，故「已交付只增不改」不适用于它们。用 `database/scripts/flyway_repair.sh` 删掉这两条历史后重放。两脚本均幂等（`ON CONFLICT DO NOTHING` / 纯 UPDATE），重放后 `local-gw` 供应商仍 1 行、模型仍 3 行，无翻倍。

**教训：交付后再改内容必须新建 V11，不能再用这个脚本。**

### 6.4 构建陷阱

| 现象 | 根因 | 处置 |
| --- | --- | --- |
| `package com.diewei.security.filter does not exist` 但 class 文件都在 | clean 后首次编译的时序问题 | 重跑即过，已固化到 `dev_rebuild.sh` |
| 请求线程静默消失、curl 拿 `HTTP=000` | **服务运行中打包**，fat jar 懒加载类抛 `ClassNotFoundException`（曾用 `/proc/PID/fd` 证实 fd 指向 `...jar.original (deleted)`） | `dev_rebuild.sh` 强制「先停服务再打包」 |

### 6.5 决策编号冲突

第 5 批代码/迁移里引用的 D-080~D-084 **已被更早条目占用**（D-080 worker 平台线程 / D-081 SecurityConfig 条件装配 / D-082 gate_ac_p5_09 / D-083·D-084 agent_setting）。

`DECISION_LOG.md` 只追加不改，故第 5 批五个新决策顺延为 **D-085~D-089**（本轮另补 **D-090**，共六条），并用一次性脚本批量修正全部引用（`ModelRouteResolver:41`、`OpenAiCompatibleAdapter:54`、`MessagePartView:7`、`MessagePart.java:16`、`ApiKeyService:37,303`、`V9` 9 处、`V10`、`AuthService:191`、两个冒烟脚本等）。该脚本已完成使命并删除，仓库里不保留一次性工具。

**这是第三次出现编号冲突**（第 2、4 批各补过一次）。根因是「先写代码注释、后写决策日志」的顺序。后续批次应**先登记决策编号再写代码**。

**连带踩到的坑**：改 `V9`/`V10` 里的编号注释触发了 Flyway 校验和不匹配（`Migration checksum mismatch for migration version 9 / Applied to database : 556426803 / Resolved locally : -879333562`）。因这两个迁移**尚未提交、未交付任何环境**，用 `flyway_repair.sh` 删掉历史行后重放；两脚本本身幂等（`ON CONFLICT DO NOTHING` / 纯 UPDATE），重放后 `local-gw` 供应商仍 1 行、模型仍 3 行，没有翻倍。**交付后再改内容必须新建 V11，不能再用这个办法。**

---

## 7. 质量自检（对照 AGENTS.md §5 十条禁令）

| # | 禁令 | 自检 |
| --- | --- | --- |
| 1 | 不建空文件冒充完成 | 41 个新文件每个都有实际逻辑；`CITATION`（D-086）与 speech 两端点**明确未做并登记**，没有留空壳 |
| 2 | 不用假数据 | 77 + 48 条断言全部真实打接口、真实落库、**真实打上游**。唯一直插库的是「越权测试用的第二个账号」，脚本注释已说明 |
| 3 | 不用 Mock 冒充模型调用 | 上游是真实 3425 网关，`estimated:false` 证明 token 数来自上游 |
| 4 | 不构建就声称完成 | `mvn clean package` 实跑，jar 64892547 字节 |
| 5 | 不测试就声称通过 | 152 单测 + 125 条冒烟断言 |
| 6 | 不硬编码密钥 | 冒烟从 `docker/.env` 读并 export；`.env.example` 的 `AES_MASTER_KEY` 改为留空并说明「留空则 BYOK 关闭」；平台 Key 只从环境变量读 |
| 7 | 不跳过权限校验 | 会话/消息全部 `requireOwned(id, tenantId, userId)`；BYOK Key 查归属；**SSE 的归属校验在拿到主体之后**（只带票据时也不能跳过） |
| 8 | 不吞异常 | 三个真实缺陷中两个就是「吞掉异常导致断言失真」，已修；生产代码只有两处刻意 catch（SSE 写失败置 `broken`、`logMail` 吞发送失败）且都有注释说明理由 |
| 9 | 不未经确认改产品边界 | 18 个端点全部来自契约；speech 两端点未做并登记；`contentFormat` 词表映射是出口适配，未改库也未改契约 |
| 10 | 不确定的第三方能力标待验证 | 3425 的实测事实全部写进 D-087；`/health` 404 这种「不符合惯例」的结论有实测命令为据 |

---

## 8. 出口条件逐条核对

| 条件 | 状态 | 证据 |
| --- | --- | --- |
| 18 个端点全部可用 | ✅ | 冒烟 125 条断言，含 1013/1301/1302/1303/1304/1305/1307/1309/1310/1312 |
| 真实上游调用产生真实回复 | ✅ | 正文非空 + `promptTokens>0` + `latencyMs>0` + `estimated:false` |
| SSE 五事件齐全（meta/delta/usage/done/error） | ✅ | 八帧实测，`error` 只在失败路径出现 |
| 只凭票据可开流 | ✅ | 冒烟第 11 节刻意不带 Bearer |
| 票据一次性 | ✅ | 重放 410 |
| 心跳与续传 | ✅ | 15s 注释行 + `stream:{id}` 缓冲 1 小时 + `Last-Event-ID` |
| 取消能生效且退回预扣 | ✅ | 取消后 CANCELLED + `reserved=0` |
| 额度预扣/结算正确 | ✅ | `used>0` 且 `reserved=0`；取消路径与超时路径都释放 |
| BYOK 端到端可用 | ✅ | 建 Key → 测试 → 切 BYOK → 真对话 → 删除降级 → 仍能对话 |
| 密钥明文不出接口 | ✅ | 响应不含明文、库里是密文、审计只记 hint |
| 越权不泄露存在性 | ✅ | 不存在与越权同为 1301 / 1302 / 1609 |
| 单测覆盖新逻辑 | ✅ | **59 个新用例**（gateway 18 / security 13 / application 28） |
| 八组门禁 | ✅ | `ALL_GATES_PASSED` |
| 两个冒烟全绿 | ✅ | 77/77 + 48/48 |

---

## 9. 缺口与风险

### 9.1 本批遗留

| # | 缺口 | 影响 | 计划 |
| --- | --- | --- | --- |
| G1 | `POST`/`GET /messages/{id}/speech` 未实现 | 语音合成不可用 | TBD-02 供应商确认后（需 TTS 模型进 `model_definition`） |
| G2 | `DISABLED` 状态折叠进 `INVALID` | 被管理员禁用的 Key 显示「密钥无效」而非「已停用」 | 后台管理批次（D-088） |
| G3 | 续传窗口只有 1 小时 | 超过 1 小时只能回落 `GET /messages/{id}` 取终态 | 阶段 7 评估是否延长 |
| G4 | 并发闸是单实例内存计数 | 多实例部署时每实例各限 3 条，实际可到 3×N | 阶段 8 换 Redis 计数 |
| G5 | `StaleTurnReaper` 的 5 分钟阈值是经验值 | 上游极慢（>5 分钟）时可能误判 | 观察真实分布后调整；当前 3425 实测 3~10 秒 |
| G6 | `partType=CITATION` 无产出路径 | 契约有、库里没有（D-086） | 知识库批次 |
| G7 | 熔断器参数未压测 | 50% 失败率 / 10 次最小调用 / 20 次窗口是经验值 | 阶段 7 故障注入 |
| G8 | 无 `platform_secret` 表 | 平台 Key 只能走环境变量，后台改不了 | 后台管理批次 |

### 9.2 关于 G4 的说明

`ChatStreamService` 的并发闸用 `ConcurrentHashMap<Long, AtomicInteger>` 单实例内存计数。这在当前形态（模块化单体、单实例）下是正确且最简单的。

但阶段 8 上多实例时它会失效：3 个实例各自允许 3 条，用户实际能开 9 条。这不是 bug，是**已知的部署约束**，已写进代码注释与本节。换成 Redis 计数不难（`INCR` + TTL + 心跳续期），但会引入「实例崩溃后计数不释放」的新问题，所以留到确实需要多实例时再做。

### 9.3 风险变化

| 风险 | 变化 |
| --- | --- |
| **R-EXT-01 模型网关无实现** | ✅ **已关闭**：`DefaultModelGateway` + `OpenAiCompatibleAdapter` 1332 行，真实打上游成功 |
| R-EXT-02 上游不可达无降级 | 部分缓解：错误映射 1603/1606/1601/1604 完整，熔断已实现，但**无 fallback 模型切换**（`fallback_model_id` 列存在但未使用） |
| R-SEC-02 BYOK 密钥泄露 | ✅ **已收口**：加密落库、明文不出接口、审计只记 hint、`toString` 脱敏。新增确认点：`AesGcmSecretCipher` 未配置时抛 `IllegalStateException` 而不是静默降级 |
| R-ARC-04 额度并发 | 部分缓解：乐观锁 + 重试 + 触发器重算。**未压测** |
| 新增：`AES_MASTER_KEY` 轮换 | 密文头有版本字节（当前 1），但**换钥流程未实现**——换钥后旧密文全解不开，所有 BYOK 用户需要重填 Key。已登记 |
| 新增：SSE 长连接占用 | 10 分钟上限 + 15s 心跳 + 虚拟线程。未在 200 并发下验证 |

### 9.4 关于 `AES_MASTER_KEY` 的处理（值得单独说）

原 `.env.example` 里写的是 `AES_MASTER_KEY=change-me-32-bytes-base64-encoded-key=`（38 字符）。这串东西**看起来像 base64**，实际解码后不是 32 字节，所以 `AesGcmSecretCipher` 会判定「未配置」，BYOK 全线返回 1612。

问题在于**报错文案指向了错误的原因**：用户以为要修格式，实际是要生成一个真密钥。

已改为留空 + 注释说明：

```
# 生成：openssl rand -base64 32   （得到 44 字符，解码后 32 字节）
# 留空时服务照常启动，但 BYOK 相关接口一律返回 1612（BYOK_NOT_ENABLED）。
```

同时 `smoke_byok.sh` 开头会检查长度 < 43 就 FATAL 并提示生成命令，而不是让用户看到一堆 1612。

---

## 10. 下一批

**第 6 批：记忆与用户认知**（`agent_memory` / `memory_conflict` / `memory_deletion_task`），以及按 D-070 推迟的 `POST /personas/generate`。

第 6 批的第一件事是 `POST /personas/generate`——它当初被推迟的理由是「`ModelGateway` 只有接口无实现，硬做就是造假」。现在网关通了，这条理由消失了。

开工前需确认：

1. **`POST /personas/generate` 的提示词策略**：生成人格要用哪套系统提示？是否要限制输出长度与字段（人格是结构化 JSON，不是自由文本）？
2. **记忆抽取的触发时机**：每轮对话后异步抽，还是定期批量抽？前者实时但成本高，后者便宜但记忆滞后。
3. **记忆待确认阈值 0.75**（`docs/TODO.md` 产品侧待决策）：这个值决定「哪些记忆需要用户确认」，直接影响用户体验。

---

## 附：本批命令速查

```bash
# 编译（必须在 diewei-server/ 下）
cd diewei-server && mvn -o -DskipTests clean package

# 单测
mvn -o -B test

# 重建并重启（内部先停服务，顺序不可换）
bash database/scripts/dev_rebuild.sh

# 两个冒烟（自动起 18099 端口、自建账号、跑完自停）
bash database/scripts/smoke_chat.sh
bash database/scripts/smoke_byok.sh

# 八组门禁
bash database/scripts/gate_stage6_batch5.sh

# 上游网关自检（3425 没有 /health）
curl -s http://127.0.0.1:3425/v1/models | python3 -m json.tool
```
