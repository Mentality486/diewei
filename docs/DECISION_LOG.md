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

## 变更记录

| 编号 | 说明 |
| --- | --- |
| — | 暂无废弃决策 |
