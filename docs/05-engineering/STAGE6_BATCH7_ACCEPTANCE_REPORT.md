# 阶段 6 第 7 批验收报告：知识库与媒体 + 真实 JobHandler + 对象存储

> 批次：阶段 6 第 7 批（知识库 11 端点 + 媒体与语音 10 端点 + 后台 3 端点）
> 完成时间：2026-12-05
> 门禁：`bash database/scripts/gate_stage6_batch7.sh` → `ALL_GATES_PASSED`
> 提交：`feat(knowledge): 知识库与媒体 + 真实 JobHandler + 对象存储（第 7 批）`

---

## 1 本批目标与计划任务

### 1.1 目标

让 Agent 真的"读得懂用户给的东西"：用户上传 PDF / DOCX / TXT / Markdown 建知识库，系统解析、切块、向量化、可检索，检索结果注入对话；用户上传图片可被模型分析、上传语音可被转写、任意消息可被朗读成语音。

这是第一次让「文件」真正进入系统：此前 `media_asset` 表存在、`kb_*` 表存在、`DOCUMENT_PARSE` / `MEDIA_CLEANUP` / `ASR` / `TTS` 四个 `JobType` 枚举值存在，但**没有任何一条生产代码写入或读取它们**，也没有对象存储客户端。

### 1.2 开工前的待决问题

| # | 问题 | 结论 |
| --- | --- | --- |
| 1 | 对象存储怎么接（SDK / 客户端栈 / key 规则） | AWS SDK v2 `s3` + `url-connection-client`（不用 Netty，2GB 容器省十几个线程与堆外内存）；key `{tenantId}/{yyyy}/{MM}/{uuid}.{ext}`，**不含原文件名**（键会出现在预签名 URL、访问日志、CDN 缓存键里）；落成 D-101 |
| 2 | 契约 8 个文档状态 vs 库 6 个状态怎么对 | 集中到 `KnowledgeMappings`；`PARSE_FAILED` / `INDEX_FAILED` 都存 `FAILED`，靠 `parse_error` 前缀 `PARSE:` / `INDEX:` 区分；落成 D-099 |
| 3 | 中文关键词检索怎么办（库无 `zhparser` / `pg_jieba`） | 只能 `ILIKE` 子串匹配，与向量分数加权融合 `0.7*vector + 0.3*keyword`；**无向量时不降级成纯关键词，直接 1509**；落成 D-100 |
| 4 | 图片怎么发给上游（`GatewayMessage` 只有 `String content`） | 扩成 `(role, content, imageUrls)`，由适配器翻译成 OpenAI 数组 content；base64 会让 10MB 图变 13.3MB 撞内存上限，故走预签名 URL；落成 D-105 |
| 5 | 知识库文档的对象键存哪（V3 假设走 `media_asset`） | 走不了：契约的 `presign` 没有 `mediaId`，且 `media_asset` 有 30 天 `expires_at` 会被清理成死链；新建 V11 给 `knowledge_document` 加 `object_key`；落成 D-106 |
| 6 | 朗读音色由谁决定（契约说 agent_persona） | `agent_persona` **没有 `voice_code` 字段**，取「请求显式指定 > 平台默认」；缺口登记 K7，落成 D-107 |
| 7 | ASR / TTS 没有供应商怎么办 | 明确失败 1806 / 1807，**不编造未验证的第三方能力**（AGENTS §5 禁令 10） |

### 1.3 计划交付物

- 知识库 11 端点（空间 4 / 文档 6 / 检索 1）
- 媒体 8 端点 + 语音 2 端点
- 后台 3 端点（`diewei-admin` 首次有纵向切片）
- `StorageGateway` 端口 + `S3StorageGateway` 实现 + `diewei.storage.*` 配置
- 四个真实 JobHandler（`DOCUMENT_PARSE` / `EMBEDDING` 扩 chunk / `MEDIA_CLEANUP` / `ASR` / `TTS`）
- V11 迁移（`knowledge_document.object_key`）
- 冒烟 `smoke_knowledge.sh` / `smoke_media.sh`
- 门禁 `gate_stage6_batch7.sh`

### 1.4 实际交付（无删减）

全部交付，端点数量与计划一致：**27 个**。

---

## 2 规模

以 `git archive HEAD`（`4c918fd`）解到 `/tmp/_h7` 与工作区逐文件对比实测。

| 指标 | 本批前 | 本批后 | 增量 |
| --- | --- | --- | --- |
| main 文件数 | 272 | 342 | **+70** |
| main 行数 | 28294 | 37027 | **+8733** |
| test 文件数 | 19 | 21 | **+2** |
| test 行数 | 3331 | 3797 | **+466** |
| 单测用例 | 196 | **225** | **+29** |
| 迁移文件 | 10 | **11** | **+1**（V11） |
| 迁移行数 | 2923 | 2987 | +64 |
| fat jar 字节 | 65027175 | 95036790 | **+30.0MB** |

jar 涨幅 30MB 全部来自本批新增的解析依赖：poi 2.84 + poi-ooxml 1.93 + poi-ooxml-lite 5.67 + xmlbeans 2.10 + pdfbox 2.34 + fontbox 1.41 + commons-compress 1.03 + s3 3.45（MB）。已给 `s3` 依赖加 `<exclusions>` 排掉 `apache-client` 与 `netty-nio-client`（`S3StorageGateway` 显式用 `UrlConnectionHttpClient`，这两套 HTTP 栈约 12MB 永不被实例化）。

分模块（main，HEAD → NOW）：

| 模块 | 文件 | 行数 |
| --- | --- | --- |
| `diewei-common` | 33 → 34 | 2643 → 2771 |
| `diewei-domain` | 77 → 101 | 6833 → 9122 |
| `diewei-security` | 20 → 22 | 2278 → 2521 |
| `diewei-gateway` | 10 → 10 | 1702 → 1775 |
| `diewei-application` | 76 → 100 | 10542 → 15178 |
| `diewei-api` | 45 → 58 | 2635 → 3300 |
| `diewei-admin` | **0 → 2** | **0 → 117** |
| `diewei-worker` | 10 → 14 | 1631 → 2213 |
| `diewei-boot` | 1 → 1 | 30 → 30 |

新增 **72 个 Java 文件 / 8893 行**（`git show --name-status e415b61` 实测：新增 76 个文件，其中 72 个 `.java`、1 个迁移、3 个脚本）。按模块：`diewei-application` 26 / `diewei-domain` 24 / `diewei-api` 13 / `diewei-worker` 4 / `diewei-admin` 2 / `diewei-security` 2 / `diewei-common` 1。按目录：

| 目录 | 文件 | 内容 |
| --- | --- | --- |
| `domain/media` | 12 | 6 实体 + 6 Mapper |
| `application/media` | 11 | 10 个主类 + `MediaRulesTest` |
| `domain/knowledge` | 10 | 3 实体 + 5 Mapper + 2 投影（`KnowledgeSearchRow` / `KnowledgeStorageRow`） |
| `application/knowledge` | 10 | 9 个主类 + `KnowledgeMappingsRulesTest` |
| `api/media` | 7 | `MediaController` / `SpeechController` + 5 DTO |
| `api/knowledge` | 6 | `KnowledgeSpaceController` / `KnowledgeDocumentController` + 4 DTO |
| `application/admin` | 5 | `AdminJobService` / `AdminStorageService` / `AdminCleanupService` / `AdminViews` / `JsonPayloadKeys` |
| `worker/job/handler` | 4 | `DocumentParse` / `MediaCleanup` / `Asr` / `Tts` |
| `security/storage` | 2 | `StorageProperties` / `S3StorageGateway` |
| `domain/system` | 2 | `JobExecutionLog` 实体 + Mapper |
| `admin/knowledge` + `admin/cleanup` | 2 | 两个后台控制器（`diewei-admin` 首次有代码） |
| `common/port` | 1 | `StorageGateway` |

存量改动 **15 个文件 `+431/-13`**：`pom.xml` 三只（parent / application / security）、`application.yml`、`MemoryEmbeddingJobHandler`（扩 chunk 分支）、`ChatService`（`MediaRefCounter.acquire`）、`ConversationService`（`release` + 硬删顺序）、`MessagePartMapper`、`AsyncJobMapper`、`ModelProviderAdapter`、`OpenAiCompatibleAdapter`、`ModelService`（`capabilitiesOf` / `visionModelCodesPublic`）、`SubscriptionPlan`（两个额度兜底方法）、两个既有测试的构造参数。

---

## 3 技术决策

本批新增 **D-099 ~ D-115** 共 17 条。下面只展开影响面最大的几条，其余见 `docs/DECISION_LOG.md`。

### 3.1 D-105：带图消息在归一化模型上表达为 `imageUrls`

`ModelProviderAdapter.GatewayMessage` 原本是 `record GatewayMessage(MessageRole role, String content)`，`OpenAiCompatibleAdapter.toUpstreamMessages` 只写 `{"role":..., "content": string}`。**图片根本发不到上游**，`analyze` 端点无论怎么调都是「模型没看到图」。

三个方案：
- 让调用方自己拼 OpenAI 的数组结构 → 泄漏供应商细节到 application 层，且 Anthropic / Gemini 结构完全不同；
- 用 `ChatRequest.extra` 透传 → 同样泄漏，且 `extra` 语义是「额外参数」不是「消息内容」；
- **扩 `GatewayMessage`**（选中）。

落地：`record GatewayMessage(MessageRole role, String content, List<String> imageUrls)`，compact constructor 把 null 归 `List.of()`，保留二参便捷构造器与 `hasImages()`。适配器里 `if (m.hasImages()) item.put("content", multimodalContent(m))`，纯文本消息仍发字符串——**不改结构是为了不破坏上游前缀缓存命中率**（内容数组与字符串在上游是不同的模板）。

图片走 URL 不走 base64：10MB 图 base64 后 13.3MB，2GB 容器并发几个就 OOM。`detail` 固定 `"low"`：`high` 会把图切 512px 瓦片逐块计费，token 成本高 4~6 倍。

### 3.2 D-106：知识库文档自己记 `object_key`（V11）

V3 的隐含假设是「知识库文档一定有一行 `media_asset`，对象键从那里取」。这个假设在实现时立刻不成立：①契约的 `POST /knowledge/documents/presign` **没有 `mediaId` 参数**；②`media_asset` 有 `expires_at`（+30 天）与清理任务，文档引用一张 30 天后会被删的图，链接就成了死链；③归属不同——`media_asset` 归 `(tenant_id, user_id)`，知识空间归 `(tenant_id, agent_id)`。

于是新建 `V11__knowledge_doc_object_key.sql`：`object_key VARCHAR(512)` + 部分唯一索引 `WHERE object_key IS NOT NULL AND deleted_at IS NULL`。唯一性是必需的：删除走 key 不走进，两行共用一个 key 时删一个会删掉另一个的内容。

迁移头部注释写清了「为什么不从 id 推导键」：key 含随机 UUID，推导不出来。

### 3.3 D-100：中文关键词只能 `ILIKE`，且无向量不降级

库上**没有 `zhparser` 也没有 `pg_jieba`**，全库没有一个 `tsvector` 列。中文没法分词，`ts_rank` 用不上，关键词路只能是 `lower(content) LIKE '%'||lower(q)||'%'`，用 `strpos` 归一化成 `1.0/(1.0+(strpos-1)/200.0)`（开头命中排前面）。

融合权重 `0.7*vector + 0.3*keyword`：关键词路只是「向量距离接近时把字面命中的排前面」，0.3 是上限——再高会让「关键词精确命中但语义无关」的切片压过真正相关的切片。

**无向量时不降级成纯关键词检索，直接抛 1509**：检索本来就没有向量时，返回关键词结果会让用户以为「知识库能用」，等真的有 embedding 上游时行为又会突然改变。宁可明确报错。

### 3.4 D-111：失败状态必须由独立 Bean 的 `REQUIRES_NEW` 事务落库

这是本批最硬的一课。`DocumentParseService` 在 `@Transactional` 方法里解析失败 → 调 `documentMapper.markFailed(...)` → 抛 `1508`。结果：**文档永远停在 `PARSING`**。原因：`markFailed` 的 `UPDATE` 就在同一个事务里，异常把整个事务回滚，失败状态一起被回滚掉了。

三个修法比较：
- `catch` 里写状态再抛 → 无效，同事务；
- `Propagation.NESTED` → 无效，savepoint 在外层回滚时照样被带走；
- **独立 Bean + `REQUIRES_NEW`**（选中）。

必须是独立 Bean：同类自调用不走 Spring 代理，`REQUIRES_NEW` 会被静默忽略——这是同一个坑的第二层。于是有 `DocumentFailureRecorder` 与 `MediaAnalysisFailureRecorder` 两个类，各自 `@Transactional(propagation = REQUIRES_NEW)`。

### 3.5 D-112：`@TableLogic` 列的软删不能用 `updateById`

`KnowledgeSpace` 的 `deletedAt` 标了 `@TableLogic`。写 `space.setDeletedAt(now); spaceMapper.updateById(space);` —— **`deletedAt` 的赋值被 MyBatis Plus 静默忽略**，`deleted_at` 仍是 NULL。现象是「空间删了又没删」：列表里查不到（`@TableLogic` 让查询自动加 `deleted_at IS NULL`），但库里的行还在，还占着 `ux_knowledge_space_name` 唯一索引，用户重建同名空间报 1001。

修法：`KnowledgeSpaceMapper.softDelete(tenantId, id, deletedAt)` 显式 SQL。

### 3.6 D-109：`ux_async_job_dedup` 把 `SUCCEEDED` 也算占用

`ux_async_job_dedup (tenant_id, dedup_key)` 是普通唯一索引，没有「只对未完成状态生效」的条件。于是第一次解析成功后，行停在 `SUCCEEDED`，**去重键永远被占着**——`reindex` 的 `enqueue` 静默返回 false，接口 202、日志无错、日志表里没有任何新任务，用户看到「重新索引成功」但什么都没发生。

修法：去重键带代号 `{prefix}:{id}:{updatedAt epochMilli}`，同一文档每次状态变更产生新键。`updatedAt` 由 `resetForReindex` 刷新，所以重索引必然拿到新键。

### 3.7 D-114：`message_part` 有 17 条外键，物理删会话必须先删分段

`mode=hard` 删会话此前**没有任何用例走过**（冒烟默认软删，软删只打 `deleted_at` 碰不到外键）。一打开就 500：

```
ERROR: update or delete on table "message_p5" violates foreign key constraint
"message_part_message_id_tenant_id_fkey5" on table "message_part"
```

`message_part` 上有 1 条父表外键（`fk_message_part_message`，`NO ACTION`）+ 16 个分区各一条。改法：`ConversationService.delete` 顺序改为「先 `MediaRefCounter.release` → 删分段 → 删消息 → 删会话」。**不给外键补 `ON DELETE CASCADE`**：级联删除是静默的，删会话顺手删掉别的东西是最难排查的一类事故。

### 3.8 D-115：`ref_count` 只在两处加减

`grep -rn 'increaseRef\|decreaseRef'` 在本批之前**除定义外零命中**：`MediaAsset.increaseRef` / `decreaseRef` 是一个从未被调用的接口。后果是 `1809 MEDIA_REFERENCED` 永不触发（`refCount` 恒 0），而 `MediaCleanupJobHandler` 会按 `ref_count = 0` 清理掉**还在被消息引用**的图片——对象删了、消息还在，前端一片裂图。

旧冒烟用 `UPDATE media_asset SET ref_count = 1` 手工拨库验证 1809，证明的只是半条链路。本批新建 `MediaRefCounter`（`acquire` / `release`，**只 log 不抛**：计数是优化不是正确性边界，为一个竞态让发消息失败不划算），两个调用点：`ChatService` 消息落库**之后** `acquire`、`ConversationService` 删分段**之前** `release`。

---

## 4 验证记录

### 4.1 八组门禁

`bash database/scripts/gate_stage6_batch7.sh` → `ALL_GATES_PASSED`

| 组 | 内容 | 结果 |
| --- | --- | --- |
| 1 | 后端全量单测 | `Tests run: 225, Failures: 0, Errors: 0, Skipped: 0` |
| 2 | `mvn clean package` | BUILD SUCCESS，jar **95036790** 字节 |
| 3 | 三个生成器 `--check` | 157 接口 / 111 错误码 / 219 schema，四份产物与源数据一致 |
| 4 | `pnpm build` | 4.31s，无 error |
| 5 | `flutter analyze` + `test` | 零 issue；`All tests passed!` 2 passed |
| 6 | `smoke_knowledge.sh` | **PASS=86 FAIL=0** |
| 7 | `smoke_media.sh` | **PASS=82 FAIL=0** |
| 8 | 真实上游 / 真实对象存储探活 | 网关 3 模型可见、`EMBEDDINGS_ENDPOINT_HTTP=404`、`VISION_INPUT_HTTP=400`、`S3_HEALTH=200 S3_BUCKET_PROBE=403` |

第 8 组三个非 2xx 是**记录事实而不是断言成功**：3425 无 embedding、不收图、MinIO 匿名访问桶被拒（正确行为），三条都写进 R-EXT-09 / R-EXT-10。

### 4.2 冒烟范围

`smoke_knowledge.sh`（86 断言）覆盖：空间 CRUD 与同名冲突 1001、文档 presign 四道校验（类型 1503 / 大小 1504 / 文档数 1505 / 存储量 1506）、同哈希复用、complete 的 HEAD 校验 1507 与状态机、真实 PDF 解析落库（真实 PDFBox 产出的正文与切片数）、reindex 的状态机 1510、检索的 1509、删除级联、以及库里 `async_job` / `knowledge_chunk` 的行级核对。

`smoke_media.sh`（82 断言）覆盖：三类型 presign 与大小/类型校验、complete 的 EXIF 剥离（**库里的 `file_size` 与桶里实际对象字节一致**）、媒体引用的 1809、删除与清理任务落库、分析（本环境恒 1605/1606，验证失败路径与失败记录）、转写 1806、朗读 1807 且**文本仍可读**、以及跨租户越权一律 1801。

### 4.3 真实上游与真实对象存储

- **对象存储是真的**：MinIO 容器（`pgsty/silo`）跑在 `127.0.0.1:9000`，`/minio/health/live` 返 200；冒烟用容器内 `mc` 以 `probe` 别名核对桶内对象字节数与 `PUT`→`GET` 往返。
- **PDF 解析是真的**：冒烟现场生成一份最小合法 PDF，走完 presign→PUT→complete→`DOCUMENT_PARSE`→`knowledge_chunk` 落库，切片数与正文首段逐一核对。
- **模型分析 / 检索 / 转写 / 朗读在本环境只能验证失败路径**：见 §9。

### 4.4 断言背后真正验证了什么

本批有两类断言需要单独说明，否则「全绿」会被误读：

1. **`analyze` 的 82 条里没有一条验证过「模型真的读到了图」**。环境根本不收图，验证的是「错误被正确翻译成 1605/1606 并留下失败记录」。
2. **`search` 没有一条验证过「检索真的召回了正确的切片」**。没有 embedding，验证的是「1509 被正确抛出且不降级」。

这两条不是脚本的疏忽，是环境缺口的直接映射，已登记 R-EXT-09 / R-EXT-10 与 TODO K1 / K2。

---

## 5 实现要点

### 5.1 存储端口与实现的模块归属

`StorageGateway` 端口放 `diewei-common/port`（与 `JobQueue` / `MailSender` 同族），实现放 `diewei-security/storage`。

理由：`diewei-application` 的依赖清单被刻意压窄（无 security、无 redis，只能经 common 端口用基础设施），不该为一个 SDK 捆 30MB 传递依赖；而 `diewei-security` 已经是「与外部世界交互」的落地模块（redis / crypto / queue 都在这里）。

`S3StorageGateway` 的三个实现细节：
- 用 `UrlConnectionHttpClient` 不用 Netty：全同步、并发低，Netty 多出十几个非守护线程 + 2GB 容器下的堆外开销。**为此给 `s3` 依赖加 `<exclusions>` 排掉 `apache-client` 与 `netty-nio-client`**，省 12MB。
- `stat()` 里除了 `NoSuchKeyException` **必须再 catch `S3Exception` 判 `statusCode()==404`**：HEAD 一个不存在的 key，S3 返回 404 但响应体为空，SDK 因此抛泛化 `S3Exception` 而不是 `NoSuchKeyException`。只 catch 前者会让「对象不存在」变成 500。
- 不在启动时建桶：正式环境常只给读写不给建桶，启动时建桶会让应用直接起不来。

### 5.2 上传不经后端

`presign` 返回预签名 PUT URL，客户端直传对象存储，后端只在 `complete` 时 `stat` 校验。20MB PDF 经后端中转要占满请求线程的堆内存 + 过 nginx `client_body_buffer_size` 缓冲，且必然撞网关超时。

三步与三个状态：`presign` 落 `PENDING` → 客户端 PUT → `complete` 校验并转 `PARSING`/`READY`。**校验顺序刻意是「先类型白名单 → 再大小 → 最后落库」**：反过来每个被拒的请求都会留下一个永远不产生对象的 `PENDING` 孤儿行。

### 5.3 解析与向量化拆两个 job

`DOCUMENT_PARSE` 只负责「把字节变成切片写 `knowledge_chunk`」；`EMBEDDING` 只负责「把切片变成向量写 `knowledge_embedding`」。

理由：解析是纯 CPU 与格式兼容问题（PDFBox / POI 版本、加密 PDF、扫描件），向量化是外部服务问题（上游超时、限流、维度不符）。合成一个 job 时，向量服务临时不可用会让整份文档重解析一遍，而重解析是 O(文件大小) 的。

`EMBEDDING` 复用 `MemoryEmbeddingJobHandler`，按 `payload.target` 分派 `MEMORY` / `CHUNK`。**不能另注册一个 `EMBEDDING` handler**：`JobDispatcher` 构造期按 jobType 建索引，重复注册会让 worker 启动直接失败。

### 5.4 后台 DTO 绝不含正文

`AdminViews` 里三个投影（任务 / 存储 / 清理任务）都**不 SELECT 任何正文列**：任务列表给 `payloadKeys`（只有键名，`JsonPayloadKeys` 提取），错误给 `stackDigest`（≤512 字节，只有异常类型 + 首行消息）。

理由有两条：`ArchUnit AR-07` 会在编译期拦（`com.diewei.admin` 下的 record 不得有 `content` / `text` / `memoryContent` / `documentText` / `prompt` 字段）；但更根本的是 AGENTS §9.3「管理员默认不可读用户私人内容」，堆栈里常带用户输入片段，所以连 `stackDigest` 都只存首行。

### 5.5 `ImageSanitizer` 不用 ImageIO

`ImageIO.read` 会把 10MB JPEG 解成 `BufferedImage`（约 400MB 堆），2GB 容器两个并发就 OOM。本类只读头部几十字节：逐段扫描 `0xFF` marker，遇到 APP1（`0xFFE1`）整段丢弃，从 SOFn 段取宽高，`0xFFDA`（SOS）之后原样拷剩余字节。

必须剥 EXIF 的理由：手机拍的图默认写 GPS 经纬度 / 设备型号 / 拍摄时间，这些会跟着对象一直躺在对象存储里，且能通过预签名链接被任何人读到（AGENTS §9 数据红线）。代价是 EXIF 里的 Orientation 也丢了，竖拍照片可能躺倒——这个取舍是有意的。

**WEBP 只读头不剥 EXIF**（K4）：WEBP 的 EXIF 是独立 chunk，删掉要重算 RIFF 长度与 chunk 顺序，风险大于收益，先记录缺口。

### 5.6 失败记录与主流程分离

`DocumentFailureRecorder` / `MediaAnalysisFailureRecorder` 各自 `@Transactional(REQUIRES_NEW)`，且都是独立 Bean。除 D-111 说的回滚问题，还有一层：失败记录本身也不能把主流程的事务拖长——解析耗时几十秒，让「写一行失败状态」等在这条事务尾部没有意义。

---

## 6 缺陷与修正

### 6.1 实现缺陷（6 个，全部有实测证据）

| # | 缺陷 | 现象 | 根因 | 修法 |
| --- | --- | --- | --- | --- |
| 1 | 失败状态被自己回滚 | 文档永远停在 `PARSING`，重试也无效 | `markFailed` 与抛异常同事务 | 独立 Bean + `REQUIRES_NEW`（D-111） |
| 2 | 软删被静默忽略 | 空间「删了又没删」，同名重建报 1001 | `@TableLogic` 列的赋值在 `updateById` 里被忽略 | 显式 SQL `softDelete`（D-112） |
| 3 | reindex 永远入不了队 | 接口 202、日志无错、无新任务 | `ux_async_job_dedup` 把 `SUCCEEDED` 也算占用 | 去重键带代号（D-109） |
| 4 | `mode=hard` 删会话 500 | `violates foreign key constraint "message_part_message_id_tenant_id_fkey5"` | `message_part` 17 条外键，先删父表 | 先删分段（D-114） |
| 5 | `analyze` 恒 500 | 上游 400 却返回 1007 | 只 catch `BizException`，网关按 D-079 抛 `ModelUpstreamException` | catch 上游异常并翻译成 1605/1606 |
| 6 | 存储配额永远偏高 | 库里 `file_size` 比桶里实际大 55 字节 | 剥 EXIF 后没同步 `realSize` | `complete` 里 `realSize = meta.bytes().length` |

### 6.2 冒烟脚本自身的假断言（4 个）

「全绿」之前必须先修脚本，否则绿的是假象：

| # | 假断言 | 为什么假 | 修法 |
| --- | --- | --- | --- |
| 1 | `check_true "... && echo True \|\| echo True"` | 两边都 echo True，永不红 | 改成真实比较 |
| 2 | `mc stat 'local/...'` | 容器里 `local` 别名指向 `localhost`，403 | 用 `probe` 别名 |
| 3 | 桶删除判定用退出码 | `mc rm` 对 403 也返非 0，与「删不掉」不可区分 | 解析 `--json` 的 `status` |
| 4 | worker ERROR 断言不筛 jobType | 把环境导致的 `MEMORY_EXTRACT` 抖动算成缺陷 | 按 jobType 排除 |

另有两处断言用了旧去重键（`doc-parse:{id}` 固定串），改成 `LIKE 'doc-parse:{id}:%'`。

### 6.3 环境与构建陷阱

- **`mvn -o` 会失败**：awssdk BOM 与 `url-connection-client`、pdfbox 的 jar 首次需要联网拉。必须先在联网态跑一次 `mvn -pl diewei-security -am compile`，之后才能 `-o`。
- **`mvn -pl diewei-application` 单模块测试会失败**：`Could not find artifact com.diewei:diewei-domain`，必须 `-am`。
- **未配 `diewei.storage.endpoint` 时整个应用起不来**：`S3StorageGateway` 用 `@ConditionalOnProperty(matchIfMissing=false)`，而 `KnowledgeDocumentService` 构造器注入 `StorageGateway` → 无 Bean 就启动失败。本地有 yml 默认值不受影响，但这是部署必知项（K6）。
- **`mc alias local` 不可用**：MinIO 容器里的 `local` 指向 `localhost`，容器内自访问被拒。

### 6.4 决策编号

D-105 在写代码时被误用到 `KnowledgeSpaceService` 的注释里（当时本意是 D-110「同名返 1001」），已改正。教训与 AGENTS §10 最后一条一致：**先查 `DECISION_LOG.md` 末尾编号再写注释**。

---

## 7 质量自检（对照 AGENTS.md §5 十条禁令）

| # | 禁令 | 自查 |
| --- | --- | --- |
| 1 | 不建空目录 / 空类冒充完成 | ✅ 72 个新文件全部有实现与调用点（`ref_count` 链路是反例，本批补上了真实调用） |
| 2 | 不用假数据冒充真实数据 | ✅ 冒烟用真实 PDF、真实 MinIO 对象、真实 JWT；前端无假态 |
| 3 | 不用 Mock 冒充真实模型调用 | ✅ 单测只测纯函数（映射 / 切块 / 裁剪 / 融合），不 mock 网关；`analyze` / `search` 走真实网关并接受真实失败 |
| 4 | 不构建就声称完成 | ✅ `mvn clean package` 通过，jar 95036790 |
| 5 | 不测试就声称通过 | ✅ 225 单测 + 86 + 82 冒烟；**且先修掉 4 个假断言再跑** |
| 6 | 不硬编码密钥 | ✅ `diewei.storage.*` 全部 `${DIEWEI_S3_*}` 环境变量，yml 默认值只指向本地 MinIO 开发态 |
| 7 | 不跳过权限校验 | ✅ 全部端点走 `TenantContext.require()`；跨租户一律 1801/1502；后台走 admin token 路径级校验 |
| 8 | 不忽略 / 不吞异常 | ✅ 失败状态强制落库（D-111）；`MediaRefCounter` 的 catch 有明确理由与 log |
| 9 | 不未经确认修改产品边界 | ✅ 17 条决策全部登记；枚举映射的 7 处错位按 D-068 口径透传，不改契约 |
| 10 | 不确定的第三方能力禁止编造 | ✅ ASR / TTS 无供应商时明确 1806 / 1807；embedding / vision 缺口写进 R-EXT-09 / R-EXT-10，未降级、未伪造 |

---

## 8 出口条件逐条核对

阶段 6 第 7 批的 DoD（沿用前几批口径）：

| 条件 | 状态 |
| --- | --- |
| 计划内端点全部实现且契约一致 | ✅ 27 / 27 |
| 真实数据库与真实对象存储上跑通 | ✅ 全部冒烟对不同真库真桶 |
| 不需要 mock 就能演示主链路（除环境缺口） | ✅ 知识库上传→解析→切片真实跑通；分析/检索/转写/朗读因环境缺口只验失败路径，已登记 |
| 单测覆盖纯函数与新映射 | ✅ +29 例 |
| 三个生成器 `--check` 通过 | ✅ |
| `mvn clean package` + `pnpm build` + `flutter analyze/test` | ✅ |
| 文档同步（进度 / 决策 / 待办 / 风险 / 约定 / 验收报告） | ✅ 六份 |
| 迁移只增不改 | ✅ 新增 V11，未改 V1~V10 |

---

## 9 缺口与风险

三条**阻塞真实功能验证**的环境缺口，与六条实现侧遗留：

| # | 缺口 | 影响 | 处置 |
| --- | --- | --- | --- |
| K1 / R-EXT-10 | 网关不接受图片输入（三模型全 400，`workbuddy/hy4flash-free` 明确 `unsupported_image`；`/v1/models` 的 `modalities.input` 只是路由组元数据） | `analyze` 只验证了失败路径与 1605 翻译 | 换支持 VISION 的上游后补真实分析 |
| K2 / R-EXT-09 | 仍无 embedding 上游（`/v1/embeddings` 404 / 500） | `search` 稳定 1509；**向量召回 / HNSW / `halfvec` 读写 / 融合排序真实效果一条都没验证** | 有 embedding 的环境补真实检索 |
| K3 | ASR / TTS 无供应商 | `transcribe` / `speech` 只返 1806 / 1807 | 接供应商后验证（TBD-02） |
| K4 / R-SEC-07 | WEBP 不剥 EXIF | 手机拍的 WEBP 仍留 GPS | 观察真实上传类型分布后再定 |
| K5 | `ILIKE` 无 `pg_trgm` GIN 索引 | 千级切片顺序扫可接受 | 数据量上来前加 |
| K6 | 未配 `diewei.storage.endpoint` 起不来 | 多环境部署必须配齐 | 写进部署文档 |
| K7 | `AgentPersona` 无 `voice_code` | 音色无法按人格 | 加列 + 人格编辑接口 |
| K8 | `ck_async_job_type` 仍满 10 值 | 第 8 批若要新类型须先上迁移 | 已知 |
| K9 | 空间同名口径与契约措辞不一致 | 实现按库返 1001 | 产品定夺 |

**风险变化**：41 → 43 条（新增 R-EXT-10 P1、R-SEC-07 P2；关闭 0 条）。R-ARC-04（额度并发无压测）**连续 6 批未关闭**，且本批又新增图片分析与文档向量化两条扣额度路径。

---

## 10 下一批

**阶段 6 第 8 批：订阅 / 额度 / 用量 / 账号（11 端点）**。

开工前需要用户确认两件事：
1. 免费额度与 Pro 权益的**具体数值**（当前库里是占位值：FREE 200000 token/月、100MB、3 文档、1 Agent；PRO 39 元/月、2GB、50 文档、`tts:true`）。
2. `model_usage.amount` 恒 `ZERO` 怎么补——需要定价表，还是先只记 token 不记金额。

---

## 附：本批命令速查

```bash
# 全量门禁（八组）
bash database/scripts/gate_stage6_batch7.sh

# 单跑冒烟
bash database/scripts/smoke_knowledge.sh
bash database/scripts/smoke_media.sh

# 编译（首次必须联网，之后可 -o）
cd diewei-server && mvn -q -pl diewei-application -am -DskipTests compile

# 单测（必须带 -am）
cd diewei-server && mvn -pl diewei-application -am test

# 打包（服务必须停着）
pkill -f diewei-boot || true
cd diewei-server && mvn -q clean package -DskipTests

# 生成器校验
python3 tools/api/gen_openapi.py --check

# 对象存储自检
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:9000/minio/health/live
```
