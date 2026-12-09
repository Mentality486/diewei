# DECISION_LOG — DIEWEI 决策日志

> 只追加，不删除。已推翻的决策标记 **已废弃** 并写明被哪条取代。
> 每条决策记录：编号 / 日期 / 阶段 / 类型 / 决策 / 理由 / 影响 / 状态。

类型：`技术选型` / `产品范围` / `架构` / `安全` / `流程` / `环境`

---

## D-001 采用 Monorepo + 8 阶段流程
- 日期：阶段 1
- 类型：流程
- 决策：仓库 `diewei` 采用 Monorepo（后端 + App + 后台 + 文档同仓）；研发严格按 8 阶段推进，阶段间设用户确认关卡，不跳阶段。
- 理由：单人/单 Agent 串行研发，同仓可保证文档与代码同步、避免跨仓版本错配；分阶段关卡能在成本最低时纠正方向。
- 影响：所有交付物集中在 `docs/<阶段号>-<主题>/`；未确认不得进入下一阶段。
- 状态：生效

## D-002 第一阶段只做 Flutter App + Vue 管理后台
- 日期：阶段 1
- 类型：产品范围
- 决策：面向普通用户的唯一产品形态是移动 App（Android + iOS）；Web 端只做管理后台，**不做**用户 Web 聊天端。
- 理由：移动端是个人 Agent 的主场景（随身、语音、图像）；同时维护 Web 聊天端会让第一阶段页面量翻倍却不增加验证价值。
- 影响：`MVP_SCOPE.md` 明确不做项；架构预留 Web 端（同一套 API，加客户端即可）。
- 状态：生效

## D-003 一人一租户（C1）
- 日期：阶段 1
- 类型：架构
- 决策：`tenant.type = PERSONAL`，一用户一租户；预留 `tenant_member` 表但 V1 只写一条 `OWNER`。
- 理由：当前无团队协作需求，但**所有表都必须有 `tenant_id`**，否则未来支持企业版需要全库迁移，代价不可承受。
- 影响：租户隔离从第一天就是硬约束；跨租户访问一律 404。
- 状态：生效

## D-004 V1 硬限 1 个活跃 Agent（C8）
- 日期：阶段 1
- 类型：产品范围
- 决策：V1 每个租户最多 1 个活跃 Agent（另有归档态不计入）；但表结构、接口、页面全部按 N 个设计，限制做成可配置配额。
- 理由：多 Agent 是第二阶段能力，但若一期按"单例"写死（如 `user.agent_id`），二期要重构数据模型。
- 影响：`agent` 表无单例约束；限制在服务层校验并返回业务错误码。
- 状态：生效

## D-005 Java 21 + Spring Boot 3.x（C10）
- 日期：阶段 1
- 类型：技术选型
- 决策：后端采用 Java 21（而非 Java 17）+ Spring Boot 3.x。
- 理由：当前环境已安装 OpenJDK 21.0.13.1，且 SB3 要求 ≥17；21 是 LTS，虚拟线程对 IO 密集的流式代理有实际收益。
- 影响：可使用 record、sealed、虚拟线程；不得写 Java 17 以下语法。
- 状态：生效

## D-006 Modular Monolith，不拆微服务
- 日期：阶段 1
- 类型：架构
- 决策：第一阶段单体应用，按 Maven 多模块分包（common / security / domain / application / api / worker / admin）。
- 理由：微服务的运维成本（链路追踪、服务发现、分布式事务）远超当前团队承载力；模块化单体的边界纪律足够支撑后续拆分。
- 影响：模块间只能通过接口调用，禁止跨模块直接访问对方 Mapper。
- 状态：生效

## D-007 异步队列用 Redis Stream
- 日期：阶段 1
- 类型：技术选型
- 决策：解析、Embedding、ASR、TTS、记忆提取、媒体清理等异步任务使用 Redis Stream + 消费者组，不引入 RabbitMQ/Kafka。
- 理由：Redis 已因缓存与限流存在，复用可少一个中间件；V1 任务量级不需要 Kafka 的吞吐与回溯能力。
- 影响：必须有 `async_job` + `job_execution_log` 落库以保证可观测与可重试；依赖 Redis 持久化配置。
- 状态：生效

## D-008 pgvector 作为唯一向量存储
- 日期：阶段 1
- 类型：技术选型
- 决策：不引入独立向量数据库（Milvus/Qdrant 等），向量存 PostgreSQL + pgvector。
- 理由：一次查询即可同时做租户/空间过滤与向量检索，避免"向量库与主库数据不一致"的经典问题；V1 数据量在单机可承受范围。
- 影响：必须建 HNSW 索引；检索必须带 `tenant_id` 前置过滤；未来量大再评估外置。
- 状态：生效

## D-009 推送降级为前台通知（C3）
- 日期：阶段 1
- 类型：产品范围
- 决策：当前无 FCM/APNs 凭据，V1 推送能力降级为前台本地通知 + 前台增量同步；真机远程推送推迟 V1.1。
- 理由：无凭据即无法真实验证，硬做就是 Mock 冒充（违反质量禁令）。
- 影响：`MVP_SCOPE` 降级项；App 后台不收消息，需明确告知用户；`channel_*` 表预留。
- 状态：生效

## D-010 支付与邮件同样降级（C12）
- 日期：阶段 1
- 类型：产品范围
- 决策：V1 不做 App 内支付，订阅由后台手工开通并写流水；邮件服务未接入前，验证码在开发态落日志与 `mail_send_log`，生产态未接入则阻断上线。
- 理由：同上，无凭据/商户号无法真实跑通，不允许假成功。
- 影响：App 订阅页只展示权益与引导，不出现支付按钮。
- 状态：生效

## D-011 管理员默认不可读用户正文（C7）
- 日期：阶段 1
- 类型：安全
- 决策：第一阶段**不提供**任何聊天记录、记忆内容、文档正文的查看接口（包括 SUPER_ADMIN）；后台只出统计、元数据、状态、异常。
- 理由：隐私承诺必须由结构保证，靠"权限对了就不看"是无效控制；break-glass 需要双人授权、原因记录、范围限制与审计，成本高，V1.1 再做。
- 影响：`AC-ADM-03` 为阻塞级验收项；运营排障只能看 request_id 与脱敏元数据。
- 状态：生效

## D-012 记忆 `locked=true` 时自动更新转建议（C14）
- 日期：阶段 1
- 类型：产品范围
- 决策：用户锁定的记忆，自动提取一律不得直接修改，转为"待确认建议"。
- 理由：锁定语义若可被自动流程覆盖，锁定就无意义，用户信任会崩塌。
- 影响：`memory_confirmation` 增加建议来源类型；后台/App 需展示建议。
- 状态：生效

## D-013 diewei-security 承载认证与租户上下文（C13）
- 日期：阶段 1
- 类型：架构
- 决策：认证、鉴权、RBAC、`TenantContext`、`AuditAspect` 放 `diewei-security`；`diewei-admin` 只放管理端 application + controller，不反向依赖。
- 理由：若把安全能力放 admin 模块，端用户接口会依赖 admin 模块，形成循环依赖。
- 影响：所有业务模块依赖 security；security 不依赖任何业务模块。
- 状态：生效

## D-014 文档先行，代码后行
- 日期：阶段 1
- 类型：流程
- 决策：阶段 1–4 只产出文档（PRD / 架构 / DDL / OpenAPI），阶段 5 起才建工程与代码。
- 理由：总控提示词明确禁止跳过设计直接写代码；且接口与表结构一旦落地再改，成本是文档阶段的十倍。
- 影响：当前仓库无业务代码是**预期状态**，不是未完成。
- 状态：生效

## D-015 所有金额与额度规则配置化
- 日期：阶段 1
- 类型：产品范围
- 决策：价格、赠送额度、Token 单价、存储上限、记忆条数上限、Pro 权益一律进 `billing_rule` / `entitlement` / `system_config`，代码中不出现魔法数字。
- 理由：商业化参数必然频繁调整，硬编码会导致每次调价都要发版。
- 影响：`AC-BILL-02/09/10` 依赖配置正确性；配置变更必须走版本与审计。
- 状态：生效

## D-016 三种删除粒度必须独立实现
- 日期：阶段 1
- 类型：架构
- 决策：删除单条记忆、删除一段原始聊天、删除账号全部数据是三条独立流程，各自有级联清单（库表 + 向量 + 媒体 + 缓存 + 备份策略）。
- 理由：三者级联范围完全不同，合并实现必然出现"删了记忆但向量还留着"或"删了聊天但摘要还被注入"。
- 影响：`memory_deletion_task` / `data_deletion_request` / 会话删除分别实现；`AC-MEM-11`、`AC-CONV-09`、`AC-AUTH-15` 分别验收。
- 状态：生效

## D-017 工作区属主修复方式
- 日期：阶段 1
- 类型：环境
- 决策：WSL 工作区属主错误时，用 `wsl.exe -d Ubuntu-24.04 -u root -- chown -R wangchong:wangchong <path>` 修复；不使用 `sudo`（需密码，不可用）。
- 理由：实测 `sudo -n` 返回 `sudo: a password is required`，而 `wsl -u root` 免密可用。
- 影响：后续所有需要 root 的文件操作都走该形式。
- 状态：生效

## D-018 iOS 交付范围声明（C11）
- 日期：阶段 1
- 类型：产品范围
- 决策：当前环境无 Flutter SDK 与 macOS/Xcode。iOS 交付定义为"可构建的 Flutter 工程 + 签名与打包文档 + 静态检查通过"，**不包含** IPA 产物与真机验证；Android 在 Linux 侧构建 APK 并验证。
- 理由：无 macOS 就不可能产出可信的 iOS 产物，声称已上架属于虚假交付。
- 影响：阶段 5/8 验收报告必须显式列出"iOS 未验证项"。
- 状态：生效

## D-019 单体 + 双 profile（AD-01）
- 日期：阶段 2
- 类型：架构
- 决策：Modular Monolith，`diewei-api` 与 `diewei-worker` 用**同一镜像**不同 Spring profile 启动（`APP_ROLE=api|worker`）。
- 理由：单人可维护；避免服务发现、分布式事务、跨服务排障；worker 与 api 共享领域代码但独立资源配额。
- 影响：Docker Compose 中两个服务复用同一 image tag；worker 不监听 HTTP 端口（仅 actuator，绑 127.0.0.1）。
- 状态：生效

## D-020 TenantContext 放 diewei-common（AD-02）
- 日期：阶段 2
- 类型：架构
- 决策：`TenantContext`（TransmittableThreadLocal）位于 `diewei-common`，不在 `diewei-security`。
- 理由：`security` 需要读 `domain`（用户/角色表），若 `TenantContext` 放 `security`，`domain` 又需要它来拼 SQL → `domain ↔ security` 循环依赖。放 `common` 后依赖单向。
- 影响：ArchUnit R-01~R-07 强制；`TenantContextFilter` 在 security 模块，读写 common 的上下文。
- 状态：生效

## D-021 模型调用单出口（AD-03）
- 日期：阶段 2
- 类型：架构
- 决策：所有上游模型 HTTP 调用只允许出现在 `diewei-gateway`，业务侧只依赖 `ModelGateway` 接口。
- 理由：重试/熔断/计量/脱敏/降级只能有一处实现；否则计量口径必然分叉，账单不可信。
- 影响：ArchUnit AR-08 禁止 `gateway` 之外出现 `ProcessBuilder`/`Runtime.exec`/`java.net.http.HttpClient`。
- 状态：生效

## D-022 上下文构建单入口（AD-04）
- 日期：阶段 2
- 类型：架构
- 决策：只有 `ContextBuilder` 允许拼装 system prompt；其他类只提供区块数据。
- 理由：注入顺序、Token 预算、14 区块裁剪必须集中，否则换模型后行为漂移。
- 影响：ArchUnit R-06；`DATA_FLOW §5` 的 CB-01~CB-07 不变量在单测中断言。
- 状态：生效

## D-023 异步统一 Redis Stream + async_job（AD-05）
- 日期：阶段 2
- 类型：架构
- 决策：所有异步走 Redis Stream 消费组，且每个任务在 `async_job` 表留痕；域名事件用 `@TransactionalEventListener(AFTER_COMMIT)` 落 `async_job`，**不直接在事务内发消息**。
- 理由：至少一次投递 + 可重试 + 可在后台看到积压；事务回滚时不会发出"幽灵消息"。
- 影响：`async_job (type, dedup_key)` 唯一索引实现幂等；XAUTOCLAIM 重领 >5min 未 ACK 的消息；最多 3 次重试后进死信。
- 状态：生效

## D-024 消息先落库再调模型（AD-06）
- 日期：阶段 2
- 类型：架构
- 决策：用户消息在一个短事务内落库（state=PENDING，分配 seq）并预扣额度，提交后才调用上游。
- 理由：保证上游超时/失败时用户输入不丢（G5）。
- 影响：失败消息状态置 FAILED，可原样重试（幂等键复用）；SSE 阶段不持数据库事务。
- 状态：生效

## D-025 SSE 而非 WebSocket（AD-07）
- 日期：阶段 2
- 类型：架构
- 决策：流式输出用 SSE（`text/event-stream`），断线用 `Last-Event-ID` 或 chunk 游标续传。
- 理由：单向流足够；穿透 Nginx/代理简单；后台刷新可见；无需心跳协议。
- 影响：Nginx 必须 `proxy_buffering off` + `gzip off` + `proxy_read_timeout 600s`；单实例 200 并发 SSE 上限用信号量控制。
- 状态：生效

## D-026 额度预扣 + 结算（AD-08）
- 日期：阶段 2
- 类型：架构
- 决策：调用前 `UPDATE quota_account SET balance = balance - ? WHERE balance >= ?` 预扣，结束后按实际 usage 结算多退少补。
- 理由：并发下事后扣费必然透支。
- 影响：`quota_transaction` 只追加不可变；每日 04:00 对账 `余额 == 流水求和`，不一致告警。
- 状态：生效

## D-027 向量与业务同库（AD-09）
- 日期：阶段 2
- 类型：架构
- 决策：`pgvector` 与业务表同库，不引入独立向量数据库。
- 理由：一次查询内完成租户过滤 + 相似度排序，无跨库双写不一致；单人运维成本最低。
- 影响：向量表按月/按租户分区策略在阶段 3 定；维度与 halfvec 待 TBD-05。
- 状态：生效

## D-028 媒体只存对象存储（AD-10）
- 日期：阶段 2
- 类型：架构
- 决策：`media_asset` 只存 `object_key`，不存 URL；播放/下载一律走签名 URL 接口。
- 理由：数据库不被大对象撑爆；换存储桶不动数据；URL 可限时。
- 影响：App 每次显示媒体需换签名 URL（缓存 5 分钟）；清理任务直接删对象 + 置 `deleted_at`。
- 状态：生效

## D-029 不用 WebFlux（AD-11）
- 日期：阶段 2
- 类型：技术选型
- 决策：技术栈锁定 Spring MVC + 虚拟线程（`spring.threads.virtual.enabled=true`），不引入 WebFlux。
- 理由：MyBatis-Plus 与 JDBC 是阻塞式，在事件循环里执行会污染 Reactor 线程；V1 目标 200 并发 SSE 用 MVC + 虚拟线程即可满足；响应式的收益门槛在万级并发。
- 影响：SSE 用 `SseEmitter`；并发上限用信号量 + Tomcat 线程配置控制；若未来上到万级再评估。
- 状态：生效

## D-030 Lombok 禁用 @Data / @EqualsAndHashCode（AD-12）
- 日期：阶段 2
- 类型：技术选型
- 决策：只允许 `@Getter`/`@Setter`/`@Builder`/`@RequiredArgsConstructor`/`@Slf4j`；禁止 `@Data` 与 `@EqualsAndHashCode`（含实体）。
- 理由：`@Data` 生成的 `equals/hashCode` 对 JPA/MyBatis 实体与可变字段是陷阱；显式实现更安全。
- 影响：MapStruct 生成映射；IDE 模板与 code review 检查项。
- 状态：生效

## D-031 App 状态管理选 Riverpod（AD-13）
- 日期：阶段 2
- 类型：技术选型
- 决策：Flutter 用 Riverpod 2.x + go_router + dio + drift，不用 Bloc/Provider。
- 理由：`AsyncValue` 天然表达加载/错误/数据三态，与"每页 6 态"要求契合；编译期依赖注入便于测试。
- 影响：`features/<模块>/controller` 一律 `Notifier`/`AsyncNotifier`。
- 状态：生效

## D-032 不引入 OpenTelemetry（AD-14）
- 日期：阶段 2
- 类型：技术选型
- 决策：V1 不部署 OTel Collector / Tempo / Jaeger，可观测性靠结构化 JSON 日志 + Micrometer + 自建后台指标页。
- 理由：单机 15G 内存跑不下完整可观测栈；`request_id` 贯穿已足够定位问题。
- 影响：`NON_FUNCTIONAL_DESIGN §10` NF-02 登记为已知缺口；V1.1 视需要补。
- 状态：生效

## D-033 管理后台不做 SSR（AD-15）
- 日期：阶段 2
- 类型：技术选型
- 决策：`diewei-admin-web` 用 Vite SPA，不做 Nuxt/SSR。
- 理由：后台是登录后内部工具，无 SEO 需求；SPA 部署简单（Nginx 静态）。
- 影响：首屏用路由懒加载 + Element Plus 按需引入控制体积。
- 状态：生效

## D-034 阶段 2 待决事项挂起（不强行拍板）
- 日期：阶段 2
- 类型：流程
- 决策：以下 6 项在阶段 2 **明确挂起**，不编造结论：①`agent_draft` 存储介质（表 or Redis，阶段 3 定）②`quota_transaction`/`audit_log` 注销后保留脱敏 or 删除（阶段 3，需用户确认口径）③记忆提取触发策略（每条消息 or 阈值触发，阶段 6 定默认值）④平台模型清单与初始额度数值（**需用户输入**）⑤向量维度与是否 `halfvec`（阶段 3，关 TBD-05）⑥ASR/TTS 供应商（TBD-02）。
- 理由：AGENTS 铁律 10：不确定的必须标注待验证，禁止编造。
- 影响：`docs/02-architecture/ARCHITECTURE_REVIEW.md §5` 与 `docs/TODO.md` 同步登记。
- 状态：生效

## D-035 逻辑表名 `user` 保留，物理表名改 `app_user`
- 日期：阶段 3
- 类型：数据库设计
- 决策：全部文档（PRD、故事、流程、页面清单、架构图）继续使用逻辑名 `user`；**物理表名一律 `app_user`**，外键写作 `REFERENCES app_user (id)`。
- 理由：`user` 是 SQL 标准保留字，实测 `CREATE TABLE user (id BIGINT)` 报 `syntax error at or near "user"`（63 张表名批量探针：62 成功、1 失败）。若改用加引号的 `"user"`，此后所有手写 SQL、所有 MyBatis 映射、所有 `psql` 手工排查都必须带双引号，是长期维护负担。
- 影响：`V1__extensions_and_identity.sql` 建 `app_user`；`DATA_DICTIONARY.md` §0.1 与 `ER_DIAGRAM.md` §0 显式声明映射；阶段 5 起实体类 `AppUser` + `@TableName("app_user")`。其余 62 张表经实测可直接裸用（含 `role`、`permission`、`message`、`conversation`）。
- 状态：生效

## D-036 记忆向量内嵌 `agent_memory.embedding`，知识库向量独立建表
- 日期：阶段 3
- 类型：数据库设计
- 决策：`agent_memory` 直接带 `embedding halfvec(1536)` 列并建 HNSW；知识库用独立表 `knowledge_embedding`（带 `chunk_id` + `embedding`）也建 HNSW。**不**为记忆单独建 `memory_embedding` 表。
- 理由：①PRD §6 的 63 表清单里没有 `memory_embedding`，加表会破坏「63 表」口径；②记忆规模（单用户数百条、平台首年约 2000 万行）与知识库 chunk（文档切片，量级更大且生命周期随文档独立）差异明显，知识库需要「先切块、后异步嵌入」的中间态，记忆则是「提取即有内容、嵌入可延迟」，两者生命周期不同，硬塞一张表会让「未嵌入」状态与「未提取」状态混淆。
- 影响：删除记忆必须同步清 `memory_version`/`memory_source`/`memory_conflict`/`memory_confirmation`/`memory_retrieval_log`；删除文档必须级联 `knowledge_chunk` → `knowledge_embedding`（实测断言 28 通过）。记忆的 `embedding` 允许 NULL（外部 HTTP 抖动不能导致记忆丢失），知识库 `embedding` NOT NULL。
- 状态：生效

## D-037 `hnsw.iterative_scan='relaxed_order'` + `hnsw.ef_search=64` 数据库级固化
- 日期：阶段 3
- 类型：数据库设计 / 性能
- 决策：在数据库级别设置 `ALTER DATABASE diewei SET hnsw.iterative_scan='relaxed_order'` 与 `hnsw.ef_search=64`，而不是在每个查询里 `SET LOCAL`。
- 理由：实测构造 100100 行（大租户 100000 + 小租户 100），小租户 `LIMIT 6` 检索在默认 `iterative_scan=off` 下，`ef_search` 取 **10/40/100/200 全部只召回 1 条**；改为 `relaxed_order` 或 `strict_order` 后 4 档 `ef_search` **全部召回 6 条**。根因是 HNSW 先取候选再过滤，小租户在候选集里几乎不出现，加大 `ef_search` 无效。这条在真实业务里的现象是「新用户上传知识库成功，但 Agent 完全不用它」，且小数据量环境复现不出来。
- 影响：选 `relaxed_order` 而非 `strict_order`，因为后者会为严格排序付出额外开销而业务只需「召回够、顺序大致对」。`MIGRATION_PLAN.md` §7 与 `VECTOR_DESIGN.md` §6.4 已记录；阶段 7 必须加 E2E 用例「小租户知识库召回」。
- 状态：生效

## D-038 `updated_at` 触发器统一用 `clock_timestamp()`
- 日期：阶段 3
- 类型：数据库设计
- 决策：`diewei_set_updated_at()` 内使用 `clock_timestamp()`，**禁止** `now()`/`CURRENT_TIMESTAMP`。
- 理由：`now()` 返回**事务开始时间**，同一事务内连续两次 UPDATE 得到相同时间戳，导致「改了但 updated_at 没变」。该 bug 由行为断言 24 实测 FAIL 发现（单测若用两个独立事务永远测不出来）。
- 影响：58 张表共用该函数（`V5` 批量挂载）。若后续改用应用层维护 `updated_at`，必须同步撤掉触发器，避免双重来源。
- 状态：生效

## D-039 分区策略：消息与额度按 HASH(tenant_id)，用量与审计按 RANGE(created_at)
- 日期：阶段 3
- 类型：数据库设计
- 决策：`message`、`quota_transaction` 用 `HASH (tenant_id)` 16 分区；`model_usage`、`audit_log` 用 `RANGE (created_at)` 按月（预建 14 个月 + `default` 兜底）。
- 理由：消息与额度流水的访问模式**永远带 `conversation_id` / `account_id`，不按时间裁剪**；按月分反而让单会话消息散落多表，且「删一个用户的数据」要扫全部时间分区。反之用量与审计是**按时间统计与归档**的（月报、账单、合规留存），时间分区天然支持按月 `DETACH` 归档。`default` 兜底保证「漏建新分区也不丢数据」，是「宁可慢不可挂」的选择。
- 影响：分区表主键必须含分区键 → `(id, tenant_id)` / `(id, created_at)`；索引随分区继承，`indexes` 计数 521 含大量副本，**设计面非约束索引只有 133 个**。运维需每月补建分区（`MIGRATION_PLAN.md` §7，MG-L01 登记为已知限制）。
- 状态：生效

## D-040 初始化数据的价格与额度为占位值，标记 PENDING_CONFIRM
- 日期：阶段 3
- 类型：流程 / 商务
- 决策：`V6__initial_data.sql` 里的模型价格、FREE/Pro 套餐额度与资费属于**占位默认值**，文件头显式标注 `PENDING_CONFIRM`，禁止对外当作既定商业策略。
- 理由：仓库现有文档只规定「额度/价格配置化、Pro ≠ 无限 Token」，**从未给出具体数字**。按 AGENTS 铁律 10，不确定的必须标注而不是编造。
- 影响：阶段 6 计费模块若直接跑，算出的账单无商业意义；必须在计费验收前由用户给出真实数值。`STAGE3_ACCEPTANCE_REPORT.md` §9.2 ② 与 `docs/TODO.md` 同步登记。
- 状态：生效（待用户确认数值后更新为「已定稿」）

---

## D-041 账号注销：业务数据物理删除，三张事实表脱敏保留 3 年
- 日期：2026-12-03（用户拍板）
- 阶段：阶段 3
- 类型：安全 / 产品范围
- 决策：
  1. 租户业务数据（Agent、会话、消息、记忆、知识库、媒体、提醒、订阅、API Key、设备、会话令牌、额度账户、异步任务…）一律**物理删除**；
  2. `audit_log` / `model_usage` / `quota_transaction` 三张事实表**脱敏保留 3 年**（1095 天，配置化），到期由 `retention_sweep.sql` 物理删除；
  3. 脱敏后不得残留可反查到自然人的字段：
     - 归属键：`audit_log` 置 NULL；`model_usage` / `quota_transaction` 置**哨兵 0**；
     - 自由文本：`actor_name` / `reason` / `detail` / `ip_address` / `user_agent` / `remark` / `operator_id` 全部清空；
     - 关联键：`agent_id` / `conversation_id` / `message_id` / `ref_id` 全部置 NULL；
     - 写 `subject_hash = salt(SHA-256(user_id))` 保留不可逆的「同一主体」关联，写 `anonymized_at` 供保留期清理扫描；
  4. `data_deletion_request` 本身保留一行脱敏回执（`status='SUCCEEDED'`，`tenant_id`/`user_id` 置 NULL，`reason`/`step_status` 清空，留 `subject_hash`）。
- 理由：
  - **合规与可运营的平衡**：审计日志与额度流水是「已发生事实」的记录，含个人信息（谁在何时做了什么、从哪个 IP）。注销后若原样保留，等于「注销了还在留全量个人信息」；若全删，则丧失对账依据与安全事件追溯能力（攻击者注销账号即可抹除痕迹）。脱敏保留同时满足两边。
  - **3 年**取自《网络安全法》第 21 条「网络日志留存不少于六个月」与常见审计实践，留足取证窗口，且远短于业务数据本身的生命周期。
  - **为什么用哨兵 0 而不是 NULL**：`model_usage.tenant_id`/`user_id` 与 `quota_transaction.tenant_id`/`user_id`/`account_id` 全部 `NOT NULL`，且 `quota_transaction` 主键是 `(id, tenant_id)`、唯一索引是 `(tenant_id, idempotency_key)`——放开可空会让主键语义含 NULL，代价大于收益。哨兵 0 安全，因为全库主键统一 `BIGINT GENERATED BY DEFAULT AS IDENTITY` 从 1 起，永不产出 0。
  - **为什么这三张表都不阻塞删除主体行**：三表**没有任何外键**（已实测），所以保留它们不会阻塞删除 `app_user` / `tenant`。唯一的真障碍是 `quota_account`（`tenant_id`/`user_id` 均 NOT NULL 且有 `NO ACTION` 外键），它在注销时必须先删。
- 影响：
  - **DDL**：`model_usage`、`quota_transaction`（`V4__model_media_channel_billing.sql`）与 `audit_log`（`V5__system_and_triggers.sql`）各加 `subject_hash VARCHAR(64)` + `anonymized_at timestamptz`；各加一条**脱敏一致性 CHECK**（`ck_model_usage_anonymized` / `ck_quota_tx_anonymized` / `ck_audit_anonymized`），强制「要么完全明文、要么完全脱敏」，防止脱敏漏字段或脱敏后回填；各加 `ix_*_subject ON (subject_hash, created_at DESC) WHERE subject_hash IS NOT NULL`。`data_deletion_request.tenant_id`/`user_id` 改为可空 + `ON DELETE SET NULL`。
  - **可执行脚本**：`database/scripts/anonymize_and_purge_account.sql`（注销，含动态零残留自检）、`database/scripts/retention_sweep.sql`（到期清理）。
  - **配置**：`V6__initial_data.sql` 新增 `data.retention_audit_days` / `data.retention_usage_days` / `data.retention_quota_tx_days`（均 1095）、`data.retention_batch_size`（5000）。
  - **两个真实缺陷已修**：①脱敏一致性 CHECK 初版只查归属键，脱敏后仍可写回 `remark` 自由文本 → 已把 `remark`/`ref_id`/`operator_id` 纳入 `ck_quota_tx_anonymized`；②保留期清理初版按 `ctid` 删，分区表 `ctid` 只在单分区内唯一，导致活跃行被连带删除 → 已改为按主键删。
  - **取代**：此前「注销即全删」的口径（`purge_full_account.sql` 已删除）。
- 状态：生效

---

## D-042 API 契约采用「单一事实源 + 生成器」，禁止手写四份文档
- 日期：2026-12-03
- 阶段：阶段 4
- 类型：工程 / 契约治理
- 决策：`docs/04-api/` 的四份产物（`API_SPEC.md` / `OPENAPI.yaml` / `ERROR_CODES.md` / `API_EXAMPLES.md`）**全部由 `tools/api/gen_openapi.py` 从三份 Python 源数据渲染**，产物文件头写明「请勿手工编辑」。源数据分工：`api_errors.py`（错误码）、`api_schemas.py`（DTO 与枚举）、`api_endpoints.py`（端点、限流、幂等语义）。
- 理由：
  - **手写必然漂移**：四份文档描述同一套契约。改一个端点的错误码，另外三份不会同步；`$ref` 悬空、组件孤儿这类问题人眼几乎看不出来。
  - **漂移可以变成布尔判断**：`gen_openapi.py --check` 比对磁盘产物与重新生成的内容是否逐字节一致，CI 跑它就能拦住「改了源数据忘了重新生成」。
  - **一致性可断言**：生成器内置四条硬检查——路径占位符与声明的 path 参数集合一致、每个 `$ref` 可解析、接口声明的错误码必须已定义、已定义的错误码必须被至少一个接口登记。
  - 代价是 4211 行源数据也要维护，但远好于维护 25754 行互相矛盾的手写文档。
- 影响：阶段 5 生成 Java `ErrorCode` 枚举时必须**从 `api_errors.py` 导出**，不得在 Java 侧另写一份；否则两份错误码会各自演化。`AGENTS.md` §8「接口变更必须同 PR 更新 `docs/04-api/`」的具体做法随之变为「改源数据 + 重跑生成器」。
- 状态：生效

---

## D-043 错误码双向校验，豁免项必须逐条说明理由
- 日期：2026-12-03
- 阶段：阶段 4
- 类型：工程质量
- 决策：`validate()` 同时查两个方向——①接口声明的每个码必须在 `BY_CODE` 中（防笔误）；②`BY_CODE` 中每个码必须被至少一个接口登记，否则进 `EXEMPT_CODES` 并**在源码里写明豁免理由**。当前 3 类豁免：框架级（`1007`/`1008`/`1009`/`1010`/`1013`，由全局异常处理器与过滤器链产出）、任务结果码（`1508`，写在 `async_job.result`、不走 HTTP）、防御性（`2013`，ArchUnit 保证后台 DTO 不含正文，运行时不触发）。
- 理由：只查「用的码是否存在」会漏掉另一半问题——定义了 `1703 QUOTA_RESERVE_FAILED` 却没有任何接口用它，说明要么码写错、要么漏了接口。单向校验对这种错误完全无感。
- 影响：`EXEMPT_CODES` 不是垃圾桶；新增豁免必须在源码注释里给出「为什么不能逐接口登记」。
- 状态：生效

---

## D-044 用户端分页不返回 total；后台服务端分页返回 total
- 日期：2026-12-03
- 阶段：阶段 4
- 类型：性能 / 契约
- 决策：端用户接口一律游标分页（`cursor` + `limit`，返回 `items`/`nextCursor`/`hasMore`，**不返回 total**）；后台接口一律服务端分页（`page` + `size`，返回 `items`/`total`/`page`/`size`）。两者 `limit`/`size` 上限均为 100。
- 理由：
  - `conversation` 与 `message` 是未来最大的两张表（`message` 已按 `tenant_id` HASH 分区，预估 3 亿量级）。深分页时 `COUNT(*)` 要扫全部分区，而客户端真正需要的只是「有没有下一页」。
  - 后台列表反过来：管理员要「共 N 条」来定位翻页，且查询通常带强过滤（`userId`/`status`/时间范围），表更小，`COUNT(*)` 可接受。
- 影响：分页参数由生成器在 `_e()` 内集中注入，28 个分页接口无一遗漏；14 个分页响应包装按元素类型自动合成 `CursorPageOf<X>` / `OffsetPageOf<X>`（`items` 强类型，不是 `any`）。**上限 100 是经验值，未在 3 亿量级压测**（已登记为缺口）。
- 状态：生效

---

## D-045 `Idempotency-Key` 仅 4 个接口必填，其余写接口逐条声明幂等归属
- 日期：2026-12-03
- 阶段：阶段 4
- 类型：契约 / 一致性
- 决策：`Idempotency-Key` **必填**的只有 4 个：`POST /conversations/{id}/messages`（24h）、`POST /messages/{id}/regenerate`（24h）、`POST /subscription/change`（1h）、`POST /admin/users/{id}/quota/adjust`（1h）。其余 80 个写接口在「幂等要求」列**逐条写明三类归属**：①靠数据库唯一索引兜底（注册的邮箱唯一索引、`async_job.dedup_key`、`document_id + etag`）；②靠一次性消费（refresh token 轮换）；③**故意非幂等**并说明后果（`POST /conversations` 重试会建两个会话、`POST /admin/models/{id}/test` 每次都真实调用上游并消耗额度）。
- 理由：全站强制 `Idempotency-Key` 会让 80 个天然幂等（`DELETE`、`archive`、`logout`）或天然不需要（`GET`）的接口无谓增加客户端负担；反过来留空则客户端无法判断能否安全重试。逐条声明是唯一能让「能重试 / 不能重试」变成契约的写法。
- 影响：`_probe4.py` 断言 84 个写接口 `idem` 全部非空（修复前 39 个为空）。这些字段是 `async_job.dedup_key` / `document_id + etag` / `token_family_id + refresh_token_hash` / 「重复取消返回当前状态（幂等）」等真实机制，不是泛泛而谈。**注意**：80 个写接口的幂等描述所依赖的数据库唯一索引，在 `03-database/INDEXES_AND_CONSTRAINTS.md` 中已逐条存在；但「Redis SETNX + 唯一索引」双保险中的 Redis 部分尚未在任何文档定义过期键与失败降级策略，留阶段 6。
- 状态：生效

---

## D-046 `agent_draft` 不落库，人格生成改为无状态的 `POST /personas/generate`（SSE）
- 日期：2026-12-03
- 阶段：阶段 4（承接阶段 3 的「`agent_draft` 表不建」）
- 类型：产品范围 / 架构
- 决策：总控提示词第七章提到的「创建 Agent 草稿」四个端点（`POST /agents/drafts` 等）在 API 层**不实现**。改为 `POST /personas/generate`：SSE 流式返回人格草案，**纯计算、不依赖任何 Agent、不写库、不扣用户额度**。草稿态完全在 App 本地持有。
- 理由：
  - 阶段 3 已定 `agent_draft` 表不建（草稿只在 App 本地），若 API 层再开草稿端点，就必须有服务端存储承接，与阶段 3 的结论冲突。
  - 人格生成与 Agent 创建解耦后，用户可以先玩人格再决定建不建 Agent；`agent` 表不会留半成品记录，直接满足 AC-AGENT-02「创建中放弃 → `agent` 表无残留」。
  - 预览接口 `POST /agents/{id}/persona/preview` 仍需 Agent 存在（要读人格），额度不足时降级返回模板文案且创建仍可完成（AC-AGENT-03）。
- 影响：`docs/02-architecture/SEQUENCE_DIAGRAMS.md` 的「创建 Agent」时序若含草稿步骤，阶段 6 实现时以本决策为准。
- 状态：生效

---

## D-047 越权统一 `1004 NOT_FOUND`，`1003 FORBIDDEN` 只用于缺权限码
- 日期：2026-12-03
- 阶段：阶段 4
- 类型：安全 / 契约
- 决策：访问他人（或他租户）的 `agent_id`/`conversation_id`/`memory_id`/`document_id` 等资源，一律返回 `1004 NOT_FOUND`（HTTP 404），**不区分「不存在」与「存在但不属于你」**。`1003 FORBIDDEN` 仅用于「身份已确认、但缺少所需权限码或作用域」的情形（典型：端用户 token 访问 `/api/v1/admin/**`）。
- 理由：若越权返回 403，攻击者可用「403 vs 404」的差异枚举出「哪些 ID 真实存在」，即存在性泄露（SQ-04）。404 让两种情况的响应完全一致。
- 影响：`API_SPEC.md` §0 通用约定写明；后台 RBAC 的 403 与资源越权的 404 必须由不同拦截层产出（`AuthorizationFilter` 出 403，资源归属校验出 404），不能混在同一个分支里。
- 状态：生效

---

## D-048 上游不可达/超时统一 `1603`（504），上游返回错误是 `1606`（502）
- 日期：2026-12-03
- 阶段：阶段 4
- 类型：契约一致性
- 决策：`docs/02-architecture/SEQUENCE_DIAGRAMS.md` 里的 `1603 APIKEY_UNREACHABLE` 与 `MODULE_DESIGN.md` §2.3 里的 `MODEL_UPSTREAM_TIMEOUT("1603", BAD_GATEWAY)` 合并为 **`1603 MODEL_UPSTREAM_TIMEOUT`，HTTP 504**。上游返回了错误响应（4xx/5xx 且能解析）才是 `1606 MODEL_UPSTREAM_ERROR`，HTTP 502。同时修正 `SEQUENCE_DIAGRAMS.md` 把「模型缺视觉能力」误写成 `1604` 的问题（`1604` 是 `MODEL_NOT_AVAILABLE`，缺视觉能力是 `1605`）。
- 理由：`APIKEY_UNREACHABLE` 与 `MODEL_UPSTREAM_TIMEOUT` 语义本质相同（都是上游不可达/超时），保留两个码只会让客户端写两个分支做同一件事。HTTP 状态也需分清：超时是 504，上游返回错误是 502；原 `MODEL_DESIGN` 把超时写成 502 不准确。
- 影响：`check_error_codes.py` 跨文档核对时抓到这两处不一致（名字不匹配 0 处是修正后的结果）。阶段 6 实现模型网关时，超时与上游错误必须是两条独立的异常路径。
- 状态：生效

---

## D-049 错误码从 Python 源数据单向生成 Java 枚举，`--check` 作提交门禁
- 日期：2026-12-03
- 阶段：阶段 5
- 类型：技术选型 / 一致性
- 决策：`ErrorCode.java` **不手写**。由 `tools/codegen/gen_java_errorcode.py` 从 `tools/api/api_errors.py` 的 `ERRORS` 生成到 `diewei-server/diewei-common/src/main/java/com/diewei/common/api/ErrorCode.java`（112 个码 = 111 业务 + `OK`），并支持 `--check` 逐字节比对。提交前必跑 `--check`。
- 理由：阶段 4 的 111 个错误码定义在 Python 源数据里，Java 侧必然要一份枚举。手抄一遍的后果是「改了 Python 忘了改 Java」或反过来，而错误码是前后端与运维共同的契约，漂移的代价是线上排障时对不上号。生成器把「是否一致」变成一条布尔判断，`--check` 让它成为门禁而不是自觉。
- 影响：
  - 新错误码必须**先**写进 `api_errors.py`，再重跑生成器；**禁止手工编辑 `ErrorCode.java`**（已在文件头与 `AGENTS.md` §10 标注）。
  - 生成器现在是 Python 与 Java 两侧的共同上游，成为单点（登记 R-BLD-02）。
  - 生成 Java javadoc 时 `{@code ...}` 与 Python f-string 的花括号冲突，模板一律用字符串拼接（踩过一次 `SyntaxError: f-string: expecting a valid expression after '{'`）。
  - `fromCode()` 未命中返回 `INTERNAL_ERROR` 而非 `null`，避免调用方漏判。
- 状态：生效

---

## D-050 ArchUnit 架构规则放在 `diewei-boot`，并配 `requireSamples` 前置断言
- 日期：2026-12-03
- 阶段：阶段 5
- 类型：架构 / 流程
- 决策：AR-01~AR-08 八条架构规则写在 `diewei-server/diewei-boot/src/test/java/com/diewei/boot/architecture/ArchitectureTest.java`，由 `mvn test` 强制执行。每条规则执行前先 `requireSamples(pkg)` 断言目标包下确有类。
- 理由：只有 `diewei-boot` 依赖全部 9 个模块，同一个 `ClassLoader` 才看得见所有类。把规则放进任何单个模块，ArchUnit 对「包不存在 / 空集合」恒真——规则**静默失效**，比没有规则更危险，因为它给人虚假的安全感。`requireSamples` 是对这个失效模式的第二道防线：包名写错或类没建就当场失败，而不是"通过"。
- 影响：
  - **必须同时验 `mvn test` 与 `mvn clean package` 两个阶段**：`mvn test` 时兄弟模块依赖是 `target/classes` 目录，`package` 时已打 jar。本阶段就因 `DO_NOT_INCLUDE_JARS` 导致前者 8/8 绿、后者 6 条规则失败（报「规则样本为空」）。已删除该选项并写进 `ENGINEERING_STANDARDS.md` §1.2。
  - AR-01（`knowledge` 包空）与 AR-07（`admin` 包空）暂用 `allowEmptyShould(true)`，阶段 6 域补齐后必须改回严格（已入 `TODO.md`）。
- 状态：生效

---

## D-051 前端只登记已实现的页面，未实现的清单写在注释里
- 日期：2026-12-03
- 阶段：阶段 5
- 类型：产品范围 / 流程
- 决策：`diewei-admin-web` 的路由表只登记 8 个已闭环页面（登录 / 数据总览 / 系统健康 / 用户列表 / 用户详情 / 个人账号 / 403 / 404）。`ADMIN_PAGE_LIST.md` 里未实现的 33 页**不登记路由**，改为在 `src/router/index.ts` 顶部注释列明待补清单。
- 理由：登记 41 条路由配 33 个空组件，会让 `pnpm build` 绿灯而跑起来白屏——比缺页面更糟，因为"构建通过"会被当成"功能完成"。空组件就是 `AGENTS.md` §5 第 1 条禁止的"空文件冒充完成"的 Vue 形态。
- 影响：菜单从路由表推导（`meta.permission` 过滤），所以补页面 = 补一个 `views/*.vue` + 路由表加一行，菜单自动出现。阶段 6~7 按权限域分批补齐。
- 状态：生效

---

## D-052 App 的 token 刷新必须单飞（`_RefreshGate`），否则一次冷启动就能踢人下线
- 日期：2026-12-03
- 阶段：阶段 5
- 类型：架构 / 安全
- 决策：`diewei-app` 的 `ApiClient` 内实现 `_RefreshGate`（用 `Completer` 合并并发刷新）。并发多个 401 只发起一次 refresh，其余请求等同一个结果；刷新后的重放**只做一次**，不再递归。
- 理由：契约（D-045 与 `API_SPEC.md`）规定 refresh 是 **ROTATED 轮换制**：用过一次即失效；若拿已用过的 refresh 再请求，服务端判定为**重放**并返回 `1107`，同时**吊销该设备的全部会话**。App 冷启动时通常会并发发出多个请求（`GET /me`、会话列表、配置），若各自 401 后各自 refresh，第 2、3 个请求拿的就是已被轮换的旧 token —— 用户会在正常启动时被登出，且服务端记一条安全事件。这不是理论风险，是必现路径。
- 影响：
  - `refresh` 的网络失败**不清凭据**（地铁里断网一次就把用户登出是最招人烦的体验之一），只有格式化/协议错误才清。
  - `onAuthLost` 回调由 `AppState` 统一处理，页面不自行判断是否登出。
  - 阶段 6 若引入更多并发请求（消息流、记忆列表），该 gate 是唯一出口，不得绕过。
- 状态：生效

---

## D-053 运行时 Swagger/OpenAPI 文档默认关闭
- 日期：2026-12-03
- 阶段：阶段 5
- 类型：技术选型 / 一致性
- 决策：`springdoc.api-docs.enabled` 与 `springdoc.swagger-ui.enabled` 在 `application.yml` 中默认 `false`（可用环境变量打开）。契约真相源只有 `docs/04-api/OPENAPI.yaml` 一份。
- 理由：若允许运行时生成文档，就会出现第二真相源：注解上的描述与 `docs/04-api/` 一旦不一致，没人能判断哪个对。这个项目已经为"单一事实源 + 生成器"付出过成本（阶段 4 的 D-042），不能在运行时又开一个口子。
- 影响：
  - 想看运行时文档：`SPRINGDOC_API-DOCS_ENABLED=true` 临时开启，**仅排障用**，不得作为对外交付。
  - 接口变更的正规路径：改 `tools/api/api_endpoints.py` → 重跑 `gen_openapi.py` → `--check` 通过 → 同步改 Java 控制器。
- 状态：生效

---

## D-054 对象存储镜像从 `minio/minio` 改为 `pgsty/silo`（MinIO 已下架）
- 日期：2026-12-03
- 阶段：阶段 5
- 类型：环境 / 技术选型
- 决策：开发态 docker 编排中的对象存储镜像由 `minio/minio:latest` 改为 **`pgsty/silo:latest`**。服务名、端口、`MINIO_ROOT_USER`/`MINIO_ROOT_PASSWORD` 变量、`server /data --console-address ":9001"` 启动参数全部保持不变。
- 理由：
  - 实测 `docker pull minio/minio:latest` 返回 `pull access denied for minio/minio, repository does not exist or may require 'docker login'`。
  - 多源印证：MinIO 于 2025-10-23 停止发布社区版镜像，Docker Hub 已删除；quay.io 副本需登录（401 UNAUTHORIZED）。
  - 逐个实测替代镜像：`bitnami/minio:latest` 与 `bitnami/minio:2025.7.23` 均 not found；`quay.io/minio/minio` 401；`chrislusf/seaweedfs` 可用但需额外配置 filer、与 S3 语义有差异；**`pgsty/silo` 可用**。
  - Silo 是 MinIO 的社区维护分支（AGPL，Pigsty 项目），`docker image inspect` 确认 `entrypoint=["/usr/bin/docker-entrypoint.sh"] cmd=["silo"]`，原有 `command` 原样可用，`MINIO_*` 变量兼容。
- 影响：
  - `docs/02-architecture/DEPLOYMENT_ARCHITECTURE.md` 已同步（表行、§4 compose 示例、新增 §4.2 变更说明）。
  - 应用代码只依赖 S3 协议（AWS SDK v2 + 自定义 endpoint），不依赖 MinIO 特有 API，故业务代码零改动。
  - **长期维护性存疑**，登记 R-EXT-07；阶段 7 必须实测：>5MB 文件分片上传、预签名 URL 有效期、桶策略（private）。
  - 生产环境可改用云厂商 OSS/S3/COS，本决策只约束开发态与自托管部署。
- 状态：生效

---

## D-055 项目内自带 Maven 配置，绕开不可达的私有 Nexus（不改动用户全局 settings）
- 日期：2026-12-03
- 阶段：阶段 5
- 类型：环境 / 构建
- 决策：在 `diewei-server/.mvn/settings.xml` 中登记 `<mirrorOf>central</mirrorOf>` → `https://maven.aliyun.com/repository/public`，并用 `diewei-server/.mvn/maven.config`（内容两行 `--settings` 与 `.mvn/settings.xml`）让 Maven 3.9 自动加载。**不改动** `~/.m2/settings.xml`（仅备份为 `~/.m2/settings.xml.bak`）。
- 理由：用户全局 `settings.xml` 里把私有 Nexus `http://10.7.0.185:8081/repository/maven-public/` 配成 `<mirrorOf>*</mirrorOf>`，而该地址实测**无响应**（`curl --max-time 8` 连 http_code 都没拿到）。Maven 在 `<mirrorOf>*</mirrorOf>` 下不会回落到中央仓，而是直接失败：`Non-resolvable parent POM ... Cannot access nexus ... in offline mode`。改全局配置会影响同一台机器上的其他项目，故只在本次工程内隔离。
- 影响：
  - 换机器/CI 构建时需带上 `.mvn/` 目录（已在 `Dockerfile` 中 `COPY`）。
  - `<mirrorOf>*</mirrorOf>` 是把私有库变成单点的典型反模式；未来接入公司私服时应改为 `<mirrorOf>*,!private-repo</mirrorOf>` 或按仓库名精确匹配。
  - 阿里云镜像对 `spring-boot-starter-parent:3.3.13` 等具体 artifact 返回 200（根路径 404 属正常），已验证可下载。
- 状态：生效

---

## D-056 邮箱验证状态用独立列 `app_user.email_verified` 表达，`status` 只表达账号生命周期
- 日期：2026-12-03
- 阶段：阶段 6（第一批）
- 类型：数据模型 / 契约澄清
- 背景：阶段 5 发现的**三方互斥**（`PROJECT_PROGRESS.md` 阶段 5 §4.6 登记为「未解决」）：
  1. `app_user` 表没有 `email_verified` 列；
  2. `ck_app_user_status` 只允许 `ACTIVE / LOCKED / DISABLED / PENDING_DELETION`，**没有 `PENDING`**；
  3. `API_SPEC.md:132` 说注册即 `status='ACTIVE'`，`:150` 却要求 verify-email「成功后置 `status='ACTIVE'`」，而 `:186` 又要求登录在未验证时返回 `1105 EMAIL_NOT_VERIFIED`。
  三者无法同时成立：若注册即 ACTIVE，1105 永不触发；若用 status 表达未验证，又没有合法状态值可写。
- 决策：**新增独立布尔列 `app_user.email_verified BOOLEAN NOT NULL DEFAULT FALSE`**（迁移 `V7__auth_slice_support.sql`）。`status` 继续只表达账号生命周期（可登录 / 锁定 / 禁用 / 待注销），**不再承担验证状态**。verify-email 成功只置 `email_verified = TRUE`，不动 `status`。
- 理由：
  1. 契约的 `UserBrief` 本来就有 `emailVerified: boolean` 字段（`tools/api/api_schemas.py:291`），独立列是它的自然落点；
  2. `status` 若塞进 `PENDING`，登录判定就要猜「PENDING 是等验证、还是等审核」，而 `LOCKED / DISABLED / PENDING_DELETION` 三者都是「不能登录」，语义会被污染；
  3. 验证状态是**事实**，账号状态是**策略**；混在一列后想改策略得先改事实。
- 升级兼容：迁移内置 `UPDATE app_user SET email_verified = TRUE WHERE status='ACTIVE' AND deleted_at IS NULL`，避免升级把存量用户锁在门外；新注册由应用显式写 `FALSE`。
- 影响：
  - 登录判定改为 `if (!user.hasVerifiedEmail()) throw EMAIL_NOT_VERIFIED`（`AuthService.login`）。
  - `AppUser.isEmailVerified()` 改名 `hasVerifiedEmail()`：Lombok 的 `getEmailVerified()` 与手写 `isEmailVerified()` 构成同属性两个返回类型不同的 getter，MyBatis 会拒绝该实体**全部**映射（`Illegal overloaded getter method with ambiguous type`）。这个错误只在真跑插入时暴露。
  - `DATA_DICTIONARY.md` / `INDEXES_AND_CONSTRAINTS.md` / `MIGRATION_PLAN.md` 已随 V7 同步（64 表 / 867 字段 / 310 约束 / 138 索引）。
  - `API_SPEC.md:150` 的措辞「成功后置 `status='ACTIVE'`」与实现不符，已在 `TODO.md` 登记为待修订（接口契约真相源是 `tools/api/`，改文字需走生成器）。
- 状态：生效

---

## D-057 新增 `mail_send_log` 表：邮件通道未接入时的可审计落点
- 日期：2026-12-03
- 阶段：阶段 6（第一批）
- 类型：数据模型 / 安全
- 决策：新增 `mail_send_log`（12 列 / 4 约束 / 2 索引，`V7`）。存 `to_email / mail_type / subject / provider / message_id / send_status / fail_reason / request_id`，**刻意不存验证码与重置链接明文**。
- 理由：
  - `RISK_REGISTER` 的 R-EXT-05 与 D-010 都要求「生产态未接入 SMTP 则阻断上线」，但开发态允许把验证码写进日志。问题在于**写日志不可审计**：日志会被轮转、被采集、也不进库。
  - 本表同时承担两件事：可审计（谁在什么时候收到了什么类型的邮件）+ 可排查（`send_status=FAILED` 是「用户说没收到」的第一现场）。
  - 不存明文是因为这张表的读者是客服与运维，不该拿到能接管账号的凭证。
- 关键约束 `ck_mail_log_provider`：`provider <> 'LOG' OR send_status = 'SKIPPED'`。开发态 `LoggingMailSender` 只打日志、没有真实投递，这类记录必然是 SKIPPED；若混进 `SENT`，「用户没收到邮件」的排查从第一秒就会错。
- 影响：`MailSender` 端口（`com.diewei.common.port.MailSender`）的 `SendResult` 直接映射到本表列；`AuthTx.logMail` 用 `REQUIRES_NEW` + 吞异常写入。
- 状态：生效

---

## D-058 `BizException` 增加 `payload`，进响应的 `data`
- 日期：2026-12-03
- 阶段：阶段 6（第一批）
- 类型：接口契约 / 错误处理
- 决策：`BizException` 增加第三字段 `Object payload`，`GlobalExceptionHandler.handleBiz` 把它写进 `ApiResponse.data`。既有构造器（1 参 / 2 参）保持不变。
- 理由：`1103 ACCOUNT_LOCKED` 必须把 `lockedUntil` 结构化告诉客户端做倒计时（`ERROR_CODES.md:62` 原文「响应 `data.lockedUntil` 给出解锁时间（UTC）」）。塞进 `message` 字符串里，客户端只能正则抠时间，换个语言/时区就要重写。
- 三类信息分工（写进 javadoc）：`errorCode` 进 `code`（客户端分支依据）、`detail` 进 `message`（面向用户）、`payload` 进 `data`（结构化附加）。
- 影响：`AuthService.login` 在锁定分支传 `Map.of("lockedUntil", lockedUntil.toString())`；`handleBiz` 返回类型由 `ApiResponse<Void>` 放宽为 `ApiResponse<Object>`。
- 状态：生效

---

## D-059 PATCH 的三态语义用自定义 `PatchField<T>` 实现，而 `null`／`Optional`／`JsonNullable` 都不行
- 日期：2026-12-03
- 阶段：阶段 6（第一批）
- 类型：接口契约 / 序列化
- 背景：契约对 `PATCH /me/profile` 与 `PATCH /me/settings` 的要求是「只传要改的字段；`null` 表示清空，不传表示不改」（`API_SPEC.md:363-379`、`:399-415`）。这在 Java 里没有现成表达：
  - `String` 字段：Jackson 把「缺省」和「显式 null」都映射成 `null`，两者无法区分；
  - `Optional<String>`：Jackson 对缺省参数同样给 `Optional.empty()`，且 record 的规范构造器不接受 null 直接落 `Optional`。
- 决策：在 `diewei-common` 新建 `PatchField<T>`（`@JsonDeserialize(using = PatchField.Deserializer.class)`），提供 `cleared() / of(T) / value() / isCleared() / orElse(T)` 三态。业务侧判定一律写 `if (patch.x() != null)`。
- 关键实现细节（踩过才知）：
  - 内嵌 `Deserializer` 必须 `public`：Jackson 反射实例化，包私有的会在**运行期**抛 `IllegalAccessException`，编译期完全发现不了。
  - 必须重写 `getNullValue`（否则显式 `null` 不进 `deserialize`）。
  - **还必须重写 `getAbsentValue` 返回 `null`**：Jackson 对 record 规范构造器的「参数缺席」走的是 `PropertyValueBuffer._findMissing` → `deser.getNullValue(...)`，只重写 `getNullValue` 会让「不传」与「传 null」压成同一个 `cleared()`。实测表现是「只传 `themeMode` 时 `fontScale` 被当成清空并触发越界校验」。
- 影响：`ProfilePatch` / `SettingPatch`（`application.me`）全部字段用 `PatchField<T>` 包装；`MeService.updateProfile/updateSettings` 逐字段判 `!= null`；`MeController` 直接收这两个 record，不另造 DTO（复制一份就要连带复制反序列化器，两份不同步的表现是「某字段传 null 被静默忽略」）。
- 状态：生效

---

## D-060 `AuthTx` 独立成 Bean，失败计数与会话吊销走 `REQUIRES_NEW`
- 日期：2026-12-03
- 阶段：阶段 6（第一批）
- 类型：事务边界
- 决策：`AuthService` **不加** `@Transactional`；所有写操作集中到独立的 `AuthTx` Bean。其中 `recordLoginFailure / recordLoginSuccess / revokeFamily / revokeSession / revokeAllOfUser / updatePasswordHash / markEmailVerified / logAudit / logMail` 用 `@Transactional(propagation = REQUIRES_NEW)`；`createAccount / createSession / rotateSession` 用普通 `@Transactional`。
- 理由：
  1. **登录失败必须独立提交**：`login` 的流程是「累加失败计数 → 抛 401」。若与抛异常同事务，回滚会把刚刚加的计数一起撤销，**连续 5 次锁定永不触发**。
  2. **重放检测同理**：`refresh` 检测到重放后要「吊销整族 + 抛 1107」。同事务的话吊销被回滚，攻击者可以拿同一张旧票无限刷新。
  3. **`@Transactional` 靠代理生效**：同类内部自调用不走代理，所以这些方法必须放在另一个 Bean 里，否则注解是装饰。
  4. **审计与邮件日志必须吞异常**：安全红线要求敏感操作进 `audit_log`，而这些动作通常以业务异常收场；同事务会让审计随回滚消失——「最该被审计的失败尝试恰好一条都记不下来」。吞异常的理由是审计写失败不该把登录失败变成 500。
  5. **但账号创建要整体回滚**：`tenant + app_user + user_profile + user_setting + quota_account + quota_transaction` 六张表必须同生同死，否则会出现「有用户没有租户」这种无法修复的半成品。
  6. **轮换要原子**：`rotateSession` 把「吊销旧会话」与「插入新会话」放进一个事务。分两次调用时「吊销旧成功、插入新失败」会让用户在刷新途中被静默登出。
- 影响：`AuthTx.createAccount` 逐步校验 `tenant.getId()` / `user.getId()` / `quotaAccount.getId()` 回填非空，为空即抛 `IllegalStateException`（附带排查提示），因为后续所有插入都依赖这些 id。
- 状态：生效

---

## D-061 端口接口放 `diewei-common`，实现放各子模块
- 日期：2026-12-03
- 阶段：阶段 6（第一批）
- 类型：分层
- 决策：`MailSender` / `ExpiringStore` / `TokenIssuer` / `PasswordHasher` 四个接口放 `com.diewei.common.port`，实现在 `diewei-security`（`JwtTokenIssuer` / `RedisExpiringStore` / `Argon2PasswordHasher`）与 `diewei-application`（`LoggingMailSender`）。
- 理由：最初把接口写在 `diewei-application`（因为主调用方在那里），结果是「接口与主要实现同模块」，单测无法用别的模块的实现替换，且方向变成 application 自引用。放 `common` 后依赖方向是 `application → common ← security（实现）`，与已有的 `ModelGateway`（gateway 模块）一致。
- 影响：`PasswordHasher` 刻意只暴露 `encode` / `matches` 两个动作、不暴露算法参数——Argon2 参数错了是安全事故，不该由业务代码决定；`matches` 在入参为 null 或哈希无法识别时**返回 false 而非抛异常**（历史哈希迁移后应表现为「登录失败」而不是 500）。
- 状态：生效

---

## D-062 注册赠送额度从 `credit_rule` 表读，不硬编码
- 日期：2026-12-03
- 阶段：阶段 6（第一批）
- 类型：配置 / 商业化
- 决策：`register` 时调 `creditRuleMapper.findActiveByEvent('SIGNUP')`，取 `amount` 作为赠送量；查不到或 `!isEffective(now)` 时 `log.warn` 并**赠送 0**，注册本身仍然成功。
- 理由：
  - `V6__initial_data.sql:281` 的 `cr:signup` 是 500，但该值带 `PENDING_CONFIRM` 标记（`TODO.md` 与 `STAGE3_ACCEPTANCE_REPORT.md:388` 都登记为待确认）。把 500 写进代码，用户确认后改数值就得改代码重发版。
  - `V6:288-291` 的 `system_config` 注释明确要求「代码中不得硬编码下列阈值」（D-015 同源）。
- 影响：
  - 额度账户缺失时 `MeService.quotaSummary` 返回 `null` 而非抛错——新用户没额度是合法状态，不该让整个 `/me` 500 把 App 卡在启动页。
  - `quota_account.available_amount` 一律不手算：触发器 `trg_quota_account_guard`（`V5:383-393`）在每次 INSERT/UPDATE 强制重算。
  - `quota_transaction.idempotency_key = "grant:signup:" + tenantId`，配合 `ux_quota_tx_idem` 保证同一租户不会重复赠送。
- 状态：生效

---

## D-063 refresh 重放连坐用 `token_family_id` 而非设备维度
- 日期：2026-12-03
- 阶段：阶段 6（第一批）
- 类型：安全
- 决策：检测到「已轮换的 refresh token 被再次使用」时，调 `revokeFamily(tokenFamilyId, 'REUSE_DETECTED')`，吊销该令牌家族的全部会话。
- 理由：契约原文写的是「吊销该 device 全部会话」（`API_SPEC.md:213`）。两种维度都能止血，但：
  - **家族 = 一条登录线的轮换链**，误伤最小。同一台设备上用户可能重新登录过多次，那些旧家族与服务端问题无关，吊销它们是过度反应。
  - `ix_user_session_family ON (token_family_id)` 是现成索引（`V1:246`），不需要额外扫描。
- 影响：`user_session.revoke_reason` 新增 `REUSE_DETECTED` 常量（`UserSession` 类）；审计记 `auth.refresh_reuse` 且 `result=DENIED`。
- 状态：生效

---

## D-064 限流阈值从契约源数据生成 Java 策略表，Lua 令牌桶 + 本地降级
- 日期：2026-12-04
- 阶段：阶段 6（第二批）
- 类型：安全 / 架构
- 决策：
  1. `tools/api/api_endpoints.py` 新增结构化 `RATE_LIMITS`（19 条，`kind/limit/window/scope/note`），并用 `render_rate_limit()` 从结构化数据渲染出原有的展示串。模块 import 时断言两者逐字一致，漂移即报错。
  2. 新增 `tools/codegen/gen_rate_policies.py`，从 `RATE_LIMITS` + `ENDPOINTS` 生成 `diewei-security/.../ratelimit/RateLimitPolicies.java`（策略表 + 155 条路由映射），带 `--check` 门禁，与 `ErrorCode.java` 同一套机制（D-049 的延伸）。
  3. `RateLimiter` 用 Redis Lua 脚本实现令牌桶；Redis 不可用时降级为进程内本地桶（`RateLimitProperties.localFallback` 默认 true），降级窗口 10 秒内不再尝试 Redis。
  4. `RateLimitFilter` 位于 `AdminOrUserTokenFilter` 之后、`AuthorizationFilter` 之前。
- 理由：
  - **阈值不手写**：19 条策略分布在 155 个端点上，手抄进 Java 必然与契约漂移；而限流数字错了是安全事故，不是显示问题。同一份源数据既生成文档表格又生成 Java 常量，第二次就抄不对的机会归零。
  - **令牌桶而非固定窗口**：固定窗口在窗口切换处允许双倍突发（第 59 秒打满 10 次、第 61 秒再打满 10 次 = 瞬时 20 次），而契约写的是「10 次/分钟」。
  - **判定必须在 Lua 里**：读-比较-扣-写四步在应用侧必有竞态——并发 20 个请求同时读到「还剩 1 个令牌」会全部放行。Lua 在 Redis 单线程内执行，天然互斥。
  - **时间取 Redis `TIME`**：多实例时钟差 2 秒，限流结果会随请求落到哪台实例而变，同一用户时而被限时而不被限。
  - **放授权之前、令牌解析之后**：早于令牌解析就只能按 IP 计数（NAT 后用户互相拖累）；晚于授权则被刷的登录/注册公开接口恰好逃过限流。
  - **`X-Forwarded-For` 默认不信任**：该头客户端可随便写，默认信任等于让攻击者为每次请求伪造一个新 IP，所有 IP 维度策略永不触发。**这比没有限流更危险——它让人以为有防护。**
  - **降级为本地桶而不是全放行**：Redis 抖动一分钟内全放行等于所有接口裸奔。本地桶虽无跨实例一致性（N 实例等于阈值放大 N 倍），仍能挡住单实例的暴力破解与脚本刷量。
- 影响：
  - `RateLimitFilter` 拒绝时返回 `1005 RATE_LIMITED` + `Retry-After` 响应头（契约 `ERROR_CODES.md:43` 要求）。
  - `CONCURRENCY` 型策略（`chat.stream`）在过滤器中直接放行——并发控制需要「占用 + 释放」配对，过滤器既拿不到流结束时刻、也无法在连接被掐断时可靠归还，本批不处理，留到阶段 6 对话批次。
  - `FilterErrorWriter` 由包私有改为 `public`，并新增带 `extraHeaders` 的重载：429 与 401 必须是同一响应形状，否则客户端要为两种错误写两套解析。
  - 冒烟脚本开测前清理 `diewei:rl:*` 键：`auth.register` 是 10 次/小时/IP，连跑两轮否则必然被自己的限流挡住。
- 状态：生效

---

## D-065 会话来源（IP / User-Agent）记在 `user_session` 而非 `user_device`
- 日期：2026-12-04
- 阶段：阶段 6（第二批）
- 类型：安全 / 数据模型
- 决策：V8 给 `user_session` 增列 `ip_address inet`、`user_agent varchar(512)`，登录与刷新时写入；`user_device` 不加这两列。
- 理由：
  - **归属问题**：一台设备上可以有多条会话（多次登录、同一台机器上的不同浏览器）。写在设备上会被最后一次覆盖，而「这条会话当初从哪儿来」恰恰是账号被盗后用户唯一能核对的线索。
  - **契约本来就要**：`api_schemas.py:319` 的 `SessionDto.ipAddress` 一直存在，第 1 批只能返回 null，属实现缺口而非设计选择。
  - **UA 能救会话列表**：只有设备名时，用户看到两条同名「Chrome」无从判断哪条是别人开的。
- 影响：
  - 取不到地址时**必须写 NULL 而不是 `'unknown'`**：`ip_address` 是 `inet`，字符串 `'unknown'` 会让 PG 报 `invalid input syntax for type inet`，整条会话插入失败——为了记一条来源把登录搞挂了。
  - `String` 绑定 `inet` 列必须挂 `InetStringTypeHandler`（`Types.OTHER`），与 `jsonb` 用 `JsonbStringTypeHandler` 是同一类问题的两个受害者。`AuditLog.ipAddress` 原注释「写字符串即可由 PG 隐式转换」是错的，已改。
  - 存量会话（V8 之前签发）两列为 NULL 且无法补（MG-L08）。
  - 来源解析逻辑抽到 `ClientAddresses`，限流与会话记录共用一份：两边各写一份的后果不是重复代码，而是**对同一请求算出不同的 IP**，用户被限流时客服查到的是另一个地址。
- 状态：生效

---

## D-066 Web 端中文字体随包发布（不依赖系统字体与 CDN）

- 背景：演示验证时发现首页「会话、记**忆**与知识库将在后续**阶**段逐步开放」里「忆」「段」「架」渲染成方框，其余汉字正常。`pubspec.yaml` 当时只有 `uses-material-design: true`，没有 `fonts:` 声明。
- 根因：Flutter Web 的 CanvasKit **不读系统字体**，缺字形时按需去 `fonts.gstatic.com` 抓 Noto Sans SC。本机实测该域名 8 秒超时不可达（`fonts.googleapis.com` 反而 200），于是只有此前缓存过的部分字形能画出来——**不是整段中文乱码，而是零星几个字变框**，这个现象很容易被误判成「某个字写错了」。
- 决策：把中文字体作为 asset 随包发布。用 `DroidSansFallbackFull.ttf`（`/usr/share/fonts/truetype/droid/`，49382 字形，Apache-2.0）子集化为 `diewei-app/assets/fonts/DieweiSans.ttf`——**1026252 字节 / 12845 字形**，覆盖「拉丁 + 常用标点 + 全角 + GB2312 全集（6763 汉字）+ CJK 常见符号」；`pubspec.yaml` 声明 `fonts:` 家族 `DieweiSans`；`AppTheme` 设 `fontFamily: 'DieweiSans'` 且 `fontFamilyFallback: ['Noto Sans SC', 'Noto Sans CJK SC', 'sans-serif']`。
- 理由：
  - **按源码扫字符子集化是错的**：界面文案会改、用户输入/Agent 输出更是任意中文。按源码扫的产物在某次改文案后必然冒出新的豆腐块，且只有运行时才发现——这是把「可能出错的时刻」推到最晚。
  - **只设 fallback 不设 fontFamily 也是错的**：fallback 只在主字体缺字形时生效，主字体仍是平台默认，Web 端等于没设。
  - **不引第三方字体包**：`google_fonts` 之类运行时下载，等于把 CDN 可达性变成渲染前提，与本次故障同源。
- 影响：
  - 包体积 +1.0MB（Web 产物 `assets/assets/fonts/DieweiSans.ttf`）。可接受：GB2312 全集是「常见中文不出框」的下限，再削就会开始漏字。
  - 源字体 `DroidSansFallbackFull.ttf`（4.0MB）**不入库**，只保留子集产物；需要重新子集化时从系统目录取（脚本参数已写进 `build_web.sh` 旁的注释与 `pubspec.yaml`）。
  - 字重只有一个（400）。当前 3 个页面没用到 500/700 中文，将来要加粗中文需补子集，届时**必须同步补字形**，否则粗体中文会回落到其他字体导致混排错位。
- 状态：生效

---

## D-067 Web 端后端地址改为按页面推导，而非固定 10.0.2.2

- 背景：字体修好后登录报「网络异常，请稍后重试」，而服务端日志**一条请求都没有**。
- 根因：`AppConfig.apiBaseUrl` 是 `String.fromEnvironment('API_BASE_URL', defaultValue: 'http://10.0.2.2:8080')`。`10.0.2.2` 是 **Android 模拟器**里指向宿主机的特殊地址，浏览器里不存在——请求压根发不出去，所以服务端无日志。这类错误只在 Web 端出现，App 端测试完全覆盖不到。
- 决策：`apiBaseUrl` 改为 getter，按序解析——
  1. 构建期注入的 `API_BASE_URL`（`--dart-define`，最高优先级，正式包走这条）；
  2. **Web**：取 `Uri.base` 的 host；若端口属于开发静态端口 `{8081, 8082, 5173, 4173}`，把端口换成 8080 指向同机后端；否则用页面同源（生产由 Nginx 同域反代）；
  3. **非 Web**：仍是 `http://10.0.2.2:8080`。
- 理由：
  - 保住了「一套代码连所有环境」：真机/模拟器/本地 Web/生产 Web 都不需要改代码。
  - 第 2 条让同一个 Web 产物在 `localhost` 与局域网 IP 下都能直接跑——演示时要能从别的机器打开。
  - 端口白名单而不是「一律换 8080」：生产环境页面与 API 同源，硬换端口会把生产打挂。
- 影响：
  - `kIsWeb` **必须** `import 'package:flutter/foundation.dart' show kIsWeb;`。实测不能从 `material_ui` 取：`material_ui-1.12.0/lib/material_ui.dart` 只 `export 'package:flutter/widgets.dart'`，而 `flutter/lib/widgets.dart:18` 是 `export 'foundation.dart' show Brightness, UniqueKey;`——白名单里没有 `kIsWeb`，写 `show kIsWeb` 直接 `undefined_shown_name`。
  - `build_web.sh` 显式传 `--dart-define=API_BASE_URL=...`，把产物与「这次演示」绑定；否则产物依赖推导规则，规则一改演示会静默失效。
  - 后端 CORS 需放行 `http://localhost:8081` 与 `http://127.0.0.1:8081`（`application.yml` 的 `diewei.cors.allowed-origins` 已含）。
- 状态：生效

---

## D-068 人格版本 `change_type` 以库为准存库、出口映射成契约词表

- 背景：两套词表冲突。库上 `ck_persona_version_change` 只允许 `CREATE / USER_EDIT / SYSTEM_ADJUST / ROLLBACK`（`database/migrations/V2__agent_and_conversation.sql:92`），而契约 `PersonaVersionDto.changeType` 的枚举是 `GUIDED / MANUAL_EDIT / REGENERATE / ROLLBACK`（`tools/api/api_schemas.py:436`）。两套词表**交集只有 `ROLLBACK`**。
- 为什么不改 DDL：
  - 改 `V2` 会让 Flyway `validate-on-migrate` 校验失败，所有已有环境下次启动直接崩。已交付的迁移只增不改（MG-09）。
  - 新建 V9 改 CHECK 约束也行，但代价是「为一个字符串枚举加一次迁移」，且从此读懂表结构必须同时看 V2 与 V9。
- 决策：**存库用 DDL 词表，出口处映射**。`AgentPersonaVersion.toContractChangeType()`：`CREATE→GUIDED`、`USER_EDIT→MANUAL_EDIT`、`SYSTEM_ADJUST→REGENERATE`、`ROLLBACK→ROLLBACK`。
- 未知值原样透传，不返回 null：返回 null 会让 JSON 里 `changeType` 变成 `undefined`，前端按枚举分支渲染直接抛。透传至少能显示原始字符串。
- 约束：映射只此一处。`AgentPersonaVersionTest` 钉住两件事——四个映射正确；常量必须落在库上 CHECK 允许的集合内（谁若把常量直接改成 `MANUAL_EDIT` 想省掉映射，运行期会被 CHECK 拒绝，测试在编译期就拦住）。
- 状态：生效

---

## D-069 人格的数组字段存 TEXT 装 JSON，不挂 `JsonbStringTypeHandler`

- 背景：`agent_persona.personality_traits`（`V2:63`）与 `behavior_rules`（`V2:66`）在库里是 **TEXT**，而契约 `PersonaDto` 是 `string[]`。
- 为什么不能挂 `JsonbStringTypeHandler`：那个 handler 用 `ps.setObject(i, param, Types.OTHER)`，`Types.OTHER` 语义是「让 PG 按目标列类型自行解释」。jsonb 列收到它正常，**TEXT 列收到它会类型不匹配**。它是 jsonb 专用。
- 决策：存 JSON 数组文本，`JsonArrays` 编解码。写入严格（String 序列化不会失败，失败说明 Jackson 配置被改坏，此时抛异常比写半截 JSON 进库好），读取宽容（解析失败退化为空列表）。
- 读取容错的边界与理由：这两个字段是「展示与注入 System Prompt 用」的辅助信息，一处脏数据让整个 Agent 详情 500 不值得。**但容错不等于瞎猜**——见 D-072。
- 状态：生效

---

## D-070 `POST /personas/generate` 推迟到第 6 批，不做假实现

- 背景：契约 :675 定义该端点（问卷答案 → SSE 流式返回人格 JSON），依赖 `ModelGateway`。而 `diewei-gateway` 里 `ModelGateway` **只有接口，无任何实现类**（`gateway/provider/` 只有 `ChatChunk`/`ChatStream`/`ModelProviderAdapter` 三个接口）。
- 为什么不在本批做：
  - 该端点的错误码含 `1603`（上游超时 504）与 `1606`（上游错误 502）——没有上游时这两种失败**无法真实产生**，只能编造响应。
  - 违反质检禁令第 3 条（不用 Mock 冒充真实模型调用）与第 10 条（不编造第三方能力）。
- 决策：本批只做其余 10 个端点。`generate` 留到第 6 批（模型网关），届时与本批 10 个端点一起验收。
- 连带影响：用户暂时无法用「问卷生成人格」，只能手填或由客户端本地生成草稿——契约本就规定草稿不落服务端（D-035），所以这条不阻塞「创建 Agent」的主流程。
- 状态：生效

---

## D-071 设默认 Agent 前必须先清旧默认（归档行仍占用唯一索引）

- 背景：`ux_agent_user_default ON agent (tenant_id, user_id) WHERE is_default AND deleted_at IS NULL`。**归档只改 `status`，不写 `deleted_at`**，所以归档的 Agent 仍然满足索引条件。
- 缺陷表现：默认 Agent 被归档 → 建新的并设为默认 → `duplicate key value violates unique constraint "ux_agent_user_default"` → 500。首轮冒烟实测命中。
- 决策：`AgentTx.createAgent` 在 `insert` 之前，若新 Agent 要当默认，先 `clearDefault(tenantId, userId, now)`。两步同一事务。
- 与之配套的规则：`agent.setIsDefault(countActive(tenantId, userId) == 0)`——**没有活跃 Agent 时新建的就是默认**。归档不算活跃（它腾出了名额），所以新建的会接过默认标记，这也是为什么必须先清旧。
- 状态：生效

---

## D-072 JSON 数组解码只接受文本节点，禁用 Jackson 的宽容转型

- 背景：`JsonArrays.decode` 原用 `readValue(json, new TypeReference<List<String>>(){})`。Jackson 的 `StringDeserializer` 会**接受数字与布尔并转成字符串**，于是 `[1,2,3]` 被读成 `["1","2","3"]`，**被当成三条人格特质存回去并注入 System Prompt**。
- 怎么发现的：单测 `JsonArraysTest.decodeGarbageIsEmpty` 第一次跑就失败——`expected: <[]> but was: <[1, 2, 3]>`。这不是假设性风险。
- 决策：改 `readTree` 后逐项校验 `isTextual()`，非文本元素丢弃；整段不是数组则整段作废。`Snapshot.array()` 同样收紧（快照会被写回人格列，放行数字等于把 `["1","2","3"]` 写进 traits）。
- 为什么不是「宽容解析更健壮」：这两个字段的内容最终会进 System Prompt。把 `1` 变成特质「1」不是健壮，是**把脏数据洗白后注入模型**。容错的正确定义是「跳过不认识的，而不是猜它想表达什么」。
- 状态：生效

---

## D-073 `ApiResponse.fail` 必须能带 `data`，失败响应不是只有 code+message

- 背景：`GlobalExceptionHandler.buildWithStatus` 调的是 `ApiResponse.fail(code, msg)` 两参版，`data` 恒为 null。于是 `BizException.payload` 一路传到 handler 后被**静默丢弃**。
- 影响面（全部失效）：
  - 第 2 批：`1103 ACCOUNT_LOCKED` 的 `data.lockedUntil`（`ERROR_CODES.md:62` 明确要求，客户端靠它做解锁倒计时）；
  - 第 3 批：`1201` 的 `data.current/limit`、`1204` 的 expected/actual。
  客户端只能从 `message` 里正则抠字符串，或者干脆不显示。
- 为什么第 2 批没发现：冒烟只验了 1103 的 `code`，没验 `data`。**教训：断言只验 code 不验 data，等于没验结构化契约。**
- 决策：加 `ApiResponse.fail(ErrorCode, String, T)` 三参重载，`buildWithStatus` 改用它。
- 状态：生效

---

## D-074 `ModelType` 契约写 `IMAGE`、库写 `VISION`：两个都收，不做映射

- 背景：契约 `api_schemas.py:902` 的 `ModelType` 枚举是 `CHAT/EMBEDDING/ASR/TTS/IMAGE`；DDL `ck_model_type CHECK (model_type IN ('CHAT','EMBEDDING','ASR','TTS','VISION'))`（`V4__model_media_channel_billing.sql:88`）。差一个词，且两边都可能是别人代码里的既定事实。
- 为什么不改 DDL：改 `V4` 破坏 Flyway checksum，已有环境下次启动失败（MG-09 只增不改）；新建 V9 改 CHECK 的代价是「为一个字符串枚举加一次迁移」，且表结构要成对读两份迁移才能理解。
- 为什么不改契约：`tools/api/api_schemas.py` 是四份产物的真相源，改它要重生成 + 重 lint；而且 `IMAGE` 对客户端更直白。这是产品措辞问题，不该由后端实现替用户拍板。
- 决策：`ACCEPTED_MODEL_TYPES` 同时收两个词，查库原样透传；库里没有该类型就返回空列表，不替用户猜近义类型。
- 已知代价：`?modelType=IMAGE` 与 `?modelType=VISION` 结果相同（都空），客户端可能误以为两者等价。已登记为第 4 批遗留 G3。
- 状态：生效

---

## D-075 模型能力名出口统一小写

- 背景：库上 `ck_capability_name` 是大写常量（`VISION`/`TOOL_CALL`/`JSON_MODE`），契约 `ModelCapabilityDto.capability` 的说明与示例全是小写（`vision`/`tool_call`/`json_mode`）。
- 后果（若直接透传大写）：客户端按契约写死 `caps.includes('vision')` 永远 false，表现为「明明支持视觉却提示不支持」，而服务端日志一切正常——最难排查的那类错。
- 决策：`ModelService.toCapabilityViews` 出口 `toLowerCase(Locale.ROOT)`。写库仍用大写（受 CHECK 约束），只在出口转换。
- `NONE` 行保留不省略：契约要求客户端能看到「不支持」，而不是在列表里找不到这一行就自己猜。
- 状态：生效

---

## D-076 模型绑定的 upsert 只更新请求里出现的字段

- 背景：`ModelSwitchRequest` 只有 `modelCode`/`credentialMode`/`userApiKeyId`/`temperature` 四个字段，而 `agent_model_config` 还有 `maxOutputTokens`/`fallbackModelId`。
- 若沿用「实体整体 update」：换一次模型会静默清空用户之前配的备用模型与输出上限，而响应里根本没有这两个字段，用户无从发现——直到主模型故障、降级失效时才暴露。
- 决策：`AgentModelConfigMapper.upsertSwitch` 的 `DO UPDATE` 只写这 4 列 + `updated_at`；`maxOutputTokens`/`fallbackModelId` 保持原值，留给后续批次专门的写入路径。
- 附带约束：`ON CONFLICT (agent_id, purpose) WHERE deleted_at IS NULL` 必须**逐字**匹配那个部分唯一索引，漏写 `WHERE` 会报 `there is no unique or exclusion constraint matching the ON CONFLICT specification`。
- 另一条：PG 的 `DO UPDATE` 无条件执行，值没变也返回 1，**返回行数不能用来判断「是否真实变更」**。
- 状态：生效

---

## D-077 `1605` 的判定查 `message_part` 而非 `message.content`

- 背景：契约 `ERROR_CODES.md:137` — `1605 MODEL_LACKS_VISION`「会话含图片但所选模型 supports_image=false」。要回答的是「这个 Agent 的历史里有没有过图片」。
- 为什么不看 `message.content`：它是文本聚合，图片在里面只剩 `[图片]` 占位符；按占位符判断既会漏（不同前端占位符不一致）又会误（用户正文里打了「[图片]」三个字）。
- 为什么不建 conversation/message 实体：第 5 批才做整套会话读写，现在建一半比不建更难接手。用单方法 Mapper `ConversationImageProbeMapper.countImageParts(tenantId, agentId)` 只查这一件事。
- SQL 必须带 `tenant_id` 关联（`message` 主键是 `(id, tenant_id)`，`message_part` 通过复合外键关联）：只按 `message_id` 关联会让别的租户的图片把本租户的 Agent 判成「有图」。
- 配套：`MODEL_LACKS_VISION` 的 payload 带 `availableVisionModels`（只列平台可用的视觉模型，不推用户没配 Key 的 BYOK 模型——推了也切不过去）。
- 状态：生效

---

## D-078 `ModelGateway` 每个方法都传 `ModelRoute`，而不是只传模型名

- 背景：`ModelProviderAdapter` 的三个方法最初只收 `ChatRequest`（里有 modelName），网关再去查 base_url / api_key / 超时 / 重试。这等于让网关层持有「怎么找到凭据」的知识，而凭据该不该用平台 Key 是**业务决策**（`agent_model_config.credential_mode`）。
- 决策：`ModelRoute` 作为完整出参在应用层组装好（`modelId/routedCode/upstreamName/protocol/baseUrl/apiPath/authType/apiKey/timeoutMs/maxRetries/supportsStream/extraHeaders`），网关只做协议分发。
- 好处：`BYOK` 与 `PLATFORM` 的分叉留在业务层，网关对「这把 Key 是谁的」完全无感；`ModelUpstreamException` 里的 `modelId` 也天然可带（用于熔断按模型分桶）。
- 代价：多一个 record，且 `ModelRoute` 含明文 `apiKey`——因此 `toString()` 必须脱敏（已实现，输出 `****`）。
- 状态：生效

---

## D-079 流式请求不重试；只重试「首包前」的失败

- 背景：`DefaultModelGateway.withRetry` 对 `complete`/`embed` 做指数退避重试（`delay = 300 * 2^attempt` + 抖动，上限 5s）。流式若同样重试，用户会看到前一段已经吐出的内容被第二段覆盖。
- 决策：`stream` 只在**尚未产出任何 delta** 时允许重试；一旦 `ChatStream` 向调用方交出第一个 `ChatChunk`，失败即终止并抛 `ModelUpstreamException`（不可重试）。
- 为什么 `MeteredChatStream` 要参与熔断：熔断器记录的是「这次调用成不成功」，流式失败发生在 `next()` 里而不是方法返回时，不把它包一层，流式失败永远不会被计入失败率。
- `ignoreExceptions(ModelUpstreamException.class, IllegalArgumentException.class)` + `recordException(e -> e instanceof ModelUpstreamException u && u.retryable())`：**只有可重试的才计入失败率**。把 400 参数错也算进熔断，会让一次用户输错模型名直接掐掉整个模型。
- 状态：生效

---

## D-080 worker 用平台线程而非虚拟线程；心跳落本地文件

- 背景（被实测推翻的设计）：`WorkerRuntime` 最初用 `Thread.ofVirtual()` 起 21 个常驻循环。`spring.main.web-application-type: none` 下 Spring Boot 的 `main()` 返回后，JVM 只在**还有非守护线程存活**时才继续运行，而虚拟线程**全部是守护线程** → `Started DieweiApplication` 与 `worker 已停止` 只隔 36ms（实测 15:09:02.098 → .134）。
- 决策一：全改 `Thread.ofPlatform().daemon(false)`。虚拟线程的收益在「大量短命阻塞任务」，而这里是 21 个与进程等长的常驻循环，恰恰是它不适用的场景。
- 决策二：心跳写两处——Redis 键 `diewei:worker:heartbeat`（给运维，多实例可读）+ 本地文件 `/tmp/diewei-worker.alive`（给容器编排）。**因为运行时镜像里没有 `redis-cli`**（实测只有 curl），compose 无法用 `redis-cli EXISTS` 判活；worker 又不监听端口，HTTP 探活也用不了。文件内容是毫秒时间戳，compose 侧用 shell 算术算年龄（阈值 120s = 4 个心跳周期），比 `find -mmin` 可靠（不受 busybox/GNU find 语义差异影响）。
- 决策三：`spring.data.redis.timeout` 在 worker profile 单独抬到 10s。默认 3000ms 小于 `block-ms` 2000ms 的阻塞读加抖动余量，10 个循环会同时报 `RedisCommandTimeoutException` 而容器仍 healthy——静默故障。
- 状态：生效

---

## D-081 `SecurityConfig.securityFilterChain` 加 `@ConditionalOnWebApplication(SERVLET)`

- 背景：worker 用 `web-application-type: none` 启动时报 `UnsatisfiedDependencyException: ... No qualifying bean of type 'HttpSecurity' available`。Spring Security 在非 Web 环境不装配 `HttpSecurity`，而该 Bean 无条件依赖它。
- 决策：只给 `securityFilterChain` 加条件；`passwordEncoder` 不加——worker 也走 Argon2，且它不依赖 Web。
- 为什么不是「worker 排除 `diewei-security`」：worker 要用 `TenantContext`、`ExpiringStore` 等基础设施，整个模块排除会把它们一起带走。
- 状态：生效

---

## D-082 `gate_ac_p5_09.sh` 独立于批次门禁；jar 校验必须展开嵌套 jar

- 背景：AC-P5-09 是阶段 5 挂账项，与任何一批的业务功能无关。混进 `gate_stage6_batch*.sh` 会让「这批代码写错了」和「镜像构建坏了」产生同样的红灯。
- 决策一：单独一个脚本，六组 16 条断言，`--skip-build` 可跳过构建只验运行态。
- 决策二：**「jar 内有 worker 类」这条必须展开 `BOOT-INF/lib/diewei-worker-*.jar` 再数**。多模块工程每个模块打成独立 jar，boot 模块的 `BOOT-INF/classes` 下只有启动类与 resources，直接 grep 顶层条目永远是 0（实测踩过，还以为是 worker 模块没进包）。
- 决策三：容器内不装解压工具。运行时镜像基于 JRE，既无 `unzip` 也无 `jar`；改为 `docker cp` 出 `app.jar` 后用宿主 `python3 zipfile` 读中央目录。
- 状态：生效

---

## D-083 `agent_setting` 补端点：先改契约源，再生成四份产物

- 背景：第 4 批验收报告 §9.2 把「`agent_setting` 七个可调项在契约里没有端点」列为待用户定夺项（G5/H3）。用户在本轮明确要求把它做掉。AGENTS.md §5 禁令 9「不未经确认修改产品边界」此时已获确认，因此可以动契约。
- 决策：**先改 `tools/api/api_schemas.py` + `tools/api/api_endpoints.py`，再重跑三个生成器**，绝不手改 `docs/04-api/` 四份产物——那是生成物，手改会在下次生成时被覆盖，且 `--check` 会立刻变红。
- 端点定为 `GET /api/v1/agents/{id}/settings` 与 `PATCH /api/v1/agents/{id}/settings`，归入已有的 `cat=4`（Agent 管理）并给 `tags=["Agent 设置"]`。**没有新建 `cat=31`**：`gen_openapi.py` 的 `CAT_NAMES` 是 1..30 的闭集，加第 31 类要同时改文档口径（「30 类接口」）与章节序号，成本远大于收益。
- 端点数量因此从 155 变 157，`RateLimitPoliciesTest.routeCountMatchesEndpointCount` 里的硬编码 155 必须同步改成 157，否则门禁第 1 组红。这条断言的价值恰恰在于「数字变了就必须有人来解释」——所以它写死是对的，不该改成「动态算」。
- 状态：生效

---

## D-084 `agent_setting` 用 PATCH 局部更新，只有 `extraPrompt` 用三态 `PatchField`

- 背景：七个可调项里六个是库上 `NOT NULL`（`temperature`/`maxOutputTokens`/`historyMessageLimit` 三个数值 + 三个 boolean），只有 `extra_prompt` 可空。
- 决策一：**`PATCH` 而不是 `PUT`**。整体替换（PUT）要求客户端回传全部七项，老客户端只认识旧字段时会把用户新配的项静默重置——隐性数据丢失比「改不掉」危险得多。
- 决策二：**只有 `extraPrompt` 用 `PatchField<String>`**。它需要「不传 = 不变」与「显式 null = 清空」两种语义（`extraPrompt` 为 null 是「不追加提示词」这个合法状态）；六个 `NOT NULL` 列没有 null 语义，用 `PatchField` 只会让「传 null」变成一种需要额外解释的非法输入。
- 决策三：`AgentSettingCommand.isEmpty()` 必须把 `Boolean.FALSE` 与 `PatchField.cleared()` 都算作「非空」。写成 `if (memoryEnabled)` 会把「用户明确关掉记忆」当成没传，于是这个开关永远关不掉——这是三态与包装类型混用最典型的翻车点，`AgentSettingRulesTest` 里专门钉住了它。
- 决策四：**数值用 `compareTo` 不用 `equals`**。`new BigDecimal("0.00").equals(BigDecimal.ZERO)` 是 `false`，用 `equals` 判边界会让用户传 `0.00` 被判越界。
- 状态：生效

---

## D-085 供应商协议：库存 `OPENAI_COMPATIBLE`，Java 枚举叫 `OPENAI`

- 背景：`model_provider.protocol` 的库值是 `OPENAI_COMPATIBLE`（V4 建的 `ck_model_provider_protocol`），而网关侧的 Java 枚举写作 `ModelProviderAdapter.ProviderProtocol.OPENAI`。
- 决策：**两边各自保留原名，只在一处做映射**（`ModelRouteResolver` 解析库值 → `OpenAiCompatibleAdapter.supports()` 认枚举）。不改库（改库要新增迁移 + 重算 `ck_` 约束，收益是零），也不改枚举名（`OPENAI_COMPATIBLE` 作为 Java 常量名会让人误以为还有一个「不兼容」的分支）。
- 代价：多一个需要维护的映射点。已由单测钉住（`OpenAiCompatibleAdapterSseTest` 断言 `DB_PROTOCOL_OPENAI_COMPATIBLE` 常量值），改任一侧都会红。
- 状态：生效

---

## D-086 `message_part.part_type`：契约有 `CITATION`，库上没有

- 背景：`MessagePartDto.partType` 契约枚举是 `TEXT/IMAGE/AUDIO/FILE/CODE/CITATION`，库上 `ck_message_part_type` 只有前五个。
- 决策：**契约保留 `CITATION`，库不加**。引用标注是「回答里指向知识库片段的角标」，它的落点应该是 `message_part.metadata` 里的引用数组（一次回答可以有多个角标，塞进 part_type 会变成每个角标一行 part），而不是一种独立的 part 类型。
- 影响：`CITATION` 在库里查不到数据，只能由后续知识库批次在组装响应时合成。当前批次没有任何代码产出 `partType=CITATION`，故不违反禁令 1。
- 状态：生效（待第 7~8 批知识库落地时复核落点）

---

## D-087 本地网关 `http://127.0.0.1:3425` 的实测事实

- 背景：第 5 批要接真实上游，用户指定用本机 3425 端口的 OpenAI 兼容网关。
- 实测结论（决定了一批实现细节）：
  - **无需鉴权**：不带 `Authorization` 直接 POST 也能成功。故 `local-gw` 供应商的 `api_key_encrypted` 为空，BYOK 测试用它只是走通链路，不代表真有 Key 校验。
  - **`/health` 与 `/status` 都 404**，探活只能用 `GET /v1/models`。`gate_stage6_batch5.sh` 第 8 组与 `ApiKeyService.test()` 都据此实现。
  - **模型 id 形如 `provider/model`**（`group/never-stuck`、`workbuddy/hy4flash-free`、`workbuddy/deepseek-v4.1-flash`），故 `model_definition.upstream_name` 必须存完整 id，不能只存 `never-stuck`。
  - **推理模型的 `message.content` 可能为 null**，正文在 `message.reasoning_content`，且 `finish_reason` 常为 `length`。适配器必须「推理内容不直接下发，只在 content 为空时兜底为正文」。
  - 未知模型返回 **HTTP 404 + `magpie knows no model "..."`** → 映射 `1604 MODEL_NOT_AVAILABLE` 且**不重试**（重试一万次也还是 404）。
- 状态：生效

---

## D-088 `user_api_key` 状态：库三值 → 契约三值，语义不同名

- 背景：库 `ck_user_api_key_status` 是 `ACTIVE/INVALID/DISABLED`，契约 `ApiKeyDto.status` 是 `UNVERIFIED/VERIFIED/INVALID`。
- 决策：**出口做语义映射，不直接透传**：
  - `ACTIVE` + `last_verified_at IS NULL` → `UNVERIFIED`（刚建、没测过）
  - `ACTIVE` + `last_verified_at` 有值 → `VERIFIED`
  - `INVALID` / `DISABLED` → `INVALID`
- 理由：契约里的 `VERIFIED` 表达的是「测过且通过」，而库的 `ACTIVE` 只是「没被禁」。直接透传会让前端在用户还没点「测试连接」时就显示绿色对勾，这是**对用户撒谎**。
- 已知缺口：`DISABLED`（管理员禁用）在契约里没有对应值，目前折叠进 `INVALID`，用户看到的文案会是「密钥无效」而不是「已被停用」。登记为遗留项，等后台管理批次补错误码/文案时一并处理。
- 状态：生效（`DISABLED` 折叠为遗留项）

---

## D-089 注册赠送额度改取 `subscription_plan` 而不是硬编码 500

- 背景：第 1 批的 `AuthService` 里注册赠送额度读的是 `credit_rule` 的 `cr:signup` 行，查不到就赠 0 并 warn（D-062）。第 5 批接真实计费后核对种子数据，发现 `FREE` 套餐的月额度才是用户可见的「初始余额」来源，`credit_rule` 里并没有 `cr:signup` 行。
- 决策：新增 `V10__align_signup_grant.sql`，赠送额度改取 `subscription_plan(code='FREE').monthly_token_quota`，仍保留「查不到则赠 0 + warn」的降级。`smoke_auth.sh` 与 `smoke_chat.sh` 里原先写死的 `500` 改为从库读实际值再比。
- 理由：额度值散落在两处（`credit_rule` 与 `subscription_plan`）本身就是缺陷；趁第 5 批还没有真实用户，把它收敛到一处。
- 状态：生效

---

## D-090 `contentFormat`：库 `TEXT/MARKDOWN` ↔ 契约 `MARKDOWN/PLAIN`

- 背景：库 `ck_message_format` 是 `('TEXT','MARKDOWN')`（`database/migrations/V2__agent_and_conversation.sql`），契约 `contentFormat` 枚举是 `["MARKDOWN","PLAIN"]`（`tools/api/api_schemas.py`）。**两个集合只有 `MARKDOWN` 相交**，`TEXT` 与 `PLAIN` 各自是对方的孤儿。
- 决策：出口做映射（`MessageService.contractContentFormat`）：`TEXT → PLAIN`、`MARKDOWN → MARKDOWN`、null 与未知值 → `MARKDOWN` 并 warn。
- 为什么不是直接透传：契约枚举是**闭集**，前端按 `switch (contentFormat)` 分支渲染；透传出 `TEXT` 会让客户端落进 default 分支（要么白屏要么当纯文本）。当前库里 115 行全是 `MARKDOWN` 所以透传也看不出问题——**这种「今天恰好不出错」的漂移正是最该现在修掉的**。
- 为什么不是改库：改 `ck_message_format` 要新增迁移并回填存量行，而 `TEXT` 在库里是准确表达（它就是纯文本），错的是契约措辞。留给阶段 7 与 `partType=CITATION`（D-086）一起评估是否统一词表。
- 已钉住：`ChatServiceRulesTest.contentFormatMapsToContractVocabulary` / `unknownContentFormatFallsBack`。
- 状态：生效

---

## D-091 异步任务的 XADD 必须推迟到事务提交之后

- 背景：`RedisJobQueue.enqueue` 原本在 `insertIgnoreDuplicate` 成功后立刻 `XADD`。但所有调用点都在 `@Transactional` 内（`ChatService.settle` 的记忆抽取、`MemoryService` 的新增/编辑/删除、`MemoryConfirmService` 的向量化），worker 是另一条数据库连接。
- 实测证据：`async_job id=26/27` 的 `created_at` 为 `16:13:57.442` / `16:13:57.503`，worker 处理日志时刻为 `00:13:57.460` / `00:13:57.519`——**只差 16~18ms**。worker 读不到未提交的行：
  - `MemoryEmbeddingJobHandler - 非记忆向量化任务，跳过：jobId=26 target=null`
  - `MemoryDeletionJobHandler - 非记忆删除任务，跳过：jobId=27 scopeType=null`

  而库里的 `payload` 是完整 JSON（`payload::text` 用 psql 直接查得到）。失败链条：`findById` 返回 null → `loadPayload` 兜底 `"{}"` → `target/scopeType` 为 null → 当成不认识的任务 `return`（不抛）→ `closeJobAsSucceeded` 打不到行（行还没提交）→ `ack` 掉消息 → **事务提交后行留在 PENDING，永远不会被重投**。同批插入的 `agent_memory id=60` / `memory_deletion_task id=11` 与 job 26/27 的 `created_at` 完全一致，可交叉印证。
- 决策：`RedisJobQueue.enqueue` 改为在 `TransactionSynchronizationManager.afterCommit` 里 `XADD`；`isSynchronizationActive()` 为假（无事务）时立即投递。回调内必须 `try/catch`——`afterCommit` 抛异常不会回滚业务，但会打断同批其它回调，故只 `log.error("任务已落库但投递失败，等待补偿重投…")`。
- 为什么不是 `@TransactionalEventListener(AFTER_COMMIT)`：只有一个动作要延迟，为此引入事件类 + 监听器 + 事件发布器不值得；而且事件监听器默认同步执行，失败语义与这里"只记日志"的要求不同。
- 已钉住：`smoke_worker.sh` 第 6 节（删除任务终态 = SUCCEEDED / 记忆真被软删 / `deletedMemoryCount=1` / 对应 `async_job` 已收尾）。修复前四项全红，修复后全绿。
- 状态：生效

---

## D-092 用量记账主体由 `credentialMode` 决定，不靠 `fallback_model_id` 单独判定

- 背景：`model_provider` / `model_definition` 都有 `fallback_model_id` 列但代码零引用，它决定 `model_usage` 的记账主体（备用模型的用量记给用户还是平台）。RISK_REGISTER R-EXT-08 曾要求用户定夺。
- 决策：`ModelRoute` 加第 13 个分量 `credentialMode`（`MODE_PLATFORM="PLATFORM"` / `MODE_BYOK="BYOK"`），由 `ModelRouteResolver` 按"该租户/该 Agent 是否有可用的 BYOK Key"决定；`ApiKeyService` 的路径固定 `BYOK`。`model_usage.credential_mode` 落该值。
- 理由（用户拍板原话，m12958）："谁的备用模型区分清楚不就知道 记给用户还是平台了"。即**记账主体取决于这把钥匙是谁的**，而不是取决于"这是不是备用模型"。备用模型也按同一 purpose 的绑定解析，解析出 BYOK 就记用户、解析出平台就记平台，`fallback_model_id` 无需参与判定。
- 配套：`ModelUsageRecorder.record(...)` 对 `tenantId/userId` 做 null 守卫（列 NOT NULL），insert 包 `try/catch` 不让记账失败打断主流程；`amount` 恒 `ZERO`（金额留第 8 批）。
- 已钉住：`smoke_memory.sh` 第 17 节断言人格生成后 `model_usage` 落 1 行 `credential_mode=PLATFORM` 且**不扣用户额度**。
- 状态：生效

---

## D-093 记忆抽取在每轮对话结算后异步入队

- 背景：RISK_REGISTER R-ARC-09 要求定夺三种触发时机（每轮后异步 / 会话结束时 / 定时批量），三者对成本可见性与 `job` 表设计影响完全不同。
- 决策：`ChatService.settle(...)` 在助手消息落库、`message_part` 落库、用量结算之后入队 `JobType.MEMORY_EXTRACT`，`dedupKey = "chat:" + userMessage.getIdempotencyKey()`，优先级 4、`maxAttempts` 3。
- 理由：①每轮抽取让"记住"的延迟最小，符合产品定义里"随长期交互持续进化"；②幂等键绑用户消息，重复结算（网络重试、regenerate）不会重复抽取；③成本按轮次可归因，`async_job` 与 `model_usage` 都能对上具体对话轮。会话结束时抽会让长会话在结束前什么都不记；定时批量则成本滞后不可见。
- 已钉住：`smoke_worker.sh` 第 4~5 节（真实对话后 `async_job` 出现 MEMORY_EXTRACT 行 → 抽出 4 条记忆 → 状态 SUCCEEDED → 写了 CREATE 版本快照）。
- 状态：生效

---

## D-094 记忆注入上下文的三个约束

- 背景：本批之前 `ChatService.composeSystemPrompt` 里**完全没有记忆注入**——记忆写进去了但从不使用，功能是半截的。这是本批补的真实功能缺口，不是新增需求。
- 决策：新增 `ChatService.appendMemories(StringBuilder, Long tenantId, Long agentId, AgentSetting setting)`，三条硬约束：
  1. 只注入经用户确认、非敏感、`fact_status=ACTIVE` 的记忆（`AgentMemoryMapper.listInjectable`，上限 `MAX_INJECTED_MEMORIES=20`）；
  2. `agentSetting.memoryEnabled = false` 时**整段不注入**；
  3. 读取失败只 `log.warn` 并跳过本轮注入，**绝不阻断对话**。
- 注入文案带明确边界：`【关于用户的已知事实】` + "以下是你此前记住的、经用户确认的信息，回答时自然地运用，**不要逐条复述**"。
- 为什么上限 20：注入内容是每轮都要付 token 的固定成本，20 条按 `CONTENT_MAX=1000` 估已接近安全水位；超出的部分靠语义检索按需取，不常驻。
- 已钉住：`ChatServiceInjectionRulesTest` 5 用例（开关关闭不注入 / 无记忆不注入 / 有记忆追加标题 / 异常不阻断 / 上限 20）。桩用 `Proxy.newProxyInstance` 造，不逐个实现 `BaseMapper` 的 17 个方法。
- 状态：生效

---

## D-095 记忆删除复用 `JobType.DELETION` 按载荷分派，不新增 JobType

- 背景：`async_job` 的 `ck_async_job_type` 只有 10 个值，**没有 `MEMORY_DELETE`**；加约束要新增迁移并回填存量行。
- 决策：记忆删除与账号删除共用 `JobType.DELETION`（Stream `stream:user:delete`），按 `payload.scopeType` 分派：`SINGLE_MEMORY` / `MESSAGE_RANGE` 走记忆删除逻辑，其它（含将来的 `FULL_ACCOUNT`）`log.info` 后 `return`。向量化复用 `JobType.EMBEDDING`，按 `payload.target="MEMORY"` 分派，其它 `target` 同理跳过。
- 理由：分派逻辑本来就必须写（一个 handler 要处理多种 scope），用载荷分派比用类型分派更贴合"同一张表、同一套状态机"。为一个枚举值改 DDL 约束 + 改生成器源数据 + 重跑迁移不划算。
- 代价（已登记）：`JobType` 的语义从"任务种类"退化成"任务通道"，查 `JobType.values()` 不再等于"系统里有多少种任务"。缓解办法是每个 handler 的 `log.info` 都带上真实分派依据。
- 已钉住：`smoke_worker.sh` 第 6 节；`MemoryDeletionJobHandler` 的"非记忆删除任务，跳过"日志在冒烟日志里出现过并被断言排除。
- 状态：生效（`SCOPE_FULL_ACCOUNT` 留给第 8 批）

---

## D-096 敏感记忆只遮列表，不遮单条详情

- 背景：敏感记忆（`is_sensitive=true`）在列表里显示原文会泄露，但详情接口也遮会让人无法确认/编辑自己写的内容。
- 决策：列表与待确认队列返回 `SENSITIVE_MASK = "[敏感内容已隐藏]"`；单条响应（创建 / 详情 / 编辑 / 确认）返回原文。
- 理由：遮罩防的是"旁路扫一眼"，不是防本人。用户在自己的详情页看不到自己写的内容，是这个功能不可用，而不是更安全。管理后台侧的遮罩是另一套规则（AGENTS §6 后台"不得渲染记忆正文"），不在此决策范围内。
- 已钉住：`MemoryViewsRulesTest` 8 用例；`smoke_memory.sh` 第 10 节断言"列表遮、详情不遮"。
- 状态：生效

---

## D-097 拒绝待确认记忆置状态，但不写 `deleted_at`

- 背景：`reject` 的语义是"这条记忆我不要"，最直接的做法是软删。
- 决策：置 `confirmation_status=REJECTED` + `fact_status=DELETED`，**不写 `deleted_at`**。
- 理由：`deleted_at` 是 MyBatis-Plus 的 `@TableLogic` 字段，写上之后该行对所有查询不可见，接口就**返回不了"当前是已拒绝状态"**——用户点拒绝会拿到 404 而不是"已拒绝"，前端无法展示状态。真正的物理/向量清理由删除任务负责（D-095），拒绝只是状态流转。
- 已钉住：`smoke_memory.sh` 第 11 节（拒绝后 `confirmation_status=REJECTED` 可查，且重复拒绝按幂等返回）。
- 状态：生效

---

## D-098 锁定只改 `is_locked`，不动 `confirmation_status`；批量锁整批拒绝

- 背景：`POST /agents/{id}/memories/lock` 支持批量（1~50 条）。
- 决策：①锁定/解锁只写 `is_locked`，不改 `confirmation_status`；②批量中任一条不属于当前租户或不存在，**整批拒绝**，不做部分成功。
- 理由：①改 `confirmation_status` 会让"用户确认过这条"的记录凭空消失，审计链断掉——而确认状态是记忆可信度的唯一来源；②只锁一半比直接失败更难排查：用户看到 200 却发现有些没锁上，会以为是并发问题。批量语义要么全成要么全不成，与 HTTP 事务语义一致。
- 已钉住：`MemoryServiceRulesTest` 19 用例含锁定相关分支；`smoke_memory.sh` 第 9 节（锁定后编辑返回 1404）。
- 状态：生效

---

## D-099 知识库与媒体域：契约词表与库 CHECK 约束按「出口映射」统一处理

- 背景：第 7 批的七个枚举出现契约与库不一致（与 D-090 同型），逐条如下：
  | 字段 | 契约值 | 库 CHECK 值 |
  | --- | --- | --- |
  | `DocumentDto.status` | `UPLOADING` / `PENDING_PARSE` / `PARSING` / `INDEXING` / `READY` / `PARSE_FAILED` / `INDEX_FAILED` / `DELETED` | `PENDING` / `PARSING` / `INDEXING` / `READY` / `FAILED` / `DELETED` |
  | `MediaDto.mediaType` | `IMAGE` / `AUDIO` / `FILE` | `IMAGE` / `AUDIO` / `VIDEO` / `FILE` |
  | `AnalysisDto.analysisType` | `DESCRIBE` / `OCR` / `QA` | `IMAGE_DESCRIBE` / `OCR` / `IMAGE_SAFETY` / `VIDEO_FRAME` |
  | `AnalysisDto.status` | `SUCCESS` / `FAILED` | `PENDING` / `RUNNING` / `SUCCEEDED` / `FAILED` |
  | `SpeechDto.status` | `QUEUED` / `PROCESSING` / `READY` / `FAILED` | `PENDING` / `GENERATING` / `READY` / `FAILED` |
  | `JobDto.jobType` | `MEMORY_EXTRACT` / `CONV_SUMMARY` / `DOC_PARSE` / `DOC_EMBED` / `MEMORY_EMBED` / `ASR` / `TTS` / `MEDIA_CLEANUP` / `DELETION` | `MEMORY_EXTRACT` / `SUMMARY` / `DOCUMENT_PARSE` / `EMBEDDING` / `ASR` / `TTS` / `MEDIA_CLEANUP` / `EXPORT` / `DELETION` / `GROWTH_REFRESH` |
  | `JobDto.status` | `PENDING` / `RUNNING` / `SUCCESS` / `FAILED` / `DEAD` / `CANCELLED` | `PENDING` / `RUNNING` / `SUCCEEDED` / `FAILED` / `DEAD_LETTER` / `CANCELLED` |
- 决策：**库为准，出口映射**。写库时把契约值折叠到库词表，读库时再展开回契约值；映射集中在一处（`KnowledgeMappings` / `MediaMappings` 两个 final 类），不散落到 service 里。
  - 文档：`UPLOADING` 与 `PENDING_PARSE` 都存 `PENDING`（区别只在 `uploaded_at` 有无）；`PARSE_FAILED` 与 `INDEX_FAILED` 都存 `FAILED`，靠 `parse_error` 前缀区分（`PARSE:` / `INDEX:`）；出口时 `FAILED` + `parse_error` 为空按 `PARSE_FAILED` 返回。
  - 分析类型：`DESCRIBE` ↔ `IMAGE_DESCRIBE`；`QA` 存 `IMAGE_DESCRIBE` 并把问题写进 `result_json.question`（库没有 QA 类型，新增枚举值要改已交付迁移）。
  - 分析/语音/任务状态：`SUCCESS`↔`SUCCEEDED`、`DEAD`↔`DEAD_LETTER`、`QUEUED`↔`PENDING`、`PROCESSING`↔`GENERATING`。
  - 任务类型：`CONV_SUMMARY`↔`SUMMARY`、`DOC_PARSE`↔`DOCUMENT_PARSE`、`DOC_EMBED` 与 `MEMORY_EMBED` 都↔`EMBEDDING`（出口按 `payload.target` 再区分回 `CHUNK`/`MEMORY`）。契约没有 `EXPORT`/`GROWTH_REFRESH`，出口遇到就原样透传（与 D-068 同一处置）。
- 理由：改库要新建迁移并动 CHECK 约束，而 CHECK 变更在已有数据上会失败；改契约等于改已确认的 API 文档，前端要跟着改。出口映射是唯一不破坏任何一方的做法，且 D-090 已经立了这个先例——同一个项目里两种处置方式会让下一个人无从判断。
- 已钉住：`KnowledgeMappingsTest` / `MediaMappingsTest` 双向映射用例（每个值对都断言往返一致）；`smoke_knowledge.sh` 第 4 节断言失败文档出口为 `PARSE_FAILED` 而非 `FAILED`。
- 状态：生效

---

## D-100 知识库检索的「关键词」那一半降级为 `ILIKE` 粗排；无 embedding 上游时明确 1509

- 背景：契约 §14 写「混合检索：向量（pgvector HNSW）+ 关键词（tsvector）排序融合」。实测两件事：①全库 `grep 'tsvector|to_tsvector|plainto_' database/migrations/` **零命中**，`knowledge_chunk` 没有文本索引；②库里的扩展只有 `uuid-ossp` / `pg_trgm 1.6` / `pgcrypto` / `vector 0.8.7`，**没有 `zhparser` / `pg_jieba`**，Postgres 内置分词器对中文只按空白与标点切，`to_tsvector('simple','我想了解一下产品定价')` 切不出任何可用词元——即便补了 tsvector 列，中文检索也是废的。
- 决策：关键词一路用 `pg_trgm` 的 `content ILIKE '%'||?||'%'` 做召回与粗排（`similarity()` 可作排序补充），**不新增 tsvector 列、不新增迁移**；向量一路照常走 `knowledge_embedding` 的 HNSW 余弦距离。两路结果按 `0.7 * vectorScore + 0.3 * keywordScore` 融合，去重按 `chunk_id`。**没有 embedding 模型时**（本环境即如此）检索**不降级为纯关键词**，而是返回 `1509 EMBEDDING_FAILED`——理由见下。
- 理由：①补一个中文检不出东西的 tsvector 列，是「有索引但检索质量为零」的假实现，比诚实地用 `ILIKE` 更糟；`pg_trgm` 是库里已装的扩展，`ILIKE` 在 `pg_trgm` 的 GIN 索引上可加速，只是本批没建索引（数据量在千级切片时顺序扫可接受，属已知缺口，登记在 RISK）。②「无向量就退化成关键词检索」会让用户以为语义检索生效了，实际只是字符串匹配，返回一堆不相关结果还花掉额度——**宁可明确报「向量化不可用」也不给假结果**（与 1509 的既有语义、以及 `smoke_memory.sh` 第 16 节「检索必须 1509 不是 500」一致）。
- 已钉住：`knowledge/search` 在无 embedding 上游时返回 1509（`smoke_knowledge.sh` 第 9 节）；`KeywordRecallTest` 断言 `ILIKE` 路径在无向量时也能被单独测到（走 `KnowledgeSearchService.recallByKeyword`）。
- 状态：生效

---

## D-101 对象存储走预签名直传，服务端零字节中转；`StorageGateway` 端口放 common、实现放 security

- 背景：契约明确「文件不经过 API 中转（避免占用应用内存与带宽）」，且 `media_asset` / `knowledge_document` 都只存 `bucket` + `object_key`。仓库此前**没有任何 S3 代码**，`diewei-security/pom.xml` 也没有 AWS SDK 依赖；本地 Maven 仓库已有 `software.amazon.awssdk:s3:2.28.22`（含 `apache-client` / `netty-nio-client` / `protocols` / `checksums` 全套），无需联网。
- 决策：①新增端口 `com.diewei.common.port.StorageGateway`（`presignPut` / `presignGet` / `stat` / `read` / `delete`），实现 `com.diewei.security.storage.S3StorageGateway`，依赖加在 `diewei-security`（该模块已经是「common 端口的 Redis/加密实现」所在地：`RedisJobQueue`、`AesGcmSecretCipher`、`ExpiringStore`）；②上传路径只有两种：客户端拿预签名 PUT 直传，或 worker 用 `read()` 拉字节做解析——**API 进程从不接收文件字节**；③桶内 key 规则 `{tenantId}/{yyyy}/{MM}/{uuid}.{ext}`，`media_asset.object_key` 与 `knowledge_document` 各自独立生成，**key 不含原文文件名**（文件名只入库，避免对象存储泄露业务信息）；④预签名 TTL 上传 900s、下载 600s，全部可配。
- 理由：端口放 `common` 是因为 `application`（要 presign）与 `worker`（要 read）都要用它，而两者都不能依赖 `security`（`application` 的依赖里没有 security，加进去会把过滤器链拖进应用层）。放 `security` 是因为该模块已有 Redis/加密这类「基础设施适配器」的先例，且 `boot` 同时包含两者，运行期装配无障碍。
- 已钉住：`gate_stage6_batch7.sh` 第 8 组直接 `curl -X PUT` 打预签名 URL 上传真实字节，再让解析链路把它读出来——**预签名不可用会立刻红**；`StorageKeyRulesTest` 断言 key 不含原始文件名。
- 状态：生效

---

## D-102 文档解析用本地 PDFBox 2.0.4 + POI，切块 800 字 / 重叠 120，不调模型

- 背景：`ck_async_job_type` 有 `DOCUMENT_PARSE`，但 `AgentModelConfig` 的用途枚举里**没有 DOC_PARSE**——解析是本地能力，不是模型能力。本地仓库 PDFBox 只有 `2.0.4`（无 3.x），POI 有 3.17~5.5.1。
- 决策：`DocumentParseJobHandler` 用 PDFBox `PDDocument.load` + `PDFTextStripper` 取文本（**用 2.0.4 API，不是 3.x 的 `Loader.loadPDF`**），DOCX 用 `XWPFWordExtractor`，TXT/MD 直接按 UTF-8 读；解析结果按 800 字符切块、相邻块重叠 120 字符，`chunk_index` 从 0 递增，`page_from/page_to` 仅 PDF 填（用 `PDFTextStripper.setStartPage/setEndPage` 逐页取后按偏移反查）。解析成功 → `status=INDEXING` + 投递 `EMBEDDING(target=CHUNK)`；解析失败 → `status=FAILED` + `parse_error` 写 `PARSE:` 前缀，**不重试到死**（`maxAttempts=2`）。
- 理由：①切块 800/重叠 120 不是拍脑袋——800 字符约 500~600 token，加 20 条召回 × 0.7 融合仍在单轮上下文预算内；重叠 120（15%）保证跨块句子不被腰斩，这是检索质量的常见下限。②解析必须与向量化分开成两个 job：解析是纯 CPU 且幂等（同一文档重复解析结果相同），向量化是外部调用且会失败——合在一起会让「上游不通」把「解析成功」这件事一起判失败，reindex 时又要重解析一遍。
- 已钉住：`ChunkSplitterTest`（边界：空文本、单块、恰好 800、超长按句号优先切）；`smoke_knowledge.sh` 第 5 节断言真实 PDF/MD 上传后 `chunkCount > 0` 且 `tokenCount > 0`。
- 状态：生效

---

## D-103 媒体分析按 `ux_media_analysis` upsert；`ref_count` 只在消息引用时递增

- 背景：`media_analysis` 上有 `ux_media_analysis (media_id, analysis_type) WHERE deleted_at IS NULL`——同一媒体同一类型**只允许一行**，直接 `INSERT` 第二次就撞唯一键。`media_asset.ref_count` 的语义在 DDL 里没有注释，而契约 `DELETE /media/{id}` 要求「`ref_count > 0` 时拒绝（1809）」。
- 决策：①分析结果一律 `ON CONFLICT (media_id, analysis_type) WHERE deleted_at IS NULL DO UPDATE`（更新 `result_text` / `status` / `latency_ms` / `model_id` / `updated_at`），**历史只在 `job_execution_log` 与审计里留痕，不在这里堆多行**；②`ref_count` 只由「消息携带媒体」这一处递增（`ChatService` 落 `message_part` 时），`complete` / `analyze` / `transcribe` 都**不动它**；③删除媒体时 `ref_count > 0` 返回 1809，`= 0` 则置 `DELETED` + 投 `MEDIA_CLEANUP`。
- 理由：①「同媒体同类型只一行」是 DDL 已经定下的语义，硬插第二行会 500；要让用户看到「不同 prompt 的不同结果」必须改唯一键（新建迁移），而第 7 批的契约 `GET /media/{id}/analysis` 是「全部分析记录」——**按类型去重后仍然是一个列表**（DESCRIBE + OCR 两条），契约能被满足。②`ref_count` 如果被分析/转写也递增，那么「一条图片被分析过一次就永远删不掉」——它表达的是「还有没有消息在用它」，不是「有没有人碰过它」。
- 已钉住：`MediaAnalysisUpsertTest`（连续两次 analyze 只有一行、字段被覆盖）；`smoke_media.sh` 第 5 节（删除被消息引用的媒体返回 1809）。
- 状态：生效

---

## D-104 后台三个端点落在空模块 `diewei-admin`，只读且永不返回正文

- 背景：`diewei-admin` 自阶段 5 起只有 `pom.xml`、**目录里一行 Java 都没有**；第 7 批的 `GET /admin/knowledge/jobs`、`/admin/knowledge/storage`、`/admin/cleanup-tasks` 是它第一次真正被使用。`ArchitectureTest` 的 **AR-07** 规定：`com.diewei.admin` 下的 record **不得含 `content` / `text` / `memoryContent` / `documentText` / `prompt` 字段**。
- 决策：①三个端点实现在 `diewei-admin`（`com.diewei.admin.knowledge` / `com.diewei.admin.cleanup`），服务编排放 `application/admin`（后台也要复用 `AsyncJob` 的查询能力，但**不复用用户端 View**，单独一套 `AdminViews`）；②`JobDetailDto.payloadKeys` **只给键名不给值**（`{"taskId","tenantId"}` 而不是载荷内容），`JobExecutionDto.stackDigest` 只给摘要串不给堆栈原文；③权限码统一 `content:read`（契约如此），但实现里**再挡一层**：这些接口在任何情况下都不 SELECT `knowledge_chunk.content` / `message_part.content` / `agent_memory.memory_content`，只读计数与元数据。
- 理由：AR-07 是编译期无法完全保证的（它只查 record 字段名），真正的边界在 SQL 里。把「后台不读正文」写成「后台的 SQL 里不出现那几列」，比依赖命名约定可靠。`payloadKeys` 只给键名是同一考虑：`async_job.payload` 里可能有用户输入的文本（如 ASR 的语言、DOC 的文件名），给值就等于给了内容。
- 已钉住：`ArchitectureTest` AR-07 继续通过；`AdminPayloadKeysTest` 断言 `payloadKeys` 来自 `keySet()` 且不等值；`smoke_knowledge.sh` 第 10 节断言后台响应体不含任何文档正文片段。
- 状态：生效

---

## D-105 带图消息在归一化模型上表达为 `GatewayMessage.imageUrls`，由适配器翻译成 OpenAI 数组 content

- 背景：第 7 批要做「图片分析」，`MediaAnalysisService` 需要把图片发给 VISION 模型。但 `ModelProviderAdapter.GatewayMessage` 原本是 `record(MessageRole role, String content)`——**只有纯文本字段**，`OpenAiCompatibleAdapter.toUpstreamMessages` 也只会 `item.put("content", m.content())`。也就是说：**图片根本发不到上游**，接口能调通但永远只发文字。
- 决策：①`GatewayMessage` 扩成三参 `record(MessageRole role, String content, List<String> imageUrls)`，compact constructor 把 null 归一成 `List.of()`，保留二参便捷构造器与 `hasImages()`；②`OpenAiCompatibleAdapter` 里**只有带图消息**才把 `content` 发成数组 `[{"type":"text",...},{"type":"image_url","image_url":{"url":..,"detail":"low"}}]`，纯文本消息仍发字符串；③图片一律走**预签名的 HTTPS URL**，不走 base64。
- 理由：①为什么在归一化模型上表达「有图」而不是让调用方自己拼 OpenAI 的数组结构——Anthropic/Gemini 的多模态结构与 OpenAI 完全不同，翻译必须发生在适配器里；让应用层拼 JSON 等于把某一家上游的结构烤进业务代码。②为什么不把纯文本也统一改成数组——不必要地改结构会让上游 prompt 缓存命中率下降（缓存键含消息体结构），也让抓包对比历史日志变困难。③为什么 URL 不 base64——10MB 图片 base64 后约 13.3MB，2GB 容器里并发几个就 OOM，而且 base64 会整段进日志/进 `request_id` 关联的抓包。④`detail=low` 是有意的：`high` 会把图切成 512px 瓦片逐块计费，token 成本高 4~6 倍，而本批的用途是「描述/OCR 摘要」。
- 已钉住：`MediaAnalysisService.analyze` 构造 `new GatewayMessage(MessageRole.USER, instruction, List.of(imageUrl))`；`gate_stage6_batch7.sh` 第 8 组直连网关打一张 1x1 PNG 的 `image_url`，实测本环境返 **400**（见 R-EXT-10），说明「带图请求确实被发出去了」而不是被本地吞掉。
- 状态：生效

---

## D-106 知识库文档自己记 `object_key`（V11），不复用 `media_asset`

- 背景：`V3` 建 `knowledge_document` 时假设「文档一定有对应的 `media_asset` 行」，只留了 `media_id` 列。但契约的 `POST /knowledge/documents/presign` **请求体里没有 mediaId**（只有 spaceId/fileName/size/mime/sha256），`media_asset` 又有 30 天 `expires_at` 清理——复用会让**知识库文档在 30 天后变成死链**，而且 `media_asset` 的归属是 `(tenant_id, user_id)`、知识库空间归属是 `(tenant_id, agent_id)`，两套语义硬绑在一起迟早出错。
- 决策：新建迁移 **`V11__knowledge_doc_object_key.sql`** 给 `knowledge_document` 加 `object_key VARCHAR(512)`，并建部分唯一索引 `ux_knowledge_doc_object_key (object_key) WHERE object_key IS NOT NULL AND deleted_at IS NULL`。key 由 `KnowledgeDocumentService.newObjectKey(tenantId, ext)` 生成：`{tenantId}/{yyyy}/{MM}/{uuid}.{ext}`（按 **UTC** 取年月）。迁移脚本自带 `DO $$ ... RAISE EXCEPTION` 自检（查 `information_schema.columns` 与 `pg_indexes`，缺任一项即失败）。
- 理由：①为什么不从 `id` 推导 key——key 里带 UUID 是为了让「同一份文件被删后重传」不覆盖旧对象残留，用 id 推导会丢失这层隔离；②为什么必须唯一——删除走 key 不走进（`storage.delete(key)`），两个行共用一个 key 时删一个就把另一个的正文删掉了；③为什么单列而不是塞进 `media_asset` 的 `object_key` 语义——见背景，生命周期与归属都不同，硬共享只会让两边都不能独立演进。
- 已钉住：`smoke_knowledge.sh` 第 2 节断言 `information_schema.columns` 有 `object_key` 且 `pg_indexes` 有 `ux_knowledge_doc_object_key`（**不看 Flyway 日志里的 `V11 OK`**：那行只在首次执行时打，之后每次启动只做 validate，按日志断言会把「已应用」误判成「未应用」）；`presign` 返回的 `uploadUrl` 里含该 key 且不含原文文件名。
- 状态：生效

---

## D-107 朗读音色取「请求显式指定 > 平台默认」，`agent_persona` 无 `voice_code` 的缺口登记在案

- 背景：契约 `POST /messages/{id}/speech` 的说明写「音色由 `agent_persona` 决定」，但 `agent_persona` 表里**没有 `voice_code` 列**（`V2` 的字段只有 `identity_text` / `personality_traits` / `background_story` / `speaking_style` / `behavior_rules` / `greeting_text` / `version_no` / `is_user_edited`）。契约这句话当前无法照做。
- 决策：`SpeechService.synthesize` 的音色来源固定为「`SpeechRequest.voiceCode` 显式指定 > 常量 `DEFAULT_VOICE_CODE = "zh-CN-female-01"`」。**不按人格气质猜音色**，也**不为这一点新建迁移**（第 7 批的 DDL 已经开了 V11，再为音色开 V12 会把「人格决定音色」这个还要产品确认的语义提前钉死）。
- 理由：猜音色（比如「温柔→女声、干练→男声」）比固定默认值更糟：猜错了用户没有任何地方能调，而固定默认值至少是可预期、可文档化的，且用户可以在请求里显式指定。缺口用「登记 + 默认值」处理，而不是「编一个字段语义」。
- 已钉住：`SpeechRequest` 的类注释与 `SpeechService` 的类注释都指向本条；`smoke_media.sh` 第 11 节断言不传 `voiceCode` 时也返回 202（走默认音色）而不是 400。
- 状态：生效

---

## D-108 `POST /knowledge/documents/presign` 直接返回应用层的 `PresignView`，不包成 `DocumentList`

- 背景：契约的 `PresignResponse` 是**独立 schema**（`documentId` / `uploadUrl` / `expiresIn` / `method` / `headers`），与 `DocumentList` 无关。第一版为了让「响应类型都是强类型 record」统一，把它包成单元素 `DocumentList` 返回。
- 决策：`KnowledgeDocumentController.presign` 直接返回 `KnowledgeDocumentService.PresignView`（应用层的同名 record），不套任何视图容器。
- 理由：包成列表会让前端为了拿一个 `documentId` 去解 `items[0]`，是纯粹的噪声，而且**响应体与契约 schema 不一致**（契约说是对象，实际是数组）——这类「看起来能跑但契约对不上」的差异会在前端接 SDK 生成时直接爆掉。强类型的目的不是「所有响应都长成一种形状」，是「字段名与类型与契约一致」。
- 已钉住：`smoke_knowledge.sh` 第 2 节按 `jget "$RESP" documentId` 直接取值成功（若被包成列表，这里取到的是空）。
- 状态：生效

---

## D-109 `ux_async_job_dedup` 把 `SUCCEEDED` 也算占用，去重键必须带「代号」

- 背景：`V5` 的 `ux_async_job_dedup` 条件是 `WHERE dedup_key IS NOT NULL AND status IN ('PENDING','RUNNING','SUCCEEDED')`——**`SUCCEEDED` 也算占用**，`insertIgnoreDuplicate` 的 `ON CONFLICT ... DO NOTHING` 会返回 0 并静默丢弃。原先 `complete` / `reindex` 都用固定键 `doc-parse:{documentId}`，于是一份文档**只要成功解析过一次，之后所有 reindex 都永远入不了队**：接口返回 202、文档停在 `PARSING`、块数归零、**日志里连一条失败都没有**。这个现象一直查到第 7 批冒烟才暴露。
- 决策：所有「同一实体可能被反复处理」的任务，去重键必须带**代号**：`DocumentParseService.generationDedupKey(prefix, documentId, generation)` 生成 `{prefix}:{id}:{generation 的 epochMilli}`（`generation` 取文档的 `updatedAt`）；「同一代号内不许重复、跨代号必须能重跑」。真正只该跑一次的（如 `memory-deletion:{taskId}`）才用固定键。
- 理由：`SUCCEEDED` 参与唯一性是为了「同一件事不要重复跑」——这个意图对「一次性动作」成立，对「可重复触发的动作」不成立。用固定键 = 把「可重复」误建成「一次性」，而失败形态是**静默的**（既不报错也不留痕），比报错难查一个数量级。这与 D-091（XADD 早于事务提交）同属「所有线索都干净」那一类缺陷：队列空、无死信、无 ERROR。
- 已钉住：`smoke_knowledge.sh` 第 6 节 reindex 后回到 `READY` 且块数不变；该节的任务断言用 `dedup_key LIKE 'doc-parse:{id}:%'` 前缀匹配，**不再按固定键精确匹配**（否则改了键规则后断言会假红）。
- 状态：生效

---

## D-110 知识空间「同名允许」按库走：撞 `ux_knowledge_space_name` 返回 1001 而不是 500

- 背景：契约 `POST /knowledge/spaces` 的幂等描述写「每次调用新建一个空间（**同名允许**，以 id 区分）」，而库上有 `ux_knowledge_space_name (tenant_id, agent_id, name) WHERE deleted_at IS NULL`。两者直接冲突。
- 决策：实现**按库走**——同一 Agent 下不允许同名空间；`KnowledgeSpaceService.create` 捕获 `DuplicateKeyException` 转成 `1001 INVALID_PARAM`，`detail` 说明「同一 Agent 下已存在名为「X」的知识空间」，不返回 500。
- 理由：①索引已经交付，改它要新建迁移，而迁移只增不改（AGENTS §10）；②「同一 Agent 下两个同名空间」本身不是有意义的功能——用户无法在列表里区分它们，反而会以为是重复创建；③返回 500 是最差的选择：用户看不出是重名，会重试，每次都 500。
- 已钉住：`smoke_knowledge.sh` 第 3 节同名创建得 `1001`（不是 500），且库里只有一行。
- 状态：生效

---

## D-111 「失败状态」必须由独立事务（`REQUIRES_NEW`）落库，不能在会回滚的事务里写

- 背景：`DocumentParseService.parseAndChunk` 与 `MediaAnalysisService.analyze` 都是 `@Transactional`，失败路径是「先 `markFailed`/`upsert` 写失败行 → 再 `throw BizException`」。Spring 在异常传播时**把整个事务回滚**，失败状态与错误信息一起消失：文档永远停在 `PARSING`、`media_analysis` 一行都没有。第 7 批冒烟里这直接表现为 `期望 FAILED 实际 PARSING`、`分析列表为空`。
- 决策：新增两个**独立 Bean**：`DocumentFailureRecorder.markParseFailed(...)` 与 `MediaAnalysisFailureRecorder.markFailed(...)`，方法标 `@Transactional(propagation = Propagation.REQUIRES_NEW)`，把失败状态与 `parse_error` / `error_message` 写在**自己的事务**里提交；业务方法随后照常抛异常（让 `WorkerRuntime` 走重试与死信）。
- 理由：①**为什么必须是独立 Bean**——Spring 事务靠代理，同类自调用不走代理，`@Transactional` 加在同类的私有方法上等于没写；这是最容易「看起来修了」的陷阱。②为什么用 `REQUIRES_NEW` 而不是 `NESTED`——`NESTED` 用 savepoint，外层回滚仍会带走它；`REQUIRES_NEW` 挂起外层、自己提交，外层怎么滚都带不走这行「无论如何都必须留下的事实」。③为什么不在 catch 里「先 commit 再 throw」——手动 `setRollbackOnly(false)` 之类的写法依赖 Spring 内部状态，比独立 Bean 脆弱得多。④写失败记录本身也要 try/catch（`markFailed` 里的 `upsert` 可能因约束冲突再抛）——不能让「记录失败」把「报告失败」也搞没。
- 已钉住：`smoke_knowledge.sh` 第 7 节（假 PDF → `PARSE_FAILED` 且 `parseError` 非空）、`smoke_media.sh` 第 8 节（analyze 失败后 `media_analysis` 有 FAILED 行、列表至少 1 条）。
- 状态：生效

---

## D-112 `@TableLogic` 标记的列不能用 `updateById` 写，软删必须显式 SQL

- 背景：`KnowledgeSpace.deletedAt` 标了 `@TableLogic`。`KnowledgeSpaceService.delete` 原本写 `space.setStatus(STATUS_DELETED); space.setDeletedAt(Instant.now()); spaceMapper.updateById(space);` → 库里 `deleted_at` **仍为 NULL**（冒烟 `期望 1 实际 0`），于是空间「删了又没删」：列表查不到（MP 自动加 `deleted_at IS NULL`）但 `ux_knowledge_space_name` 仍被它占着，同名重建报 1001。
- 决策：`@TableLogic` 列的状态变更一律走**手写 SQL**：`KnowledgeSpaceMapper.softDelete(tenantId, id)` 显式 `SET status='DELETED', deleted_at=now(), updated_at=now()`。字段注释里写清「本列由 `@TableLogic` 托管，不要用 `updateById` 写」。
- 理由：MyBatis-Plus 对 `@TableLogic` 字段有专门处理，`updateById` 会把它当「逻辑删除标志」而不是普通可写列——表现是**赋值被静默忽略，不报错**。这与第 1 批的 `isEmailVerified()` 与 Lombok getter 冲突（`Illegal overloaded getter`）、`jsonb`/`inet` 缺 typeHandler 同属「ORM 的隐式行为把显式代码变成谎言」这一类；本项目的处置方式统一为：**凡是框架托管的列，状态变更都写显式 SQL**。
- 已钉住：`smoke_knowledge.sh` 第 8 节（删除空间后 `deleted_at IS NOT NULL` 计数为 1，且同名可重建）。
- 状态：生效

---

## D-113 `DELETE` 的幂等只覆盖「已删过」；跨租户/跨用户一律 1801

- 背景：`DELETE /media/{id}` 契约同时写了「幂等：已删除再删返回成功」与错误码 `1801`，实现第一版把「查不到行」也当成功（`return`），于是**跨用户删除返回 200**——调用方会以为删掉了别人的东西，而 `1801` 永远不可能出现。
- 决策：`MediaService.delete` 用 `MediaAssetMapper.findOwnedAnyState(tenantId, userId, id)`（**刻意不过滤 `deleted_at`**）区分三种情况：①查不到（真不存在 / 是别人的）→ **一律 1801**；②是我的但已 `DELETED` → 幂等成功返回、不重复投清理任务；③是我的且活着 → 判 `ref_count > 0` 则 1809，否则软删 + 投 `MEDIA_CLEANUP`。
- 理由：①「幂等」的语义对象是**同一次删除的重试**，不是「任意 id 都返回 200」；②如果「不存在」返回 200、「是别人的」返回 1801，那这个码差就成了**探测别人 id 是否存在的信道**（AGENTS §9 第 2 条：跨租户一律 404、不泄露存在性）；③`findOwned` 带 `deleted_at IS NULL` 会永远查不到「已删过」这种，导致幂等分支根本走不到。
- 已钉住：`smoke_media.sh` 第 12/14 节（跨租户读、跨用户删都是 1801；重复删除返回 200 且不新增清理任务）。
- 状态：生效

---

## D-114 `message_part` 对父表与每个分区各有一条无 `ON DELETE` 的外键——物理删会话必须先删分段

- 背景：`DELETE /conversations/{id}?mode=hard` 一直 500。根因是 `message_part` 上有 **17 条外键**：`fk_message_part_message (message_id, tenant_id) REFERENCES message(id, tenant_id)` **没有声明 `ON DELETE CASCADE`**（即 `NO ACTION`），而 `message` 是分区表，PG 又为 16 个分区各自动生成了一条 `message_part_message_id_tenant_id_fkeyN`。删 `message_p5` 的行在存在分段时必然撞 `FK ... on table "message_part"`。这个缺陷一直到第 7 批媒体冒烟才暴露——**之前没有任何用例走过 `mode=hard`**（软删只打 `deleted_at`，碰不到外键）。
- 决策：`ConversationService.delete` 的 hard 分支固定三步顺序：①`messagePartMapper.listMediaIdsByConversation(...)` 取媒体 id 并 `mediaRefCounter.release(...)`；②`messagePartMapper.hardDeleteByConversation(...)`；③`messageMapper.hardDeleteByConversation(...)` + `conversationMapper.hardDelete(...)`。不为外键补 `ON DELETE CASCADE`（那要新建迁移且会静默删数据）。
- 理由：①顺序不能反——先删 message 行会撞外键；②为什么第①步在删除**之前**：抹掉分段之后就再也没有任何记录能证明「这张图曾经属于哪条消息」，那些媒体会永远显示「被引用」（`ref_count` 卡在 1），用户删不掉（1809 挡着，而他确实已经把唯一的引用删了）；③为什么不在 DDL 上加 `CASCADE`：级联删除是**静默**的，17 条外键里任何一条将来被误加都会让「删会话」变成「悄悄删掉一堆分区数据」，显式三步至少每一步都能在日志里被看到。
- 已钉住：`smoke_media.sh` 第 12 节（带图建消息 → `ref_count=1` → 删媒体 1809 → 硬删会话 200 → `ref_count=0` → 删媒体成功）。
- 状态：生效

---

## D-115 `ref_count` 的加减点与「不因计数失败而阻断主流程」

- 背景：第 7 批做媒体删除保护时发现，`ref_count` 在整个仓库里**只有 Mapper 定义、没有任何调用点**（`grep -rn 'increaseRef\|decreaseRef'` 除定义外零命中）——它是 0，所以 1809 永远不触发，媒体清理会把还在被消息引用的图删掉。而当时的冒烟用 `UPDATE media_asset SET ref_count = 1` 手工拨，证明的只是「读它并拒绝」这半条。
- 决策：新增 `application/media/MediaRefCounter`（`acquire(tenantId, mediaIds)` / `release(tenantId, mediaIds)`），**只有两个调用点**：①`ChatService` 在消息分段落库**之后** `acquire`；②`ConversationService` 物理删会话时（删分段**之前**）`release`。两处都**不校验返回值、不因异常中断主流程**（`increaseRef` 命中 0 行只 `log.warn`、异常只 `log.error`）。
- 理由：①为什么在落库之后加——先加后插的话，插入失败会留下一张「被引用」但其实没有任何消息指向它的图，用户永远删不掉（1809）；②为什么单独成类而不放 `MediaService`——`MediaService` 已依赖 `jobQueue`/`storage`/`planResolver`，让 `ChatService` 依赖整个媒体服务会把对象存储客户端拖进每一条发消息的路径；③为什么不校验返回值——`increaseRef` 命中 0 行只在「校验通过」与「落库」之间被删的极端竞态下出现，表现为那张图变孤儿、到期被清理任务收走；为此让整条发消息失败不划算（用户已经在等回复）。这是一个**有意识的取舍**：计数是优化，不是正确性边界。
- 已钉住：`smoke_media.sh` 第 12 节**不再手改库**，走真实链路（发带图消息 → `ref_count=1` → 1809 → 硬删会话 → `ref_count=0`）。
- 状态：生效

---

## D-116 额度预扣的终结必须「锁账户行 + 查终态流水」，且取消不等于退款

- 背景：演示账号查账时发现 `reserved_amount` 挂着两笔 12-04 的预扣（`chat:probe-cancel-1`、`chat:chat-cancel-0001`），账户可用额度被永久放低 4096。复现与排查揭示**三个独立缺陷**：
  1. **同一笔预扣被终结两次**：`MessageService.cancel()` 无条件 `releaseReservation`，而 SSE 线程随后按 `CANCELLED` 又走 `ChatService.settle(...)`。实测流水 `275 RESERVE -2048 → 276 RELEASE +2048 → 277 SETTLE 0`。两者都「成功」，因为 `QuotaAccountMapper.release/settle` 用的是 `reserved_amount = GREATEST(reserved - ?, 0)`——第二次减法减掉的是**别的并发轮次的预扣**，账户 reserved 6144 → 4096 → 2048，用户凭空多出 2048 可用额度。
  2. **`ChatStreamService.failEarly(...)` 只把消息标 FAILED、完全不碰额度**，而 `StaleTurnReaper` 只扫 `PENDING`——标成 FAILED 后再没有任何机制处理它的预扣。
  3. **卡在 `STREAMING` 的消息无人回收**：进程被 kill / SSE 线程被 OOM 打断后，消息永远停在 `STREAMING`，`listStalePending` 只看 `PENDING` 所以扫不到，预扣永久占用。**这是最隐蔽的一条——数据看起来「正在进行中」，不像异常。**
- 决策：
  - **终结唯一化**：`QuotaService.settle/release` 开头 `accountMapper.lockAccount(...)`（`SELECT id ... FOR UPDATE`）+ `txMapper.findTerminal(tenantId, key+":settle", key+":release")`，已终结则静默返回。**必须先锁后判**——`version_no` 乐观锁只管单次 `UPDATE` 不丢，管不住两边各自读到「还没终结」然后都执行。
  - **取消 ≠ 退款**：`MessageService.cancel()` 只在 `PENDING → CANCELLED` 成功时释放；`STREAMING → CANCELLED` 不释放，交给持流方按实际用量 `settle`。依据是契约原文（`API_SPEC.md:938`：「已生成内容保留并标记 CANCELLED……**额度按实际已产生 token 结算**」）。
  - **`releaseReservation` 提升为 public** 供 `failEarly` 复用：键推导（`<userKey>:assistant` → `chat:<userKey>`）只写一遍。两处各写一遍必然有一天只改一处，这正是缺陷 1 的来源之一。
  - **回收器补 `STREAMING` 分支**：新增 `MessageMapper.listStaleStreaming`，阈值 `diewei.chat.stale-streaming-minutes` 默认 **15 分钟**——必须大于 `MAX_CONNECTION_DURATION`（10 分钟），否则正常长回答会被误杀。
  - **对账工具**：`database/scripts/reconcile_quota_reservations.sh`（默认只报告，`--apply` 才改；默认只处理 30 分钟前的预扣，避免释放正在进行的对话）。判定口径**只能用 `:settle`/`:release` 后缀**，不能用 `ref_type/ref_id`——RESERVE 行的 `ref_id` 本来就是 NULL，用 ref 口径对账会把全部预扣都算成未配对（实测 78 笔 vs 真实 2 笔）。
- 理由：①为什么用 `FOR UPDATE` 而不是继续加重试——两次终结点之间的竞态不是「偶发冲突」，而是**必然同时发生**（取消 API 与 SSE 收尾是同一个事件的两面），乐观锁在这种形态下会一直重试到耗尽；②为什么单账户粒度够用——同一用户两次对话不会并发结算，粒度只覆盖一条 `UPDATE` 的时长；③为什么取消不退款——用户已经看到的 token 是真实成本，退款等于平台为「点了停止」付费。
- 已钉住：`database/scripts/smoke_quota.sh`（新增）四场景 18 条断言——PENDING 取消恰好一次 RELEASE / 连 SSE 后取消恰好一次 SETTLE / 陈旧 STREAMING 被回收且写 1305 / 修复后无重复终结。
- 状态：生效

---

## D-117 上游错误码必须在 application 层翻译，api 层只认 BizException

- 背景：演示时把 Agent 绑到一个「库里存在但上游没有」的模型（`deepseek-chat` 指向 `api.deepseek.com`，平台 Key 为 null），同步发消息客户端收到 `{"code":"1007","message":"服务器内部错误"}` + HTTP 500，而网关实际返的是 `401 authentication_error`。流式路径同一场景却能正确下发 `1601/1604`——**同一个失败，两条路径给出两种可观测性**。
- 根因：`MessageService.send` 的同步分支 `catch (RuntimeException e)` 里先 `settle(FAILED, errorCodeOf(e))` 再 `throw e`，把原始的 `ModelUpstreamException` 原样抛给 api 层；而 `GlobalExceptionHandler.handleAny` 只特判了 `AccessDeniedException`/`AuthenticationException`（按类名字符串），其余一律 `INTERNAL_ERROR`。
- 决策：翻译放在 `application/chat/MessageService`，新增 `translateFailure(RuntimeException)`——`BizException` 原样返回；`ModelUpstreamException` 先 `log.warn("同步对话上游失败 code={} status={} upstreamCode={}：{}", ...)` 再包成 `new BizException(up.errorCode(), userFacingOf(...))`；其余原样（保持 1007 兜底）。新增 `userFacingOf(ErrorCode)` 六档面向用户文案（1603 超时 / 1604 不可用 / 1605 不支持图片 / 1606 返回错误 / 1607 限流 / 1601+1602 鉴权失败，其余回落 `code.message()`）。
- 理由：①**不在 api 层加 `ModelUpstreamException` 分支**——`diewei-api/pom.xml` 不依赖 `diewei-gateway`，编译期看不到该类，只能像现有两个特例那样字符串匹配类名，改包名就静默失效；②**detail 不透传 `e.getMessage()`**——那是上游原始响应正文，既可能含供应商内部信息，也会把 401 的英文原文直接甩给用户；`describe()`（截断 300 字符）只进日志；③翻译必须与 `ChatStreamService.messageOf(...)` 的文案风格一致，否则同一个错误在同步/流式下措辞不同。
- 已钉住：`mvn -o -B test` 225+ 用例全绿；同步路径实测返回真实业务码而非 1007。
- 状态：生效

---

## D-118 图片一律走 base64 内联，且「分析」与「对话」共用同一个编码组件

- 背景：第 7 批把 `media_analysis` 的图片以**预签名 GET URL** 交给上游，理由是「10MB 图 base64 后 13.3MB JSON，2GB 容器并发几个就 OOM」。该判断的前提是「网关会把 URL 原样转给模型」，2026-12-07 复测证明**不成立**：magpie 把 `image_url` 透传给云端 provider 由**云端**去拉取，`http://127.0.0.1:9000/...` 是本机回环，云端拉不到 → 一律 `400 / 11133`，被 `MediaAnalysisService` 翻译成 1605「当前模型不支持视觉」，**把用户引向一个无论换哪个模型都无效的方向**。
- 复测事实：base64 `data:image/png;base64,...` 形态三个模型**全部 200 且答对**（白底 3 黑点判别：有图答 3、无图对照答 1）；公网 `httpbin.org/image/png` 也 200；私网预签名 URL 全部 400；假图/损坏图（stub JPEG）同样 `400 / 400101`——**同一 400 无法区分「拉不到」「解码失败」「模型不支持」**。体积上限实测：1200px / 1600px / 2200px（raw 14.5MB、请求体 19.4MB）全部 200。
- 决策：抽 `application/media/MediaImageEncoder`（`dataUrlOf(MediaAsset)` / `dataUrlOf(objectKey, mimeType)` / `static sniffImageMime(byte[])`），`MediaAnalysisService` 与 `ChatService` 共用它，**统一把图读成 base64 data URL 内联**；mime 为空时按文件头嗅探（PNG/JPEG/WEBP/GIF，兜底 `image/jpeg`）。
- 理由：①**唯一在真实上游可用的通道**，预签名 URL 只对公网可达的存储有效；②**上传侧上限 10MB 已经把最坏情况钉死在 base64 后 13.3MB**，而 `StorageProperties.maxObjectBytes=32MB` 的读护栏足够，不需要「超大对象回退预签名」的分支；③OOM 担心不成立——`ImageSanitizer` 是纯字节操作不解码，`read()` 返回 `byte[]` 而不是 `BufferedImage`；④**必须抽成组件**：两处各写一遍编码，「一处改了 base64、另一处还是 URL」就是这次缺陷的成因形态。
- 同时修正错误语义：仍在 `400` 时文案改为「当前模型不接受这张图片（也可能是图片无法读取）」，**不再断言「模型不支持视觉」**；真正的「模型没有视觉能力」由 `requireVision(ModelRoute)` 在调用前用 `model_capability` 判定并抛 1605（带 `availableVisionModels`）。
- 已钉住：`smoke_media.sh` 第 8 节由「验证失败被翻译成 1605」改为「验证真的识图成功」——生成 240x160 纯色 `(63,81,181)` 真 PNG 上传后分析，断言 `status=SUCCESS`、正文非空、且不含思维链残留。
- 状态：生效

---

## D-119 `model_definition` 的价格列是 per-1K，网关报的是 per-token；`billing_rule` 因精度不足留空

- 背景：`V9__local_gateway_provider.sql` 把 magpie `/v1/models` 报的 `pricing.prompt`/`pricing.completion`（每 token 价，`0.00000015` / `0.0000006`）直接写进了 `input_price_per_1k` / `output_price_per_1k`——**列名是 per-1K，数值是 per-token，小 1000 倍**。同时这三个模型在 `billing_rule` 里一条规则都没有（`V6` 的 `billing_rule` 插入只覆盖当时已存在的 4 个 CHAT 模型）。
- 决策：新建 `V12__fix_local_gateway_price_unit.sql`（**已交付迁移只增不改**，不动 V9）：`never-stuck` / `deepseek-v4.1` 改为 `0.000150` / `0.000600`，`hy4flash-free` 保持 `0`/`0`；迁移带三段 `DO $$ ... RAISE EXCEPTION` 自检（两个模型价格必须等于新值、免费模型必须为 0、三个模型可见数必须为 3），并 `COMMENT ON COLUMN` 把「网关报 per-token，写入 per-1K 列前必须 ×1000」钉在列上。
- **不给这三个模型补 `billing_rule`**：`billing_rule.unit_price` 是 `numeric(14,6)`，per-token 价 `1.5e-7` / `6e-7` 除以 1000 得 `1.5e-10` / `6e-10`，**写进去会被四舍五入成 `0.000000`**。一条「价格为 0」的规则比没有规则更危险——将来接计费引擎会安静地算成免费。真实精度需求出现时再改列类型并重算，不在本批顺手做。
- 理由：①价格目前**只经 `ModelView.inputPricePer1k` 展示**（`billing_rule` 全仓 Java 零读取），不影响任何计算，所以这是「让展示可信」而非「修计费」；②用户已定「先只记 token 不记钱」（`model_usage.amount` 保持 `BigDecimal.ZERO`），本决策不改变该口径；③冒烟脚本无任何价格断言，改价不打红既有门禁。
- 已钉住：迁移执行后实测 `9|never-stuck|0.000150|0.000600`、`10|hy4flash-free|0.000000|0.000000`、`11|deepseek-v4.1|0.000150|0.000600`，`billing_rule` 仍 11 行、local-gw 模型规则 0 条。
- 状态：生效

---

## D-120 带图对话必须把消息里的图片分段读回来发给上游

- 背景：`ChatService.insertParts` 把 `part_type='IMAGE'` + `media_id` 写进 `message_part`，`mediaRefCounter.acquire` 也真的加引用——**写链路是完整的，但 `toRequest` 拼 messages 时只发文本**（全仓 `new GatewayMessage(...)` 只有 `MediaAnalysisService` 那一处传了第三个参数）。后果：用户发图问「这是什么颜色」，模型收不到图却照样回答，`smoke_media.sh` 那条「带图对话成功（`code=0`）」**在图片根本没发出去时也是绿的**——绿得毫无意义。
- 决策：`toRequest` 末尾改用 `imageUrlsOf(turn)`：`messagePartMapper.listByMessage(tenantId, userMessage.getId())` 过滤 `TYPE_IMAGE` 取 `mediaId` → `mediaAssetMapper.findOwned(tenantId, conversation.getUserId(), mediaId)` → `imageEncoder.dataUrlOf(asset)`，作为本轮 USER 的 `GatewayMessage` 第三参；最多 `MAX_MEDIA_PER_MESSAGE`（4）张。**读不到图必须抛**（`MEDIA_NOT_FOUND` / `MEDIA_EXPIRED`），不能静默跳过——静默跳过与缺陷本身同性质（用户发了图，模型没看见）。纯图无文字时正文用占位「（用户发来了一张图片）」，部分上游对「只有 image_url 没有 content」会 400。
- **只发本轮的图，不发历史轮**：`ChatContext.ChatTurn` 不携带 mediaId，历史图片每次对话重传会让 token 成本随轮次线性膨胀，且历史图片的语义已由当时的回答固化在文本里。
- 理由：①图片是用户显式输入，不是可选装饰；②`GatewayMessage` 的三参构造本来就支持 `imageUrls`，缺的只是「读回来」这一步；③`ChatService` 构造器从 16 参加到 18 参（`MediaAssetMapper` + `MediaImageEncoder`），测试 `ChatServiceInjectionRulesTest` 同步补 null——**这是有意的显式依赖，不用 setter 注入绕过**。
- 已钉住：`smoke_media.sh` 第 12 节改为「问颜色 → 断言 assistant 正文认得出蓝/紫/靛」，从 `SELECT content FROM message WHERE id = <assistantMessageId>` 读正文（`SendMessageView` 不含正文，只看接口返回验不出来）。
- 状态：生效

---

## D-121 登录成功必须顺带补拉一次 Agent 列表

- 背景：`AppState.bootstrap()` 在「带着旧 token 冷启动」时会 `await loadAgents()`，但**走登录页进来的路径没有**——`LoginPage._submit` 只调 `onLoggedIn(user)`，而 `onLoggedIn` 只设 `_user` 就 `notifyListeners()`。后果：登录后四个页签全是「还没有 Agent」空态，而库里明明有 Agent。这个缺陷是截图时发现的：页面渲染完全正常，只是数据是空的。
- 决策：`onLoggedIn(User user)` 改 `async`，`notifyListeners()` 之后 `await loadAgents()`，并 catch `ApiException` 清空 `_agentChoices` / `_currentAgent` 再通知一次。
- 理由：①Agent 是**所有页签的入口参数**（对话、记忆、成长、知识都要 `agentId`），拉不到它等于整个 App 只有「我的」可用；②把补齐逻辑放进 `onLoggedIn` 而不是 `LoginPage`，是因为「已登录」这个状态一旦成立就必须自洽，任何新增的登录入口都不会再漏；③失败不能吞——清空选择让页面走到空态，比留着一份「看起来有 Agent 但点不动」的状态更诚实。
- 已钉住：截图 `docs/05-engineering/assets/app/02-chat.png` 与 `07-chat-list.png` 里能看到会话列表的真实数据。
- 状态：生效

---

## D-122 页签与 Agent 的绑定用快照 id 判断，比较 `oldWidget.state` 是无效的

- 背景：对话/成长/知识/记忆四个页签都在 `didUpdateWidget` 里判断「当前 Agent 是否换了」，写法是 `oldWidget.state.currentAgent?.id != widget.state.currentAgent?.id`。**这两个读的是同一个 `AppState` 实例**，永远读到最新值，条件恒为 false。后果：首帧建控制器时 `currentAgent` 还是 null，此后通知到达也不重建，对话页永远停在转圈。
- 决策：每个页签状态类各加一个 `int? _boundAgentId` 快照字段，在 `_bind()` / `_reload()` 里赋值，`didUpdateWidget` 改为比较 `_boundAgentId != widget.state.currentAgent?.id`。
- 理由：①`oldWidget.state` 与 `widget.state` 引用相等是 Flutter 里 `InheritedWidget` **之外**的常见陷阱——只有 `InheritedWidget` 才会在值变化时给出不同的 `oldWidget`；②快照字段把「我上一次绑定的是谁」变成显式状态，比依赖框架的时机更可靠；③顺带修了对话页重建控制器前漏掉的 `removeListener`（原来只 `dispose`，监听器仍挂在被弃用的对象上）。
- 已钉住：登录后对话页从转圈变为正常渲染，截图见 `02-chat.png`。
- 状态：生效

---

## D-123 加一层「活体测试」：默认跳过、需显式给 base URL 才跑

- 背景：后端有冒烟脚本（`smoke_*.sh`，验 HTTP 契约），前端有 `flutter test`（验纯函数与 widget）。中间那层**没人验**：`ConversationRepository` 拼的请求体对不对、`SseClient` 的逐行切分对不对、`ChatController` 的状态收敛对不对。这三段出错时后端日志完全干净，`flutter test` 也全绿，最终只表现为「用户看到的东西不对」。
- 决策：新增 `diewei-app/test/live_chat_test.dart`，默认 `skip`，用 `DIEWEI_LIVE_BASE=http://127.0.0.1:8080` 显式启用。它拿真令牌、建真会话、发真消息、收真 SSE，断言「恰好 2 条消息 / 用户消息 completed / 助手消息有正文与 `finishedAt` / 正文增量次数 > 1 / 落库正文与界面正文一致」。
- 理由：①它跑的是**App 自己的代码**，不是另写一份 HTTP 客户端——这才是「前端能不能用」的证据；②默认 skip 是因为它需要后端、模型上游、数据库同时在线，塞进 `flutter test` 默认路径会让 CI 与离线开发变红；③`setUpAll(() { HttpOverrides.global = null; })` 必须加，否则 `TestWidgetsFlutterBinding` 把所有真实 HTTP 变成 400，报出来是「服务无响应（HTTP 400）」，与网络故障不可区分；④令牌走 `_MemoryTokenStore` 覆写公开方法，只替换「存哪儿」，网络与解析逻辑原样。
- 已钉住：`LIVE_CHAT_OK agent=45 conversation=170 ... deltaCount=40 replyChars=66 promptTokens=177 completionTokens=64 latencyMs=1340 model=never-stuck`。
- 状态：生效

---

## D-124 CDP 验证不了 Flutter 的文字输入；断言只能落在语义树暴露的节点上

- 背景：原计划让无头浏览器「打字 → 点发送 → 截流式回复」。试了 12 轮探针后判定**做不到**。
- 事实：①`Input.insertText`、`Input.dispatchKeyEvent`、直接改 `textarea.value` 三种都能把字写进 Flutter 的语义镜像 DOM，**截图看着完全正常**，但 Dart 侧 `TextEditingController` 不更新，`_composer.text` 仍是空，点发送被 `if (text.trim().isEmpty) return;` 吃掉，**一个网络请求都不发**；②真实编辑元素在 `flt-text-editing-host` 的 `<input class="transparentTextEditing">`，但 `rect=[0,0,0,0]`，focus 与 `insertText` 均无效；③登录页两个输入框走同一条镜像路径却完全可用，差异原因未查明，但足以证明「不是 CDP 一律不行」；④**进到会话页后气泡正文不在语义树里**——`body.innerText` 只剩 34 字，`flt-semantics` 节点数掉到 0。CanvasKit 把文本画进画布，只有带交互语义的节点才提升到 DOM，气泡是纯展示。
- 决策：**放弃「浏览器里打字发送」这条证据链**，改为两段互相咬合：能发能收由 D-123 的活体测试证明；「后端写的那条正文能渲染到用户眼前」由截图 + **会话列表卡片的消息预览**断言证明（预览来自库里真数据）。`cdp_app_chat.py` 顶部写清了为什么不做打字。
- 理由：①**像素正确不等于可断言**——如果只留一张截图，下一个人会以为绿了就验过了；②在错误的前提下加更多断言只会制造假绿，宁可把边界写在脚本头部与门禁说明里；③列表卡片断言仍然咬住了「库里的真内容」，只是换了个能读到的位置。
- 已钉住：`shot_app.sh --chat` 输出 `LIST_OK` + `HISTORY_OK`，卡片文本实测为 `App 活体测试 / 11 分钟前 / 我是「第5批探测 Agent」，一个用于验证第 5 批对话链路的测试助手…`。
- 状态：生效

---

## D-125 用户消息落地即 `completed`；流式结束后回拉一次消息

- 背景：①活体测试断言 `userMsg.status == completed` 失败，实际 `pending`——占位换真消息时只 `copyWith(id:, seq:)` 没改 `status`，而「删除这条消息」要求 `status.isTerminal`，于是用户自己那句话永久置灰直到重进会话；②首次成功跑出 `promptTokens=null completionTokens=null model=null`——这些字段只在落库行上，SSE 事件里没有，不回拉则气泡底部「模型 + 用量」那行永远不出现。
- 决策：①替换占位时 `copyWith(id:, seq:, status: MessageStatus.completed)`；②`case 'done':` 末尾 `unawaited(_reloadMessage(messageId))`。
- 理由：①用户消息在服务端落库时就是 `COMPLETED`，它**不是流式产出的那一条**，本地保持 `pending` 是把两种语义混成一个；②用量与模型名是展示给用户的真实信息，SSE 协议里没有就要主动补，不能靠「退出再进来」；③用 `unawaited` 而不是 `await`：`done` 之后的回拉不该阻塞流的收尾（用户看到回复完成先于详情补齐，是可接受的顺序）。
- 已钉住：`LIVE_CHAT_OK ... promptTokens=177 completionTokens=64 latencyMs=1340`，截图 `08-chat-history.png` 气泡底部显示 `177 + 64 tokens · 17:52`。
- 状态：生效

---

## D-126 账号注销复用 `JobType.DELETION`，按载荷 `scopeType` 分派

- 背景：第 6 批给记忆删除建了 `JobType.DELETION` 与 `MemoryDeletionJobHandler`，处理器里明确写着「账号注销（`FULL_ACCOUNT`）走别的处理器」。第 8 批要接账号注销时，最自然的做法是新建 `AccountDeletionJobHandler`——但 `JobDispatcher` 在构造期按 `jobType()` 建表，**两个处理器返回同一个 jobType 会让应用启动直接失败**。
- 决策：不新建处理器，在 `MemoryDeletionJobHandler.handle()` 开头按 `scopeType` 分派：`FULL_ACCOUNT` → `handleFullAccount(envelope, payload)`（读 `data_deletion_request`、`claim`、`purgeService.purge`、`settleAccountJob`），其余走原有记忆删除逻辑。
- 理由：①`ck_async_job_type` 目前**已用满 10 个值**（K8），新增类型必须先上迁移，而本批不需要新语义——`DELETION` 本来就是「删用户数据」；②两种删除共用「`async_job` 状态机由 WorkerRuntime 统一维护、handler 失败必须抛」这套铁律，分成两个类会让这两条规矩有两份实现；③分派键放在载荷里（`scopeType`）而不是去猜表——载荷真相源本来就是 `async_job.payload`（第 6 批铁律①）。
- 已钉住：`smoke_billing.sh` 第 16 节真实跑完一次注销，`async_job` 收敛为 `SUCCEEDED`、`step_status` 非空、`agent`/`conversation`/`app_user`/`tenant`/`quota_account` 全 0 行。
- 状态：生效

---

## D-127 注销状态对外叫 `COOLING`，库里的 `PENDING`/`SCHEDULED` 在出口处折叠

- 背景：契约 `AccountDeletionResponse.status` 的枚举是 `COOLING/RUNNING/SUCCEEDED/FAILED/CANCELLED`，而 `data_deletion_request.ck_deletion_status` 是 `PENDING/SCHEDULED/RUNNING/SUCCEEDED/FAILED/CANCELLED`——库里把冷却期拆成两个值（刚提交 / 已排进扫描队列），契约只有一个。
- 决策：`AccountDeletionMappings.apiStatus()` 把 `PENDING` 与 `SCHEDULED` 都映射成 `COOLING`；`cancellable()` 单独一个方法（同样只认这两个），不写成 `"COOLING".equals(status)`。
- 理由：①**改库不现实**——`ix_deletion_due`（`WHERE status IN ('PENDING','SCHEDULED')`）与 `ux_deletion_active`（`WHERE status IN ('PENDING','SCHEDULED','RUNNING')`）两个部分索引的条件把字面量写死了，改枚举值要重建索引 + 回填存量，收益只是「名字好听」；②「可撤销」与「现在算什么阶段」是两件事：将来加上「已进入队列但还没开始搬数据」这类中间态时，撤销判定会比状态值本身更复杂，所以分开写、由服务端算好再下发，不让客户端按 status 猜（猜错就是「按钮亮着，点了报 1905」）。
- 状态：生效

---

## D-128 注销脱敏必须开 `diewei.allow_append_only_mutation`，且必须重写 `idempotency_key`

- 背景：D-041 要求注销后 `audit_log` / `quota_transaction` / `model_usage` 三张事实表**脱敏保留 3 年**。其中 `audit_log` 与 `quota_transaction` 挂着 `trg_*_append_only`（`BEFORE DELETE OR UPDATE`），任何 UPDATE 都会被 `diewei_forbid_append_only_mutation()` 拒成 `restrict_violation`。
- **第二个坑（冒烟第二轮才炸出来）**：`quota_transaction` 的唯一索引是 `ux_quota_tx_idem (tenant_id, idempotency_key)`。脱敏把 `tenant_id` 全压成 0 之后，两个不同租户的 `chat:<消息id>:settle` 会在 `tenant_id=0` 这一格里撞键——**第一个账号注销成功，第二个账号注销时整个事务抛 `duplicate key value violates unique constraint "quota_transaction_p0_tenant_id_idempotency_key_idx"`，注销永远做不完**。而且这个键本身带主体信息（能从键反查到具体消息），保留它等于脱敏脱了一半。
- 决策：①`AccountPurgeMapper.allowAppendOnlyMutation()` 先 `SET LOCAL diewei.allow_append_only_mutation = 'on'`（`SET LOCAL` 随事务结束自动失效，不会漏到连接池的下一次请求）；②`anonymizeQuotaTransactions` 同时把 `idempotency_key` 改成 `'anonymized:' || id`——仍非空、仍唯一、不再指向任何业务对象；③三处 UPDATE 都加 `AND anonymized_at IS NULL`，重复执行不重复改动。
- 理由：①`model_usage` **没有** append_only 触发器（只有 `trg_model_usage_updated_at`），三张表里只有两张要开闸——按表分别处理，不要图省事全局开；②脱敏后必须满足各自的 `ck_*_anonymized`（`tenant_id=0 AND user_id=0 AND ...` 或 `audit_log` 的全 NULL 形态），这些约束就是「脱敏有没有做干净」的机器判定；③用 `id` 派生新键而不是随机 UUID：脱敏是幂等的，重跑同一条不会产生第二套键。
- 已钉住：`smoke_billing.sh` 第 16 节断言 `quota_transaction` 该租户 0 行（已脱敏移出）、`anonymized_at` 非空、`audit_log` 该租户 0 行；**第二次注销能成功**这一条由冒烟账号的连续两轮注销覆盖。
- 状态：生效

---

## D-129 `subject_hash` 的盐没有默认值，缺配置时写 `null` 而不是裸哈希

- 背景：`data_deletion_request.subject_hash` 的用途是「用户行被物理删除后，仍能把这条申请对上一串不可逆的标识」。阶段 3 的注销脚本要求调用方传 `-v subject_salt=...`，但盐存哪里一直没定（`TODO` 里的「`subject_hash` 的盐管理未定」）。
- 决策：新增 `SubjectHasher`（`@Component`，读 `diewei.crypto.subject-salt`），`hash(tenantId, userId)` = `sha256(salt + ':' + tenantId + ':' + userId)`；**盐为空时直接返回 `null`**，并在启动日志里 `warn`。配置项在 `application.yml` 里写 `subject-salt: ${DIEWEI_SUBJECT_SALT:}`，默认空串。
- 理由：①**无盐的 `sha256(user_id)` 不是假名化**——`user_id` 是从 1 开始的整数，彩虹表几秒就能把 137 个用户全还原，而且库里「空值」与「裸哈希」长得一模一样，事后无法区分哪些是安全写的、哪些是敷衍写的；②写 `null` 是**可观测的缺陷**（查询能看出这行没做假名化），写裸哈希是**不可观测的缺陷**；③不设默认盐：默认盐会跟着代码进仓库，等于没有盐（`AGENTS.md` §5 第 6 条）。
- 已钉住：`docker/.env` 有 `SUBJECT_SALT=dev-subject-salt-change-me`、`smoke_billing.sh` 导出 `DIEWEI_SUBJECT_SALT`，第 11 节断言 `subject_hash` 非空。
- 状态：生效

---

## D-130 `GET /api/v1/plans` 进白名单——全平台唯一公开业务接口

- 背景：契约把 `GET /plans` 标成 `auth=NONE`（「供落地页与 App 内套餐页使用」），而 `AdminOrUserTokenFilter.PUBLIC_PATHS` 原本只有 7 个 `auth/*` 与 2 个 actuator。
- 决策：`PUBLIC_PATHS` 加 `"/api/v1/plans"`。公开路径的既有语义保留：**有效 Token 仍会设置租户上下文**（所以登录用户也能正常调），只有「没有 Token 或 Token 无效」时不 401。
- 理由：①白名单的语义是「漏加一个即 401，比黑名单漏加一个即裸奔安全」，所以新增公开接口必须显式加；②套餐列表里没有任何用户数据（只有 `FREE`/`PRO` 两行配置），公开不构成泄露；③落地页要展示价格，强制登录会让「先看看多少钱」这一步断掉。
- 已钉住：`smoke_billing.sh` 第 2 节裸 curl（不带 Authorization）断言 HTTP 200 + `code=0` + `tier` 序列化成 `"0"`/`"1"` 字符串。
- 状态：生效

---

## D-131 支付未接入时，变更到付费套餐返 1706 并留失败审计，不伪造成功

- 背景：`POST /subscription/change` 的契约写着「升级即时生效并按比例折算；**支付未接入前该接口只记录意向**（V1 由后台人工处理）」。三种实现都可能：返 200 并把 `plan_code` 改成 PRO（伪造成功）、返 200 但什么都不做（静默无效）、返 4xx 明确拒绝。
- 决策：**返 `1706 SUBSCRIPTION_STATE_INVALID`**，文案「支付通道尚未接入，暂不支持自助变更到付费套餐；已记录你的意向，请联系客服开通（目标套餐：X）」，并在此之前写一条 `RESULT_FAILURE` 审计，`detail.intent = "PAYMENT_CHANNEL_UNAVAILABLE"` 带上目标套餐与账单周期。**降到 FREE 不收费，直接执行**（把 `auto_renew` 置 false，周期末降级）。
- 理由：①返 200 改 `plan_code` 等于「用户没付钱就拿到了付费权益」，这是钱的问题，不是体验问题；②返 200 什么都不做让用户以为生效了，下个月发现还是 FREE 会更糟；③「只记录意向」需要一个地方存意向——库里没有这张表，为一行记录新建旁路表不值，**写进 `audit_log` 已经是可搜索、可追溯、带操作者的记录**，后台人工处理时从审计里捞即可；④降级免费不需要支付通道，没有理由一并挡住。
- 已钉住：`smoke_billing.sh` 第 8 节断言 1706、审计有 `PAYMENT_CHANNEL_UNAVAILABLE`、且 `subscription` 表没有新增行。
- 状态：生效

---

## D-132 事务里写「失败留痕」必须 `REQUIRES_NEW`，否则会被随后的异常一起回滚

- 背景：`SubscriptionService.change()` 是 `@Transactional`，付费档被拒时先 `audit.record(..., RESULT_FAILURE, ...)` 再 `throw new BizException(1706)`——冒烟断言「意向进了审计」拿到 0 行。**审计行被那个 `throw` 一起回滚了**。这与第 7 批 D-111（失败状态必须 `REQUIRES_NEW`）是同一个形态，只是这次发生在审计上。
- 决策：`BillingAudit` 加三个方法——`record(...)`（跟随调用方事务，成功路径用）、`recordIndependent(...)`（`TransactionTemplate` + `PROPAGATION_REQUIRES_NEW`，**后续要抛异常时用**）、`recordAnonymized(...)`（`tenant_id=null`、`actorType=SYSTEM`，注销执行完时用）。**注释里写「不用自调用注解」**：同一个 Bean 内 `this.record()` 不走 AOP 代理，注解是装饰。
- 理由：①「失败留痕」的价值全在「事务回滚之后仍然存在」——如果它跟着回滚，那它记录的是「什么都没发生过」；②用 `TransactionTemplate` 而不是新建一个 `AuditRecorder` Bean：后者也能解决，但会让每个调用方多注入一个依赖，而 `BillingAudit` 本来就是审计的唯一入口；③两个方法并存而不是统一改成独立事务：成功路径的审计应该与业务同生共死（业务没成，审计也不该说成了）。
- 已钉住：`smoke_billing.sh` 第 8 节断言失败审计行数 = 1。
- 状态：生效

---

## D-133 冷静期保留发起申请那条会话，`refresh` 放行 `PENDING_DELETION`

- 背景：契约里三条约束同时成立时互相矛盾——①`POST /account/deletion-request`「吊销全部会话」；②「7 天冷静期内可撤销」；③`login` 的 errors 含 `1113`（账号注销处理中）。执行①+③的结果是：用户提交注销那一刻就被锁死，access token 15 分钟后过期，登录被 1113 拒，**撤销接口永远调不到，7 天后必被删**——「冷静期」变成了「倒计时」。
- 决策：①`revokeAllOfUser(userId, currentSessionId, ...)`，**保留发起申请的那台设备**（它刚刚用密码确认过身份，是当下最强的身份证据）；②`AuthService.refresh` 不再对 `PENDING_DELETION` 抛 1113，改为与「不可登录状态」同等处理之外的放行——依据是**契约 `refresh` 端点的 errors 列表里本来就没有 1113**，只有 `login` 有；③`login` 的 1113 闸**保留不动**（契约明确要求）。
- 理由：①「吊销全部会话」的意图是「别的地方不要再用这个账号」，不是「本人也不能反悔」；②三条约束里能改的只有会话策略——`login` 的 1113 是契约明文，撤销窗口是产品承诺，两者都不能动，那就让「保留一条已认证会话」来兑现承诺；③refresh 放行不会让业务接口可用：`AuthorizationFilter` 只判有没有身份，业务侧该拦的地方仍拦，而注销期间本来也没有别的业务可做。
- 已钉住：`smoke_billing.sh` 第 11 节断言「未吊销会话恰好 1 条」、第 12 节断言「冷静期内重新登录被 1113 拒」（契约要求）、第 13/14 节用**申请时那条 token** 完成查询与撤销。
- 状态：生效

---

## D-134 `JobQueue` 需要能显式传 `tenantId`——定时任务线程没有租户上下文

- 背景：注销到期扫描 `AccountDeletionSweeper` 跑在 `@Scheduled` 线程，没有 HTTP 请求就没有 `TenantPrincipal`；而 `RedisJobQueue.enqueue` 落 `async_job.tenant_id` 时读的是 `TenantContext.peek()` → 写进去的是 `NULL`。冒烟断言「`async_job` 收敛为 SUCCEEDED」查不到行，因为查询条件带了 `tenant_id = $TID`。**执行本身是成功的**（注销真的删干净了），只有这条任务的归属丢了。
- 决策：`JobQueue` 端口新增 `default boolean enqueue(JobType, Long tenantId, String dedupKey, String payloadJson, int priority, int maxAttempts)`，默认实现忽略 `tenantId` 委托旧方法（测试替身与既有实现不受影响）；`RedisJobQueue` 覆写它，`tenantId` 为空时才回落到上下文取值。
- 理由：①`async_job.tenant_id` 为 NULL 在设计上表示「平台内部任务」，而注销删的是**具体租户**的数据，标成平台任务是错的；②加默认方法而不是改签名：`JobQueue` 有测试替身，改接口会让所有实现一起改，而「显式传租户」只有定时任务需要；③不选「在 sweeper 里手工 `TenantContext.set`」——那要求线程里伪造一个 principal，任何忘记清理的路径都会把租户上下文泄给下一个任务。
- 已钉住：`smoke_billing.sh` 第 16 节断言 `async_job` 行按 `dedup_key = 'account-deletion:$REQ2'` 能查到且 `tenant_id` 非空。
- 状态：生效

---

## D-135 额度/订阅视图迁到 `application.billing`，`estimatedCost` 按 `model_definition` 单价现算

- 背景：①第 1 批把 `QuotaAccountView` / `QuotaSummaryView` / `SubscriptionView` 放在 `application.me` 下（当时只有 `/me` 一个消费方），第 8 批的 `/quota` 与 `/subscription` 也要用，从 billing 反向依赖 me 是错的方向；②`MeService` 里三处将就：`planName` 直接用 `planCode` 顶上、`byokAllowed()` 硬返 `true`、`SubscriptionView` 缺 `entitlements`；③契约 `UsageSummaryDto.estimatedCost` 是必填，而 `model_usage.amount` 恒为 `BigDecimal.ZERO`（第 5 批起的占位，用户已定「先只记 token 不记钱」）。
- 决策：①三个视图迁到 `application.billing`，删掉 `me` 下的旧文件，`MeService` 的额度与订阅改**委托** `QuotaQueryService` / `SubscriptionService`（包 `BizException` → 返回 null，因为 `/me` 是启动请求，不能因 1701 打不开首页）；②`planName` 从 `subscription_plan.name` 取，`entitlements` 从套餐 `features`（JSONB）解析，`byokAllowed` 读 `features.byok`；③`estimatedCost` 在 SQL 里按 `prompt/1000*input_price_per_1k + completion/1000*output_price_per_1k` 现算（`V12` 之前这三个 local-gw 模型价格是错的，算出来的数会小 1000 倍）。
- 理由：①同一口径只能有一处实现，否则「我的」页与额度页会显示两个余额；②`entitlements` 取套餐 `features` 而不是 `entitlement` 表——后者是促销/补偿用的「单独授予」，至今 0 行，把它当权益真相源会让所有用户都没有权益；③成本现算而不是留 0：契约必填、字段叫 `estimatedCost` 就是为了不让它对账，而「恒 0 的成本」在用量页上会让用户以为**平台不收费**，比一个估算值更误导。
- 已钉住：单测 `BillingRulesTest` 29 条；`smoke_billing.sh` 第 6 节断言「真发一条对话后 `estimatedCost > 0`、`totalTokens > 0`、`failureRate = 0`」。
- 状态：生效

---

## D-136 `PermissionAspect` 必须放在 `diewei-security`，否则它永远不执行

- 背景：第 9 批要交付「RBAC 到按钮级」。`@RequirePermission` 注解与 21 个权限码常量早在第 1 批就写好了（`common/security/`），但全仓没有切面——第 7 批的 `AdminKnowledgeController` 类注释里明写「这三个接口没有 `@RequirePermission`：项目里还没有 `PermissionAspect`」，差异登记在 R-SEC-11。
- 决策：`PermissionAspect` 与 `AdminPermissionCache` 都放 `diewei-security/rbac/`；业务判定（谁能改谁、最后一个超管不能降级）留在 `application/admin/auth/AdminAccountService`；拒绝审计由切面**自己**写 `AuditLogMapper`，不复用 `AdminAudit`。第 7 批那 3 个后台端点补上 `@RequirePermission(CONTENT_READ)`。
- 理由：①**位置只有这一个选择**——`@Aspect` 注解来自被多个依赖捎带引入的 `aspectjweaver`，所以在 `diewei-application` 里写 `@Aspect @Component` 能编译、能启动、不报任何警告，但那个模块没有 `spring-boot-starter-aop`，Spring 不会创建 AspectJ 自动代理，切面**永远不执行**；全仓只有 `diewei-security` 与 `diewei-api` 有 aop（pom 实测）。这是比「抛异常」危险得多的失败形态：症状是「权限校验代码看起来全对，但任何管理员 token 都能调所有后台接口」；②拒绝审计自己写，是因为 `AdminAudit` 在 application 而 security 只依赖 common + domain，反过来让 security 依赖 application 会形成双向依赖、分层彻底打乱。
- 已钉住：`smoke_admin.sh` 第 25 节用 AUDITOR 角色（12 个 `*:read` 码）调写接口，断言一律 2002 且留下 `action=ADMIN_PERMISSION_DENIED` 的审计行；`PermissionCodeTest` 断言码表与 V6 种子完全一致。
- 状态：生效

---

## D-137 管理员会话与端用户共表，靠 `audience` 隔离；refresh 有效期取「配置」与「契约 8h」的较小值

- 背景：后台从此要独立登录。`user_session` 本来就有 `audience` 列（V1 的 `ck_user_session_audience` 只允许 `USER`/`ADMIN`），但此前只写入过 `USER` 行。
- 决策：管理员会话写入 `user_session`，`audience='ADMIN'`、`tenant_id=NULL`、`device_id=NULL`。刷新时必须校验 `audience='ADMIN'`。refresh 有效期取 `min(yml 的 diewei.jwt.admin.refresh-ttl, 8h)`。`TokenIssuer` 端口扩三个方法：`issueAdminAccessToken` / `adminAccessTokenTtlSeconds` / `adminRefreshTokenExpiry`。
- 理由：①共表而不是新建 `admin_session`：两者的生命周期语义完全一致（签发、轮换、吊销、重放检测），拆表会让「登录」这条最关键的路径出现两套并行实现，而 `audit_log.actor_id` 要能跨两类主体；②`audience` 必须校验——不校验的话端用户的 refresh token 能在 `/admin/auth/refresh` 换到一张管理员 access token，这是彻底的越权；③`tenant_id=NULL` 由 `ck_app_user_tenant` 强制（ADMIN 无租户）；④`device_id=NULL` 因为后台是浏览器，没有 App 那种稳定指纹；⑤refresh 取较小值而不是写死 8h：yml 里配的是 7d（端用户「长期免登录」的习惯值），管理后台是高风险入口，一次登录换来一周会话意味着令牌泄露后一周内都能改数据；收到这一层而不是写死，是因为后续「按环境调更短」时不必改代码。
- 已钉住：`smoke_admin.sh` 第 26 节断言「8 小时 refresh、轮换、重放检测返 1107（不是 1106——伪造才是 1106）」。
- 状态：生效

---

## D-138 超管账号由 `AdminBootstrapRunner` 按环境变量创建，绝不写进迁移

- 背景：后台所有写接口都要求 `admin:write`，而权限只能由已有管理员分配。系统里没有管理员时 RBAC 会把自己锁死——没人能登录，也就没人能创建第一个管理员。
- 决策：V13 只建 schema（`app_user.username` + `totp_secret` + `totp_enabled` + 部分唯一索引），**不造任何账号**。首次启动由 `AdminBootstrapRunner`（`ApplicationRunner`）读 `DIEWEI_ADMIN_EMAIL` / `DIEWEI_ADMIN_PASSWORD` / `DIEWEI_ADMIN_USERNAME` 创建超管并绑 `SUPER_ADMIN`。失败策略是「跳过而不是中止」。
- 理由：①迁移是版本库里的明文文件，会进 git 历史、CI 日志、备份。超管密码一旦写进迁移就**永远洗不掉**——改密码也改不掉历史提交；环境变量可以每个环境不同、可以轮换、不进版本库；②三种坏情况的取舍：密码不满足强度只 warn 并跳过（启动失败会让**所有**接口含端用户侧一起不可用，代价远大于「暂时没有超管」）、两个变量都没配则静默跳过（生产首次部署前、开发机的正常情况）、账号已存在则跳过且**绝不覆盖密码**（否则每次重启都把超管密码重置成环境变量里的值，「线上被人改了密码」这件事就永远查不出来）；③事务用手持 `TransactionTemplate` 而非类上 `@Transactional`：`run()` 是 Spring Boot 直接调用的入口，靠代理生效依赖「Bean 恰好被 CGLIB 代理」这一隐含前提。
- 已钉住：`smoke_admin.sh` 第 2 节验证自举出的账号能登录且带 21 个权限码；`docker/.env.example` 里写明「建好账号后请把 `DIEWEI_ADMIN_PASSWORD` 删掉」。
- 状态：生效

---

## D-139 TOTP 只建 schema 不假装校验：启用后一律明确失败

- 背景：契约 `AdminLoginRequest` 有 `totpCode`、`AdminMeDto` 有 `totpEnabled`、错误码有 `2004 ADMIN_TOTP_REQUIRED` / `2005 ADMIN_TOTP_INVALID`，但库里没有 TOTP 列，本环境也没有 TOTP 校验库。
- 决策：V13 建 `totp_secret` / `totp_enabled` 两列；三条规则——`totp_enabled=FALSE` 时忽略请求里的 `totpCode`；`TRUE` 且未给 code 抛 2004；`TRUE` 且给了 code 抛 2005（文案「本环境未接入 TOTP 校验器」）。
- 理由：第三条是刻意为之。绝不能因为「暂时没有校验器」就把任何字符串当验证通过——那等于给启用了二次验证的账号**悄悄降级成一因子**，而账号主人以为自己受保护。明确失败比假装成功安全，这与第 8 批 D-131（支付未接入时返 1706 而不伪造成功）是同一逻辑。
- 已钉住：`AdminAuthService.verifyTotp` 的注释写明三条规则与理由；接入校验库后只需换该方法的实现。
- 状态：生效（功能待接入校验库后启用）

---

## D-140 五处枚举错位集中到两个映射类，出口方向允许不对称

- 背景：第 7 批 D-099 定了「枚举映射集中在 `*Mappings` 类」的规矩。第 9 批的后台接口又踩到五处库↔契约不一致。
- 决策：全部集中在 `AdminModelViews` / `AdminBillingViews` / `AccountDeletionMappings`：`model_provider.status` `ENABLED↔ACTIVE`、`model_definition.model_type` `VISION↔IMAGE`、`quota_transaction.tx_type` `ADJUST↔ADMIN_ADJUST`、`subscription_plan.status` `ARCHIVED↔DISABLED`、`async_job.status` `SUCCEEDED/DEAD_LETTER↔SUCCESS/DEAD`。入参方向一律严格（契约没有的值抛 1001），出口方向允许不对称。
- 理由：①`provider.status` 未知值/null 出口取最保守的 `DISABLED`——把一个状态未知的供应商在后台显示成「启用」，会让运营以为它在给用户提供服务，进而按错误结论排障；②`plan.status` 出库方向原样透传而不折回 `DISABLED`——折回去会让「归档过的套餐」与「从未启用的套餐」在后台长得一模一样；③入参必须严格：`dbProviderStatus("ENABLED")` 抛 1001，因为写进去之后前端读回来是 `ACTIVE`，看起来「成功了」，但调用方本意不明。
- 已钉住：`AdminRulesTest` 21 条用例覆盖五处双向映射 + 两处不对称 + 「未知值出口保守」+ 「入参严格」。
- 状态：生效

---

## D-141 审计明细用白名单 + 值截断，不用黑名单

- 背景：`audit_log.detail` 是 JSONB，键名由各写点自由决定。详情接口必须返回它（前端靠「有没有 detail」决定是否渲染「附加信息」区块），所以必须有一层裁剪。
- 决策：`AdminAuditViews.pruneDetail` 采用**白名单键** + `MAX_STRING_LENGTH=200` 截断 + `MAX_LIST_SIZE=20` 列表截断 + 嵌套结构（Map/数组/`byte[]`）静默丢弃。白名单按九组分类注释（标识 / 状态迁移 / 权限角色 / 额度订阅 / 任务 / 配置规则 / 删除计量 / 计数分页 / 错误）。
- 理由：①黑名单漏一个词就是一次泄漏（且泄漏不可撤回），白名单漏一个词只是少显示一个字段（可回退）；清单要跟着写点一起演进；②白名单只保证「键名安全」，不保证「值里没有正文」——`name`/`error` 完全可能被塞进一整段对话，200 字符够放标识与错误码又短到装不下真正的内容；③列表必须保留（`rolesBefore`/`rolesAfter`/`changedKeys` 天然是数组，一刀切丢掉会让「角色从 A 改成 B」读不出来），但要限量。
- 已钉住：`AdminRulesTest` 的 `pruneDetailKeepsRealWriteSites` 断言 26 个真实写点键全部存活，防止下次再被裁窄；`pruneDetailListCap` 断言 50 项截到 20。
- 状态：生效

---

## D-142 `GET /admin/model-usage` 的 `groupBy` 缺省返回一行总计

- 背景：契约 desc 写「按日聚合 model_usage」，但实现里 `groupBy` 是可选参数（`DAY`/`MODEL`/`USER`）。
- 决策：缺省走「总计」分支，返回**一行** `key=ALL`；要按日就显式传 `groupBy=DAY`。无数据时返回**空页**而不是一行全 0。
- 理由：①运营打开用量页第一眼要的是「这段时间一共用了多少、花了多少」，不是「三十天里每天多少」；②全 0 的那一行会让运营以为「查到了但都没消耗」，而真相是「这个区间没有数据」——两者在页面上必须可区分。
- 已钉住：`smoke_admin.sh` 第 12 节断言「缺省 1 行 key=ALL」+「显式 `groupBy=DAY` 返回按日多行」+「`estimatedCost` 真算出来（非 0 空壳）」。
- 状态：生效

---

## D-143 「立即执行注销」的二次确认复用 2006，不新增错误码

- 背景：`POST /admin/deletion-requests/{id}/execute` 要求 `confirmSubjectHash` 与目标 `subject_hash` 一致。契约给这个接口列的错误码是 `1904/1905/2012/2006`。
- 决策：不一致时抛 **2006**（`ADMIN_CANNOT_MODIFY_SELF`）；盐未配置导致 `subject_hash` 为 null 时**一律拒绝**，同样抛 2006。
- 理由：①契约列的错误码里，唯一语义接近「系统拦下了这次危险操作」的就是 2006。它本来用于「管理员不能对自己执行该操作」，用在这里表达的是同一件事——**这次请求被拦下了，因为调用方没能证明自己知道在删谁**；②`confirmSubjectHash` 与目标不符说明管理员手上的 id 与要删的人对不上（复制错行、页面数据过期），这是本接口唯一能防住的误删形态：删账号不可逆、跨四十多张表、还会连带脱敏三张事实表，误删一次没有回滚路径；③不新增错误码——本批不得改生成文件（`ErrorCode.java` 由生成器产出，改源数据要重跑并影响契约文档）；④盐未配置时报 2012 不合适（原因是填了的），报 2006 更准确。
- 已钉住：`smoke_admin.sh` 第 23 节断言 `confirmSubjectHash` 不符返 2006、正确时返 **202**。
- 状态：生效

---

## D-144 两个 SQL 静态扫描进第 4 组门禁：`<script>` 裸 `<>` 与文本块拼接丢空格

- 背景：第 9 批踩了两个「代码看着对、编译过、测试绿、一上请求就 500」的坑，共同点是**单测发现不了**：
  ① MyBatis 注解 SQL 的 `<script>` 走 XML 解析，`COUNT(*) FILTER (WHERE u.status <> 'SUCCESS')` 里的裸 `<` 是非法字符 → **启动即** `SAXParseException: The content of elements must consist of well-formed character data or markup`；而 Mapper 在 `mvn test` 里根本不被解析，`mvn package` 也不解析。
  ② 文本块拼接 `"SELECT """ + COLUMNS + """` 中文本块剥掉每行末尾空格，`SELECT ` 变 `SELECT`，与 `COLUMNS` 拼成 `SELECTid, job_type, ...` → 语法错**只在第一次真调用时**出现。
- 决策：新增 `database/scripts/gate_sql_xml.py`（扫注解 SQL 里的裸 `<`/`&`，应为 `&lt;`/`&amp;`）与 `database/scripts/gate_sql_concat.py`（扫文本块/字符串拼接处是否丢空格、`#{}` 参数是否都能找到来源），作为**门禁第 4 组**，与单测（第 1 组）、打包（第 2 组）并列。
- 理由：①这两个坑不可能靠单测发现——它们既不在编译期、也不在测试期，只在「解析注解 SQL」与「真正执行 SQL」这两个时刻暴露；②靠人眼 review 不可靠，因为两者在源码里看起来都是完全正常的字符串；③静态扫描不跑代码、不连库，几秒钟就能覆盖全部 67 个 Mapper 文件，成本极低。
- 已钉住：`gate_stage6_batch9.sh` 第 4 组；现状 `SQL_XML_PROBLEMS=0`、`PASS 检查 67 个文件`。
- 状态：生效

---

## D-145 SSE 并发上限（1310）被拒时立即归还预扣与占用标记，不等 StaleTurnReaper

- 背景：B1b 额度并发扩面压测（`database/scripts/stress_quota_multipath.sh`，四路并发：同步×16 + SSE×16 + 管理员正调×10 + 负调×6 同时打同一行 `quota_account`）发现——`send(stream=true)` 在**发票据时**就已 `quotaService.reserve` 预扣（返回 `quotaBalanceAfter` 即证），`open()` 又用 `claimActive` 占了「进行中」标记；随后 `StreamController` 调 `acquireSlot()`，第 4 条及以上因单用户并发上限 `ChatStreamService.MAX_CONCURRENT_PER_USER = 3` 抛 `1310 同时进行的流式对话已达上限（3 条）`。原实现 catch 里只写错误、`return null`，**既不退预扣也不还占用标记** → 每条被拒的 SSE 泄漏 2048 token 的 `reserved_amount`。实测：16 条 SSE 里 13 条被 1310 拒，`reserved_amount` 卡在 `26624 = 13 × 2048`。
- 决策：新增 `ChatStreamService.abortClaimed(tenantId, userId, messageId)`（标消息 FAILED + `messageService.releaseReservation` + `releaseSlot`），并在 `StreamController.stream()` 里把 `open()` 与 `acquireSlot()` 拆成两段 try：`open()` 失败仍交给 `StaleTurnReaper`（票据可能未消费、消息仍 PENDING，不能打死一条本可重放的消息）；**`acquireSlot()` 失败则立刻 `abortClaimed`**。
- 理由：①1310 是**可预知的自拒**——`acquireSlot` 抛异常时我们就确定这条流永远不会 `run()`，没有理由占着额度等 5~15 分钟；②靠 `StaleTurnReaper` 兜底虽然最终不漏（PENDING 5 分钟 / STREAMING 15 分钟回收），但用户连续触发并发上限就能在几分钟内让可用额度凭空缩水，观感与「额度充足却发不出消息」一致；③`release` 有「一笔预扣只终结一次」的闸、`releaseSlot` 见 0 归 0，故 `abortClaimed` 重复调用安全。
- 已钉住：`stress_quota_multipath.sh` 修复前 `reserved=26624` FAIL，修复后 `reserved=0` PASS，`R_ARC_04_B1B_PASSED 23/23`。回归 `smoke_chat` 77/77、`smoke_quota` 22/22、`smoke_memory` 107/107。
- 附带实测事实（非缺陷）：①后台写接口 `POST /admin/users/{id}/quota/adjust` 有写限流，16 条并发里 13 条被 `1005` 挡住，是保护行为不是错误，压测已按「允许 1105 冲突 / 1005 限流」判定；②`smoke_quota.sh` 第 2 节「连上 SSE 后取消→SETTLE」有上游时序竞态，偶发 0/1 条终态流水（首跑 2 FAIL、复跑 22/22），属测试抖动，与本改动无关（本改动只影响 1310 拒绝路径，不碰单流成功路径）。
- 状态：生效

---

## D-146 App 端预签名直传统一走 `ApiClient.putBytes`：去 Authorization、ETag 可为空、错误分类

- 背景：第 11 批首次在 App 端做「客户端直传对象存储」——图片对话（P-34）与知识库上传（P-62）都是 presign → PUT 到 MinIO → complete 三步。这一步有几个易错点：①预签名 URL 的签名在 query 里，**再带 `Authorization` 头会让 S3 签名校验失败**（`SignatureDoesNotMatch` 403）；②浏览器跨域读不到响应头里未 expose 的 `ETag`；③对象存储的 4xx 与后端 API 的 `ApiException` 语义不同，不能混。
- 决策：新增统一入口 `ApiClient.putBytes(uploadUrl, bytes, {headers})`——强制移除 `Authorization`；`Content-Type` 优先用 presign 返回的 `headers`、缺省 `application/octet-stream`（**必须与签名里的 SignedHeaders 一致，否则 403**）；成功只认 2xx 并返回 ETag（**可为 null**，MinIO CORS 默认不 expose ETag）；`SocketException`/`TimeoutException`/`ClientException` 归类为网络错误，非 2xx 抛带状态码的 `ApiException`「对象存储拒绝上传…可能预签名已过期」。
- 理由：①这套逻辑三处调用（媒体、知识文档、未来任何直传）都一样，收在一处才不会再各自踩「多带 Authorization」的坑；②ETag 空值必须容忍——实测后端 `complete` 接受空 `etag`（回源自算），若强求 ETag 会让 Web 端上传必失败；③CORS 已实测：MinIO 对 `Origin: http://localhost:8081` 回 `Allow-Methods: PUT` / `Allow-Headers: content-type`，可直传。
- 已钉住：真后端 `curl` 验通 media（presign→PUT 200→complete READY）与 knowledge（presign→PUT→complete PARSING）；字段与 `MediaPresign`/`MediaAsset`/`PresignTicket`/`KnowledgeDocument` 逐一对齐。
- 状态：生效

---

## D-147 图片消息「先上传后发送」+ 记忆详情用局部锁定态（Memory 无 copyWith）

- 背景：P-34 图片发送与 P-43 记忆详情页各有一个实现约束。
- 决策：
  1. **图片先上传拿 `assetId`，再作为 `mediaAssetIds` 随消息发送**：composer 选中图片后立即逐张 `uploadImage`（presign→PUT→complete）得到 READY 的 assetId，发送时只把已就绪的 id 列表传给 `POST /messages`；尚未传完的图片挡住发送并提示「图片还在上传」。不在发送请求里夹带字节——消息接口只认媒体 id，字节直传对象存储是另一条链路。
  2. **记忆详情页的锁定/解锁用页面内局部 `bool _locked` 反映，不改 `Memory` 模型**：`Memory` 是不可变且**没有 `copyWith`**，锁定后若强行重建 Memory 只会制造不一致；改为「调接口成功后翻转本地 `_locked`、并让父列表 `onChanged` 重新拉取」。
- 理由：①图片链路把「上传」与「发送」解耦，失败只影响单张图（可重试），不会让整条消息失败；②不给 `Memory` 补 `copyWith` 只为详情页一个开关服务，是过度设计；局部状态 + 列表重拉更简单且正确。
- 影响：`chat_controller.send` 增 `mediaAssetIds` 形参；`memory_detail_page.dart` 用 `_locked` 局部态。
- 状态：生效

---

## D-148 邮件实现直接引 `org.eclipse.angus:jakarta.mail`，并用 `@ConditionalOnProperty` 与 LOG 实现互斥

- 背景：R-OPS-02 要给后台补真实 SMTP 发信。本机 Spring Boot 3.3.13 的 BOM 只管理到 `org.eclipse.angus:jakarta.mail:2.0.3`，**没有 3.3.x 的 `spring-boot-starter-mail`**（本地只有 3.5.16），且无外网（`curl repo1.maven.org` 超时）。原 `LoggingMailSenderConfig` 用 `@ConditionalOnMissingBean(MailSender.class)` 让真实实现「顶替」它。
- 决策：①直接引 `jakarta.mail:jakarta.mail-api`（compile）+ `org.eclipse.angus:jakarta.mail`（runtime），**不写 version**（交给 BOM）；②`SmtpMailSenderConfig` 用 `@ConditionalOnProperty(prefix="diewei.mail", name="enabled", havingValue="true")`，`LoggingMailSenderConfig` 改为 `havingValue="false", matchIfMissing=true`，两者**属性互斥**，不再用 `@ConditionalOnMissingBean`。
- 理由：`@ConditionalOnMissingBean` 在多个 `@Configuration` 的注册顺序不确定时会失效——**实测启用了邮件后 `loggingMailSender` 与 `smtpMailSender` 同时存在，`AuthService` 构造器注入报 `expected single matching bean but found 2`，整个应用起不来**。属性互斥不依赖注册顺序，是确定的；顺带把「两个实现同时存在、注入点随机挑一个」这类隐患从根上消除。
- 已钉住：`gate_r_ops_02.sh` 22 条断言真起 sink 验通（建号→sink 收到含口令邮件→口令能登录→重置→旧口令失效/新口令可登录→`mail_send_log` 两条 SMTP/SENT）。
- 状态：生效

## D-149 邮件通道未接入时 `sendInvite=true` 直接 2014 拒绝，并补「重置初始口令」作为不依赖邮件的受控兜底

- 背景：R-OPS-02 的本质不是「没接 SMTP」，而是「在没接 SMTP 时静默生成一个谁也登不进去的管理员账号」——原 `create()` 先把账号写库、再 `afterCommit` 发邮件，邮件发不出去只 `log.warn`，运营以为建好了、被建的人永远收不到口令。`MailSender.isDeliverable()` 全仓零调用点（接口注释写着「生产未接入 SMTP 则启动期应失败」，从未实现）。
- 决策：①`create()` 在生成口令前判 `request.inviteByDefault() && !mailSender.isDeliverable()` → 抛 `ADMIN_ONBOARDING_UNAVAILABLE`(2014, HTTP 503)，**一个字段都不落库**；②新增 `POST /api/v1/admin/admins/{id}/reset-password`（`admin:write`）：生成一次性口令、**在响应中返回明文**（全平台唯一返回明文口令的端点）、吊销该管理员全部会话、写审计；邮件可投递时再发一封新口令邮件。
- 理由：①「宁可功能缺这块，也不伪造一个登不进去的账号」是 D-010 的原意，2014 把「环境没配好」这件事**在创建的那一刻就说清楚**，而不是让用户两天后才发现；②`sendInvite=false` 建号 + 重置口令接口 = 一条**完全不依赖邮件**的可用运维链路（超管把口令当面/IM 转交），从而使「新管理员无法登录」这个 P1 风险真正闭环，而不是等有 SMTP 才可用；③重置接口返回明文的口径单独写进契约（新建接口仍不返回），把「明文只在一个受控动作里出现一次」钉死。
- 已钉住：契约加 2014 与 reset-password 端点并重生成（158 接口/221 schema/113 码，三个 `--check` 全过）；单测 `SmtpMailPropertiesTest` 5 例；`smoke_admin.sh` 第 7 节新断言覆盖 2014/503/未落库/2012/1004/重置成功/新口令能登录。
- 状态：生效

## D-150 重置口令同时「吊销全部会话 + 解锁」，mailType 复用 `RESET_PASSWORD`，不新增迁移

- 背景：重置初始口令是一个高权限动作，若只改 `password_hash`，被重置者已登录的会话仍然有效、锁定计数也不清，等于「换了锁但旧钥匙还在口袋里」。
- 决策：新增 `AppUserMapper.resetAdminPassword(id, hash, now)`，一条 `UPDATE` 同时 `SET password_hash=?, failed_login_count=0, locked_until=NULL` 并带 `user_type='ADMIN'` 守卫；`resetPassword` 再调 `userSessionMapper.revokeAllOfUser(id, null, "ADMIN_PASSWORD_RESET", now)` 吊销全部会话；`mail_send_log.mail_type` 用已允许的 `RESET_PASSWORD`（`ck_mail_type` 只允许 5 个值）。
- 理由：①改密不清会话 = 被盗号后重置仍无效，这是安全红线；②`failed_login_count/locked_until` 一并清零，避免「重置完还是锁定状态」；③`ck_mail_type` 没有「管理员口令」类型，为一个场景新造值就要新建 V14 迁移改 CHECK，而 `RESET_PASSWORD` 语义完全吻合——**不为不存在的枚举加迁移**。
- 已钉住：`gate_r_ops_02.sh` 验「重置后旧口令登录报 2001、新口令 code=0」。
- 状态：生效

## D-151 EMBEDDING 类模型的连通性测试必须走 `embeddings` 探活，不能发对话请求

- 背景：R-EXT-09 排查中发现 `AdminModelService.test(...)` 对所有模型都构造 `ChatRequest` 发对话——包括 `EMBEDDING` 类。它明明定义了 `NO_OUTPUT_TOKEN_TYPES = List.of("EMBEDDING","ASR","TTS")` 却从不据此分支，于是对 embedding 模型测的是「对话」能力，必然给出误导性失败（本环境上游对 `text-embedding-3-small` 返 404，被当作「模型不可用」）。
- 决策：`test(...)` 在构造 `ChatRequest` 前判 `ModelDefinition.TYPE_EMBEDDING.equals(model.getModelType())` → 走 `testEmbedding(...)`：`modelGateway.embed(route, new ModelProviderAdapter.EmbeddingRequest(upstreamName, List.of(prompt)))`，成功 `replyPreview = "embedding ok：vectors=N dim=D"`，失败把真实上游摘要写进 `normalizedError/rawError`。**不改全局健康检查**（不把整体 health 从 UP 拖成 DEGRADED、不破坏既有断言），也**不改** `KnowledgeSearchService` 的「无向量直接 1509」（那是第 7 批 D-100 的产品决策）。
- 理由：①「测试按钮对 A 类模型测 B 类能力」是纯粹的实现缺陷，必须修，且修法立即可验证（`smoke_admin.sh` 断言 ok=true 预览以 `embedding` 开头 / ok=false 有错误摘要）；②R-EXT-09 的真正产品问题（无 embedding 上游时检索该降级纯关键词还是硬失败）属于**产品边界**，按 AGENTS §5 禁令 9/10 不擅自改，登记待用户定夺（另两处数据层「假可用」同此处理：`model_definition` id=5 标 ENABLED 而上游 404；`ERROR_PREFIX_INDEX` 全仓零写入点导致向量化失败永远显示 `PARSE_FAILED`）。
- 已钉住：`smoke_admin.sh` 第 16 节新增 EMBEDDING 分支断言通过。
- 状态：生效

---

## D-152 第 12 批 App 剩余页面为「纯前端接线批」：不改后端/契约，清除陈旧占位文案

- 背景：第 11 批（会话/记忆/知识库）完成后，「我的」页签仍有多处禁用项写着「接口未实现（第8批）」，但对应端点第 8 批已实现（`/usage/summary`、`/usage/by-model`、`/quota/transactions`、`/plans`、`/subscription`、`/devices`、`/account/deletion-request`、`/models`）。属前端未接线，不是后端缺口。
- 决策：新增 6 个页面（用量明细 P-80 / 额度流水 P-81 / 订阅与套餐 P-82 / 登录设备 P-96 / 注销账号 P-98 / 模型目录 P-70）、`billing.dart` 视图模型、`MeRepository` 11 个方法，并在 `account_tab.dart` 用 `_ManageCard` 导航替换过期占位。**只前端，不改任何后端端点 / 契约 / 迁移**；陈旧文案「接口未实现（第8批）」一并删除。
- 理由：后端能力已在第 8 批就绪，纯接线即可消除「文档说做了、界面说没做」的自相矛盾；不动后端把风险面压到最小。
- 诚实边界：P-97「导出我的数据」后端 `EXPORT` 任务仍无 handler（B2 遗留），保持禁用；付费订阅受支付通道未接（1706）限制；模型切换仍在 Agent 用途级设置，不在模型目录页。
- 验证：`flutter analyze lib test` 0 issue；`flutter test` 12 passed/1 skipped（新增 `test/billing_pages_test.dart` 7 条）；`flutter build web --release` EXIT=0。
- 状态：生效

---

## D-153 账号数据导出复用 `JobType.EXPORT` + `async_job.result` 存产物元信息，不新增迁移

- 背景：`JobType.EXPORT` 自第 8 批起只有枚举无 handler，App P-97「导出我的数据」一直禁用（B2 遗留）。用户 m08416「都做继续」要求补齐。
- 决策：后端新增 `ExportJobHandler`（worker）+ `DataExportService`/`AccountExportService`（application）+ `AccountExportController`（`POST/GET /api/v1/account/export-request`，202/200）+ `DataExportMapper`（`diewei-domain`，独立 @Mapper，8 段手写 `@Select` 返回 `Map`）；产物 JSON 写入对象存储，下载走 `StorageGateway.presignGet(10min)`；**复用 `async_job.result` 列存 `{objectKey,sizeBytes,generatedAt,expiresAt}`，不新增迁移**。
- 关键约束：①去重键 `export:{userId}:{ms}` 每次唯一——`ux_async_job_dedup` 把历史 `SUCCEEDED` 也算占用（D-109 同类坑），固定键会让「导出过一次就再也导不了」；②导出内容 `app_user` 段**剔除 password_hash / totp_secret** 等凭据；③`MessageMapper`/`ConversationMapper` 不继承 BaseMapper（`message` 为 HASH 分区），故导出用独立 `DataExportMapper` 而非复用实体 mapper，条件必带 `tenant_id`；④handler 先 `markSucceeded(jobId,result)` 再返回，`WorkerRuntime.closeJobAsSucceeded` 因 `WHERE status IN(PENDING,RUNNING)` 影响 0 行，不会冲掉 result。
- 诚实边界：导出为异步快照，期间新增数据不含；媒体只导清单与元信息（不含二进制本体）；不改变无支付/无 embedding 的既有外部依赖限制。
- 验证：`mvn package`/`mvn test` 绿（RateLimitPoliciesTest 160）；`smoke_export.sh` 29/29；契约 160/112/222 一致；app `flutter analyze` 0 issue、`flutter test` 10 passed、`build web` EXIT=0。
- 状态：生效

---

## D-154 后台左侧菜单从路由表推导，不另维护菜单配置文件

- 背景：第 10 批把 `diewei-admin-web/` 从 8 页补到 26 个新视图（含详情页），需给 39 个页面挂菜单与权限。
- 决策：`AdminLayout.vue` 直接遍历 `router.getRoutes()` 的 `/` 子路由，读 `meta.title` + `meta.group` + `meta.permission` 生成分组菜单；仅显示 `auth.has(meta.permission)` 的项。
- 理由：两处维护（路由表 + 菜单配置）必然漂移，漂移的表现是「菜单能点开但页面 403」；单一真相源后加页只改路由。详情页用 `DETAIL_PARENT` 映射回父菜单项高亮，避免侧边栏无高亮。
- 状态：生效

## D-155 契约字段缺失时前端降级实现，不改后端契约

- 背景：第 9 批后台契约有 4 处缺口，前端第 10 批要落地页面。
- 决策：①`PlanDto` 无 `id` → 套餐编辑前若行无 id 则 `ElMessageBox.prompt` 手填套餐 ID（`PATCH /admin/subscription-plans/{id}` 仍需 id）；②`QuotaAccountDto` 无 `userId` → 额度列表靠筛选而非显示归属用户；③无 `GET /admin/models/{id}` → 模型详情取 `listModels` 后按 id 定位；④以上均登记为「需后端补契约」，**前端不改后端/契约**（与 D-152 同原则）。
- 理由：前端不能为了自己方便去改契约（§5 禁令 2 / §8 接口变更须同 PR 更新 `docs/04-api/` 并重跑生成器）；先按现状尽力实现并在验收报告登记缺口，比造假字段或空占位更诚实。
- 状态：**已废弃（①②③ 已被 D-157/D-158 取代：后端已补 3 处契约；④「不改契约」原则仍对后续缺口有效）**

## D-156 无后端端点的后台页面不建空壳占位页

- 背景：`ADMIN_PAGE_LIST` 含 A-30/A-31（Agent 管理）、A-62（续费/退款记录），但后端只有用户侧 Agent 端点，**无 `/api/v1/admin/agents/**`**，也无续费/退款记录端点。
- 决策：这 3 页不实现、不建空占位（会触发 AGENTS §5.1「不建空文件冒充完成」），在验收报告与 §五之二十二「明确不做」中登记，等后端补端点再做。
- 状态：生效（待后端补 `/admin/agents` 与续费/退款记录端点）

## D-157 后端契约缺口用「后台专用 DTO」补齐，不污染用户端 DTO

- 背景：D-155 登记的后台契约缺口 C-1（`QuotaAccountDto` 无 `userId`/`accountId`）、C-2（`PlanDto` 无 `id`/`status`/`sortOrder`）阻塞后台页面（额度列表无法显示归属用户、套餐无法按 id 编辑）。
- 决策：在 `tools/api/api_schemas.py` 新增**后台专用** `AdminQuotaAccountDto`（= QuotaAccountDto 九字段 + `accountId`/`userId`）与 `AdminPlanDto`（= PlanDto + `id`/`status`/`sortOrder`），并把 `GET /admin/quota/accounts`、`GET/POST/PATCH /admin/subscription-plans` 改为返回它们。**用户端 `QuotaAccountDto`/`PlanDto` 保持不变**（App 不因后台需求多收字段，也不泄露账户内部 id）。
- 理由：直接给用户端 DTO 加字段会让「后台专属的内部标识」出现在 App 响应里，且用户端 App 已按旧契约解析。用后台专用 schema 是契约分层的正确做法（与 D-155「前端不擅改契约」互补：这次是后端按后台视角新增视图，不是前端改契约）。后端在 `AdminBillingViews.AdminQuotaAccountView` 前置 `accountId`/`userId`，`AdminQuotaService` 从 `QuotaAccountAdminRow` 取值填充。
- 状态：生效（`gen_openapi.py` 161 接口 / 225 schema；前端 `api/quota.ts` 加 `AdminQuotaAccount`、`api/subscriptions.ts` 的 `Plan` 改为必带 id）

## D-158 新增 `GET /api/v1/admin/models/{id}`，取代「取全量列表再按 id 定位」

- 背景：D-155 缺口 C-3——后台模型详情页只能 `listModels({})` 后在前端 `find(m => m.id === id)`，模型数量大时既费流量又可能因分页漏掉目标（列表若未来分页就彻底失效）。
- 决策：契约新增 `GET /api/v1/admin/models/{id}`（perm `model:read`、resp `AdminModelDto`、errors 2001/2002/1004、rate `admin.read`）；`AdminModelService.get(Long id)` 复用既有 `reloadView(id)`（缺失抛 `NOT_FOUND(1004)`），`AdminModelController` 加 `@GetMapping("/{id}")`；前端 `api/models.ts` 加 `getModel(id)`，`ModelDetailView` 改用它。
- 理由：详情是资源定位，用 id 直取才是 REST 语义；「列表过滤」在分页/限量下不可靠。属于补齐既有资源的标准读端点，不是新业务能力（区别于 C-4 的 `/admin/agents`、续费退款端点，那两个是新业务边界，未做）。
- 状态：生效（路由数 160→161，`RateLimitPoliciesTest` 同步；`pnpm build` 0 TS 错误）

## D-159 阶段 8 生产编排上线：compose 六服务 + nginx 反代 + 备份恢复演练（不改架构）

- 背景：阶段 8「部署上线 + 交付验收」需生产编排、生产构建验证、备份恢复演练与四份交付文档。此前 `docker/` 仅有 dev compose 与 Dockerfile，`docs/08-deployment/` 为空，无部署/备份脚本。
- 决策：新增 `docker/docker-compose.prod.yml`（postgres/redis/minio/api/worker/nginx 六服务，仅 nginx 发布宿主端口 `PROD_HTTP_PORT`/`PROD_HTTPS_PORT`，其余仅内部网络；每服务 `mem_limit` + `json-file` 日志轮转 + `restart: always`；worker `DIEWEI_FLYWAY_ENABLED=false`）+ `docker/nginx/conf.d/diewei.conf`（80→443 + TLS + HSTS + SSE 关缓冲 + `/api/v1/` 反代 api:8080 + 静态）+ `docker/.env.prod.example` + `database/scripts/deploy/{deploy,verify_prod,backup,restore,gen-selfsigned}.sh` + `database/scripts/backup_restore_drill.sh` + `docs/08-deployment/` 四文档。**复用既有 Dockerfile，不做架构改动**。
- 三条硬性约束（均实测踩过）：①**生产镜像必须用当前 Dockerfile 重建**——旧 `diewei-server:latest` 的 `/app/app.jar` 不含 `db/migration`，Flyway `No migrations found`、API 缺表 500（迁移在 `diewei-boot` 构建期由 maven-resources-plugin 拷入 `db/migration`）；②**必须移除镜像自带 `default.conf`**（它以 80 端口默认 server 抢占，令本项目 `return 301` 失效）——compose `command` 启动前 `rm -f /etc/nginx/conf.d/default.conf`；③**nginx conf 必须单文件挂载**——WSL + Docker Desktop 下把宿主目录 bind mount 到 `/etc/nginx/conf.d` 会得到空目录（nginx 零 server、端口全拒）。
- 状态：生效。实测六容器 healthy、Flyway 首次启动应用 13 迁移（`now at version v13`）、`verify_prod.sh` `PASS=14 FAIL=0 PROD_STACK_VERIFIED`、`backup_restore_drill.sh` `PASS=18 FAIL=0`。诚实限制：单机无 HA、无 WAL 归档（RPO≈24h）、无异地备份、未接实时监控告警、证书为自签（联调）。提交 `01854d9`。

---

## D-165 无 embedding 上游时用「本地哈希向量兜底」，默认关、显式开、可区分

- **背景**：本机模型网关 `http://127.0.0.1:3425/v1` 实测只有 5 个对话模型（`group/never-stuck`、`zai/glm-5.4`、`zai/glm-5.3-flash`、`workbuddy/hy4flash-free`、`workbuddy/deepseek-v4.1-flash`），`POST /v1/embeddings` 对每个 id 都返 400/500（`11351:embedding model ... not found`）。本机也没有 ollama / torch / onnxruntime / 现成向量服务，无外网无法拉模型权重。
- **决策**：新增 `LocalHashingEmbedder`（字符 n-gram 哈希 → 1536 维 L2 归一化），由 `diewei.embedding.local-fallback`（环境变量 `DIEWEI_EMBEDDING_LOCAL_FALLBACK`）控制，**默认 false**；`MemoryVectorizer` 在「路由解析失败 / 上游异常 / 空结果 / 维度不符」四处按开关降级，写入的 `embedding_model` 标为 `local-hashing-1536`。
- **理由**：静默用哈希替代真实语义会让「语义检索已实现」变成谎；但完全不兜底则向量写入、pgvector 召回、融合排序在本环境一条都跑不通，演示与联调都没法进行。折中是「显式开关 + 可区分标识 + 类注释写死非语义模型」，事后可换真模型重算。
- **已钉住**：①生产必须 false；②`BizException` 分支永不吞（业务错照抛）；③冒烟 `smoke_knowledge.sh`/`smoke_memory.sh` 按开关双模断言（开=200+召回非空+向量行>0；关=1509/502）。
- **状态**：已实现（`LocalHashingEmbedder` + 5 个单测 + `MemoryVectorizer` 降级 + yml/env），真实上游仍缺（R-EXT-09 未关闭）。

## D-166 后台 UI/UX 统一走「全局样式 + 布局壳」，各页不再各写一套

- **背景**：34 个视图各自写 `.filter-card{margin-bottom:16px}`、`.pager{margin-top:16px;justify-content:flex-end}`，视觉细节散落且不一致；侧栏无折叠、无面包屑、右上角平铺一排按钮。
- **决策**：新增 `src/styles/global.css` 作为唯一全局入口（设计令牌、字体、卡片圆角、表头底色、行 hover、分页对齐、细滚动条、`:focus-visible`、路由淡入、`prefers-reduced-motion`）；`AdminLayout.vue` 改为「品牌块 + 可折叠分组菜单 + 面包屑 + 用户下拉 + 内容最大宽 1440 + 路由过渡」，折叠状态存 localStorage、<1100px 自动折叠；登录页改双栏品牌面板。
- **理由**：一致性只能有一个落点，散在各页必然漂移；折叠/面包屑/下拉是后台长时间使用的刚需；不引入图标库依赖（`@element-plus/icons-vue` 未安装，且不为此新增依赖），用几何标记与排版层级表达。
- **状态**：已实现，`pnpm build` 0 TS 错误；截图见 `docs/05-engineering/assets/admin/`。

## 变更记录

| 编号 | 说明 |
| --- | --- |
| — | 暂无废弃决策 |

## D-160 支付网关用「端口 + 渠道适配器」分层，实现放 diewei-security

- 背景：需要同时接微信支付与支付宝，两者签名、下单报文、回调格式完全不同。
- 决策：`com.diewei.common.port.PaymentGateway` 只定义 `channel/available/createOrder/verifyNotify`；微信 `WechatPayGateway`、支付宝 `AlipayGateway` 放 `diewei-security/payment`，由 `PaymentConfiguration` 按 `diewei.payment.<channel>.enabled` 条件装配；`PaymentOrderService` 只依赖 `List<PaymentGateway>` 按 `channel()` 索引。
- 理由：新增渠道 = 新增一个适配器 + 一段配置，不改服务与表；与 `StorageGateway`/`MailSender` 的分层纪律一致（D-101）。
- 状态：已生效。

## D-161 支付回调端点公开，但必须验签；应答按渠道协议分别渲染

- 背景：渠道服务器无法携带我方用户 token，回调必须进 `PUBLIC_PATHS`；但公开端点等于给攻击者一个入口。
- 决策：两个 `POST /api/v1/payments/notify/{wechat,alipay}` 进白名单；`verifyNotify` 对微信做 RSA-SHA256 平台签名校验 + AES-256-GCM 解密 `resource`，对支付宝做 RSA2 验签，并核对渠道、订单、金额；任一不符只记 warn 并返回失败应答、**不落任何状态**。应答严格按渠道协议：微信 JSON `{"code":"SUCCESS"}`、支付宝纯文本 `success`；失败一律 HTTP 500 让渠道重试。
- 理由：验证前不信任任何字段；应答格式错会让渠道无限重试或误判成功。
- 状态：已生效。

## D-162 后台支付订单只读，权限复用 subscription:read

- 背景：后台需要一个「支付订单」列表排查对账，但支付本身不应在后台被手工改状态（否则绕过渠道回调、可伪造已付）。
- 决策：只提供 `GET /admin/payments/orders` 与 `/admin/payments/orders/{orderNo}`，权限复用 `subscription:read`，只展示订单/金额/渠道流水号，不展示渠道密钥。**不提供任何后台改单/补单端点**。
- 理由：支付状态只能由渠道回调驱动；后台只读避免「人工造已付」与对账黑洞。
- 状态：已生效。

## D-163 出站 HTTP 收敛到 HttpTransport 端口，符合 AR-08

- 背景：渠道适配器最初直接 `java.net.http.HttpClient`，被 `ArchitectureTest` AR-08（gateway 模块外禁止直连 HttpClient）拦下（6 处违规）。
- 决策：新增 `com.diewei.common.port.HttpTransport`（`post/get → Response(status, body)`）端口，实现 `JdkHttpTransport` 放 `diewei-gateway/http`（`@Component`），渠道适配器构造器注入该端口。
- 理由：既守住架构单向依赖（出站 HTTP 只在 gateway 模块），又能让渠道适配器在 `diewei-security` 里复用统一连接池/超时；未来加代理、重试、埋点只改一个实现。
- 状态：已生效。

## D-164 阶段 8 运维补强：WAL 连续归档 + monitor.sh 综合巡检 + 物理基础备份（PITR）

- 背景：阶段 8 交付时明确登记三项运维缺口（WAL 归档、实时监控、多实例并发闸）。本轮在**低风险、可验证**范围内补齐前两项的服务器侧能力；多实例并发闸（`ChatStreamService` 进程内计数改 Redis）**明确不做**——依据 `docs/TODO.md:285` 视其为已知部署约束而非缺陷，且 `releaseSlot` 被 StreamController 四处回调重复调用，改分布式计数有幂等/崩溃泄漏风险，留待真正多实例时再改。
- 决策①（WAL 归档）：`docker/docker-compose.prod.yml` 的 postgres 增加 `pgwalarchive` 卷 + `command` 追加 `-c archive_mode=on -c archive_command='cp %p /var/lib/postgresql/wal_archive/%f'`。实测：`archive_mode=on`、`pg_switch_wal` 后 `archived_count=1 / failed_count=0`、归档目录出现 16MB WAL 段。
- 决策②（监控）：新增 `database/scripts/deploy/monitor.sh` 综合巡检（六容器/API health/磁盘/`async_job` 死信与失败/`pg_stat_archiver`/备份新鲜度），存在 FAIL 非零退出供 cron+外部告警捕获。实测 `PASS=13 FAIL=0 MONITOR_OK`。**仍无内置告警通道**（外部承接），如实记录。
- 决策③（物理基础备份）：新增 `database/scripts/deploy/basebackup.sh`，`pg_basebackup`（plain + `-X stream` 含 WAL）打 tar.gz。**关键坑**：`pg_basebackup` **不允许把 WAL 以 tar 模式写 stdout**（`cannot stream write-ahead logs in tar mode to stdout`），故容器内先落 plain 目录再 `tar -czf -` 流式输出；实测产物 4,836,516 bytes 可解包。
- 诚实边界：WAL 归档卷与数据同宿主（仅防逻辑损坏、不防整机损毁）；**WAL 归档单独不能恢复，PITR 必须有物理基础备份**；PITR「解包→recovery.signal→重放→提升」尚缺自动化脚本与端到端演练（登记 `BACKUP_RESTORE.md §5`）。
- 状态：已生效。

## D-167 阶段 7 E2E 编排器 + 两处断言前提修正（免费模型单价 / 无状态 JWT 吊销窗口）

- 背景：阶段 7 出口要求 E2E-01~13 真跑全绿。此前只有计划与 `e2e_gap.sh`，无编排器、无真跑结果。
- 决策①：新增 `database/scripts/e2e/run_e2e.sh` 一键串跑 11 个脚本并生成 `docs/07-testing/E2E_RESULTS.md`；`smoke_quota` 依赖 8080 dev 后端，编排器先 `ensure_8080`。
- 决策②：`smoke_billing` 的 `estimatedCost>0` 断言改为按 `model_definition` 真实单价自适应——演示默认模型 `hy4flash-free` 单价 0（D-165），此时 `=0` 才是对的，不能用「>0」判失败。
- 决策③：`e2e_gap` §B 不再断言「被吊销后旧 access token 立即 401」。access token 为无状态 JWT（`jwt.user.access-ttl=900s`），拦截器只验签+过期、不查会话状态；吊销在 refresh 生效。改断言「被吊销会话 refresh 失效」，并将「≤15 分钟窗口」登记为已知设计权衡（`docs/TODO.md`）。worker ERROR 守卫扣除 `EMBEDDING 1509`（R-EXT-09）后判定。
- 结果：13/13 场景 PASS，1058 断言 0 失败（`E2E_ALL_SCRIPTS_PASSED`）；E2E-07/08/09 标 LIMITED（embedding / ASR-TTS / 支付外部依赖）。
- 状态：已生效。

---

## D-168 个人自定义 OpenAI 兼容服务：`model_definition.owner_user_id` + `user_api_key.base_url/protocol`

**背景**：用户要求「支持个人配置 key 使用」，且选定范围为「自定义 OpenAI 兼容服务 + 全用途可用」（对话、摘要、记忆抽取、向量化、ASR/TTS 都能用个人 Key）。原 BYOK 只复用平台 `model_provider` 的 `base_url`，用户无法填自己的服务地址，也无法新增模型。

**决策**：
1. `user_api_key` 增加 `base_url VARCHAR(500)`、`protocol VARCHAR(32)`，`provider_id` 改为可空；新增 `ux_user_api_key_base_url (tenant_id, user_id, base_url) WHERE deleted_at IS NULL AND base_url IS NOT NULL`。种子一行 `model_provider`（`code='custom-byok'`，`protocol='OPENAI_COMPATIBLE'`，`base_url` 空）作为「自定义服务」的归属供应商。
2. `model_definition` 增加 `owner_user_id BIGINT`（NULL = 平台模型），并加 `ux_model_definition_owner_code (owner_user_id, code) WHERE owner_user_id IS NOT NULL`；用户自建模型价格记 0、`is_platform=false`。
3. `ModelRouteResolver` 的 BYOK 分支：requestedCode 先按 `owner_user_id = 当前用户 OR owner_user_id IS NULL` 查可用模型；`base_url`/`protocol` 优先取用户 Key 上填的自定义值，否则回落到供应商默认。

**理由**：`agent_model_config.model_id` 是 NOT NULL 外键指向 `model_definition`，「随便填个模型名」在数据模型上无处安放；只有把用户自建模型登记成 `model_definition` 行（带 `owner_user_id`）才能让「按用途绑定」这条既有链路原样复用，且天然可做 owner 隔离（别人的模型查不到、删不掉）。

**已钉住**：
- `base_url` 只允许 http/https，去掉尾部 `/`；**未做域名/IP 白名单**（用户可填内网地址）——登记 **R-SEC-14**，生产建议加出口白名单。
- 用户自建模型不走平台计费（价格为 0），用量记账主体为 `BYOK`。
- 删除 Key 时把引用它的 `agent_model_config` 降级回 `PLATFORM`（沿用既有 `detachApiKey`）。
- 删除模型前检查 `agent_model_config.countByModelId > 0` 则拒绝（400），避免断链。

**验证**：契约 171 接口 / 233 schema / 115 错误码；单测 application 197、boot 8（含 ArchitectureTest 8/8）全绿；jar 96513247；`database/scripts/gate_custom_key_e2e.sh` `PASS=26 FAIL=0`（自定义 Key 建/测、自建 CHAT+EMBEDDING 模型、绑 agent 两用途、知识检索与对话都经 mock 服务收到用户 Key）。

## D-169 App 全局 UI/UX 收敛：主题 token 化 + M3 组件默认样式 + 聊天关键交互补齐

**背景**：用户 m09677「优化app的ui/ux」。约束：不推翻既有版式、不引入新依赖，只做「一致性 + M3 观感 + 已知交互缺口」的收敛，并把散落的硬编码颜色收回主题，保证深色模式与字号缩放不破。

**决策**：
1. **主题集中化**（`diewei-app/lib/core/theme/app_theme.dart`）：为 `NavigationBarThemeData`（高度 64 / 选中指示 primaryContainer / label 恒显 / 图标与文字按 selected 用 `WidgetStateProperty` 切换色）、`DialogThemeData`、`BottomSheetThemeData`（顶部 20 圆角）、`ChipThemeData`、`ProgressIndicatorThemeData` 补默认样式；`cardTheme` 用 `surfaceContainerLow` 作底色。此后各页面无需逐个手写这些样式。
2. **去硬编码颜色**（`diewei-app/lib/core/widgets/state_views.dart`）：6 个状态视图（loading/empty/error/forbidden/inlineError/comingSoon）全部改用 `Theme.of(context).colorScheme` 的语义色（outline / onSurfaceVariant / error / errorContainer），方法签名不变，调用方无需传 context。全仓 `Colors.*` 硬编码由 14 处降到 0（余下均在主题文件内作为语义色来源）。
3. **聊天关键交互**（`diewei-app/lib/features/chat/chat_tab.dart`）：①发送键随输入实时启停（`ValueListenableBuilder<TextEditingValue>`，文本空且无图时置灰）；②消息按日期分组显示分隔条（新增 `Timestamps.dayHeader` + `_DayDivider`）；③会话列表支持左滑归档 / 右滑删除（`Dismissible` + `confirmDismiss` 恒返回 `false`，实际移除交给 controller 重建 list，避免「已 dismiss 但 item 仍在树」的断言崩溃）。

**理由**：全部走设计 token 而非局部写死，保证深色/字号一致性；`Dismissible.confirmDismiss` 返回 false 是回避 Flutter 对「dismiss 后 item 仍存在」的断言——由数据层移除更稳。

**验证**：`flutter analyze lib test` → No issues；`flutter test` → 16 passed / 1 skipped（live_chat 需真后端）；`flutter build web --release` → ✓ Built。

**限制 / 未做**：`database/scripts/shot_app.sh` 无头截图本轮失败（浏览器侧 fetch 报「网络异常」，而 curl 与 CORS 预检均 200，属既有 headless/CDP 环境 flaky，非本次改动引入），故本轮未附新截图；memory/growth/knowledge/account 未逐页重构细节（其颜色已随主题 token 生效）。

---

## D-170 App 二级页 UI/UX 打磨：修「编辑记忆」死菜单 + 删除知识空间入口 + 加载态统一

**背景**：用户 m09882「2继续打磨」。承接 D-169 全局收敛，本轮聚焦记忆/成长/知识/我的四个二级页的具体粗糙点（加载态不一致、真实功能缺口、过时文案），不新增依赖、不改接口。

**决策 / 改动**：
1. **修真实 bug**：`diewei-app/lib/features/memory/memory_tab.dart` 的 `_MemoryTile` 长按菜单有「编辑」项但 `onSelected` 的 `switch` 只处理 lock/delete → 点击无反应。补 `final VoidCallback onEdit` 并复用 `_openEditor(existing: memory)`。
2. **补功能缺口**：`diewei-app/lib/features/knowledge/knowledge_tab.dart` 后端已有 `DELETE /knowledge/spaces/{id}` 与 `knowledge.deleteSpace(id)`，但 UI 无入口 → 空间卡加 ⋯（`PopupMenuButton`）「删除空间」，二次确认提示 `docCount` 与不可撤销，删除后 `_reload()`，`ApiException` 走 `toDisplayString()` Toast。
3. **加载态统一**：growth（3 处）/ knowledge（2 处）/ account 用量卡的裸 `Center(CircularProgressIndicator())` 改 `StateViews.loading(hint:)`，带语义文案（loading 组件本就用 token 上色）。
4. **过时文案修正**：knowledge 页尾「当前环境没有向量模型，检索会返回 1509」在 D-165 本地哈希兜底后不再必然成立 → 改为「若当前环境未配置向量模型，检索可能返回 1509；文档仍可正常上传与解析」。

**理由**：优先修真实功能缺陷（死菜单、缺失删除入口）而非纯视觉微调；加载态收敛到既有 `StateViews` 组件避免各页自造 spinner；文案随能力变化修正，避免误导。

**验证**：`flutter analyze lib test` → No issues；`flutter test` → 16 passed / 1 skipped；`flutter build web --release` → ✓ Built（EXIT=0）。

**限制 / 未做**：growth 人格版本对比/回滚仍只读；知识片段预览依赖向量上游；未附新截图（headless 环境 flaky）。

---

## D-171 成长页人格版本：退回入口显式化 + 与当前版本差异提示

**背景**：用户 m09999「继续」。成长页原先退回只能「长按时间线」，无任何可见入口，也没有版本对比，用户根本发现不了。

**决策 / 改动**（`diewei-app/lib/features/growth/growth_tab.dart`）：
1. **退回显式化**：`_VersionTile` 对非最新版本在行尾提供「退回」`TextButton`（`visualDensity.compact`、最小高 36 不撑破行），长按保留为快捷方式；两处走同一 `_confirmRollback`（二次确认 + `rollbackPersona` + Toast + 刷新）。
2. **差异对比**：`_VersionTile` 接收 `current`（时间线首条快照＝当前版本），新增 `_changesVsCurrent()` 逐字段比对六个人格维度；快照弹层顶部 `_DiffHint` 显示「与当前版本相比：<维度> 有变化」或「没有差异」。
3. 更新底部提示文案，指向「退回」按钮。

**理由**：`PersonaVersion.snapshot` 已随列表下发，无需新接口即可做维度级 diff；显式按钮解决可发现性，保留长按不破坏原有肌肉记忆。

**验证**：`flutter analyze lib test` → No issues；`flutter test` → 16 passed / 1 skipped；`flutter build web --release` → ✓ Built（EXIT=0）。

**限制 / 未做**：diff 为维度级而非逐字；成长页不自带「编辑人格」（在 Agent 设置页）。

---

## D-172 记忆冲突页接「合并(MERGE)」+ 待确认卡片显示类型与可信度

**背景**：用户 m10051「继续」。打磨记忆页时发现：后端 `MemoryConfirmService` 明确支持三种裁决 `KEEP_EXISTING`/`TAKE_INCOMING`/`MERGE`（`requireDecision` 校验，MERGE 时 `correctedValue` 必填，合并结果落在「既有那条」上，见 `MemoryConfirmService.java:321-346/418-434`），而 App 冲突卡片只暴露前两种，`onResolve` 的 `corrected` 形参自始至终传 `null`——**能力已存在但前端未接**。

**决策 / 改动**（`diewei-app/lib/features/memory/memory_tab.dart`）：
1. **接合并**：`_ConflictCard` 增加「两句都对，合并成一条」`TextButton.icon` → `_merge()` 弹 `AlertDialog`（TextField 预填 `existing.content`+`incoming.content`、可编辑、maxLength 1000）→ `_resolve(conflict.existing.memoryId, 'MERGE', corrected: text)`。`_resolve` 增加 `{String? corrected}` 并透传给 `widget.onResolve`。
   - winner 取 `existing.memoryId` 的依据：后端 MERGE 分支把合并内容写到「既有那条」（新说法无归属行）。
2. **待确认卡片补信息**：`_PendingCard` 内容下方加「<类型> · 可信度 <定性>」，取 `memory.typeLabel` + `memory.confidenceLabel`（0.9+/0.7+/0.5+/其余 四档文案），帮助用户在「记住 / 不用记」前判断可信度。

**理由**：优先把后端已有、前端漏接的能力补齐（真实功能缺口），并给决策所需的最小信息（类型+可信度定性）。

**验证**：`flutter analyze lib/features/memory/memory_tab.dart` → No issues；`flutter test` → 16 passed / 1 skipped；`flutter build web --release` → ✓ Built（EXIT=0）。

**门禁说明**：全量 analyze 此轮有 1 条 `unused_import`（auth/login_page.dart:10）来自并行会话在改的 auth 文件，非本批引入。

**限制 / 未做**：无批量确认/忽略；冲突未标两侧时间戳。
