# DIEWEI 技术选型与版本决策

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-ARCH-006 |
| 版本 | v1.0 |
| 状态 | 阶段 2 交付物 · 待用户审核 |
| 上游 | [PRD.md](../01-product/PRD.md) §5.1、[AGENTS.md](../../AGENTS.md) §2 |
| 验证方式 | 本文所有"实测"数据来自本机 `java -version` / `mvn -v` / `node -v` / `docker version` 等命令的真实输出 |

---

## 1. 环境实测结果（2026-12-03）

| 组件 | 实测输出 | 可用 | 备注 |
| --- | --- | --- | --- |
| OS | `Ubuntu 24.04.4 LTS` | ✅ | WSL2 |
| CPU / 内存 / 磁盘 | 20 核 / 15G（可用 13G）/ 1007G（可用 922G） | ✅ | 单机足够 V1 |
| JDK | `openjdk version "21.0.13.1" 2026-11-17`，`OpenJDK 64-Bit Server VM` | ✅ | 满足 C10 |
| Maven | `Apache Maven 3.9.9`，`Maven home: /opt/apache-maven-3.9.9` | ✅ | 支持 Java 21 release |
| Node.js | `v22.22.0` | ✅ | 满足 Vite 5/6 要求 |
| npm | `10.9.4` | ✅ | — |
| pnpm | `command not found` | ❌ | **需安装**（阶段 5 前） |
| Flutter | `command not found` | ❌ | **需安装**（阶段 5 前） |
| psql | `command not found` | ❌ | 可选（可用容器内 psql） |
| redis-cli | `command not found` | ❌ | 可选（可用容器内 redis-cli） |
| Docker | `Docker version 29.9.3, build 5457199` | ✅ | daemon 可用 |
| Docker Compose | `v5.7.0` | ✅ | 支持 `depends_on.condition` |

**结论**：后端与容器链路**已可用**；前端与 Flutter 链路存在 2 个阻塞项（`pnpm`、`flutter`），阶段 5 前必须解决，否则工程结构验收（AC-ENG-04 / AC-ENG-05）无法通过。

---

## 2. 后端技术栈

### 2.1 选定版本

| 组件 | 版本 | 理由 |
| --- | --- | --- |
| Java | **21 LTS** | C10；环境已具备；虚拟线程可显著降低 SSE 场景线程成本 |
| Spring Boot | **3.3.x**（最新 3.3 补丁） | 3.x 是 Boot 3 的稳定主线；3.4 引入的部分变更无收益 |
| Spring Security | 随 Boot 6.3.x | 与 Boot 对齐 |
| Spring Validation | 随 Boot | `@Valid` + 字段级注解 |
| MyBatis-Plus | **3.5.x** | Boot 3 兼容 starter；比 JPA 更适合精细 SQL（分区表、向量查询） |
| Maven | 3.9.9 | 已安装 |
| PostgreSQL | **16** + pgvector **0.7+** | `halfvec` 与 HNSW 支持；pg 16 分区与并行查询更成熟 |
| Redis | **7.x** | Stream 消费组、Function 可选 |
| MinIO | 最新稳定 | S3 兼容，开发与生产同一套 SDK |
| Flyway | 随 Boot（10.x） | 迁移校验和强制，符合 AGENTS §6 |
| Lombok | 最新稳定 | 减少样板；**限制使用**（见 §2.3） |
| MapStruct | 1.6.x | DTO ↔ Entity 映射，编译期生成，无反射开销 |
| Caffeine | 最新 | 本地二级缓存（系统配置） |
| ArchUnit | 1.3.x | 执行 MODULE_DESIGN §11 的 8 条规则 |
| Testcontainers | 1.20.x | 集成测试用真实 PG/Redis（不 mock 数据库） |
| Resilience4j | 2.2.x | 熔断/限流（比自研可靠） |

### 2.2 关键补充依赖

| 用途 | 依赖 | 说明 |
| --- | --- | --- |
| JWT | `jjwt 0.12.x` | 主动设置 `aud`，双密钥域隔离 |
| 密码哈希 | `spring-security-crypto` 的 Argon2 | 需 `bouncycastle` |
| SSE | Spring MVC `SseEmitter` | 不用 WebFlux（见 §2.4） |
| 虚拟线程 | Boot 3.2+ `spring.threads.virtual.enabled=true` | 需注意 ThreadLocal 传递 |
| pgvector JDBC | `com.pgvector:pgvector` | 提供 `PGvector` 类型映射 |
| Excel 导出 | `easyexcel` | 后台导出用（可选） |
| JSON | Jackson（Boot 内置） | 统一 `ObjectMapper` 配置 |
| 文档解析 | `pdfbox`（PDF）、`poi-ooxml`（DOCX） | 纯 Java，无外部进程 |

### 2.3 Lombok 使用限制

**允许**：`@Getter`、`@Setter`、`@RequiredArgsConstructor`、`@Slf4j`、`@Builder`。
**禁止**：`@Data`（会同时生成 equals/hashCode，对 JPA/MyBatis 实体不安全）、`@EqualsAndHashCode`（在实体上）。

**理由**：一次 `@Data` 用在实体上引入的 equals 问题，排查成本远高于手写 getter 的几行代码。

### 2.4 为什么不用 WebFlux

| 维度 | Spring MVC + 虚拟线程 | WebFlux |
| --- | --- | --- |
| 学习与调试成本 | 低（同步代码、堆栈清晰） | 高（响应式链路难 debug） |
| SSE 支持 | 原生 `SseEmitter` | 原生 `Flux<ServerSentEvent>` |
| MyBatis 兼容 | 天然兼容（阻塞式） | 需额外适配（阻塞驱动会占满事件循环） |
| 200 并发长连接 | 虚拟线程足够（200 线程开销可忽略） | 更省，但优势在万级连接 |

**结论**：项目以 MyBatis（阻塞式）为主，选 WebFlux 会导致阻塞调用污染事件循环，得不偿失。选 **MVC + 虚拟线程**（AD-01 的延伸）。

> 这一决策推翻了"高并发必须 WebFlux"的直觉，理由是我们的并发目标（200 SSE）远低于 WebFlux 的收益门槛（万级）。

---

## 3. 前端（App）技术栈

| 组件 | 版本 | 理由 |
| --- | --- | --- |
| Flutter | 3.x 稳定版 | 用户指定 |
| Dart | 随 Flutter（3.x） | — |
| 状态管理 | **Riverpod 2.x**（`flutter_riverpod`） | 编译期安全、可测试、无 BuildContext 依赖；比 Provider/Bloc 更适合本项目"多状态机"场景 |
| 路由 | `go_router` | 声明式、支持深链（未来推送跳转） |
| 网络 | `dio` + 自定义拦截器 | 统一 token 刷新、错误映射、request_id |
| SSE | `dio` 的 `ResponseType.stream` + 自定义解析 | 不用第三方 SSE 库（可控性） |
| 本地存储 | `drift`（SQLite） | 会话消息离线缓存、增量同步游标 |
| 安全存储 | `flutter_secure_storage` | token 与设备密钥（FR-AUTH-08） |
| 录音 | `record` | — |
| 播放 | `just_audio` | — |
| 图片选择 | `image_picker` | — |
| 通知（前台本地） | `flutter_local_notifications` | C3/D-009 降级方案 |
| 国际化 | `flutter_localizations` + ARB | NFR-I18N-01 |
| 测试 | `flutter_test` + `mocktail` | 单元与 widget 测试 |

**状态管理决策理由**：本项目每个页面都要实现 6 态（Loading/Empty/Error/Success/Disabled/Unauthorized），Riverpod 的 `AsyncValue` 天然承载这些状态，避免手写 `isLoading/error/data` 三件套在 55 个页面里重复。

---

## 4. 管理后台技术栈

| 组件 | 版本 | 理由 |
| --- | --- | --- |
| Vue | 3.5.x | 用户指定 |
| TypeScript | 5.x | 严格模式 `strict: true` |
| Vite | 5.x / 6.x | 构建快；与 Node 22 兼容 |
| Pinia | 2.x | 官方状态管理 |
| Vue Router | 4.x | 路由守卫做权限 |
| Axios | 1.x | 拦截器做 token 与错误码 |
| Element Plus | 2.x | 用户指定；表格/表单/图表生态完整 |
| 图表 | ECharts 5.x | 后台数据总览 |
| 代码规范 | ESLint 9 + Prettier | `pnpm lint` 纳入验收 |

**构建产物**：`dist/` 静态文件，由 Nginx 直出（DEPLOYMENT §5）。不做 SSR（后台无 SEO 需求，SSR 徒增复杂度）。

---

## 5. 被否方案与理由

| 候选 | 否决理由 |
| --- | --- |
| Spring Data JPA | 分区表、pgvector 原生查询、批量更新等场景 Hibernate 抽象反而碍事；MyBatis 的 SQL 可见性对本项目（多复杂查询）更有价值 |
| Spring WebFlux | 见 §2.4 |
| NestJS / Go 后端 | 用户明确要求 Java + Spring Boot |
| MongoDB 存记忆 | 结构化的槽位/冲突/版本需要事务与外键；PG 足够 |
| 独立向量库（Milvus/Qdrant/Weaviate） | AD-09：双写一致性与运维成本 > 收益；pgvector 在 2000 万向量内表现可接受 |
| Elasticsearch（知识检索） | 引入独立集群；PG 全文检索 + pgvector 混合已可满足 V1 |
| RabbitMQ / Kafka | AD-05：Redis Stream 已够用，少一个中间件 |
| 服务端渲染后台（Nuxt） | 无需求 |
| Flutter Bloc | 状态样板代码多；Riverpod 更轻 |
| 自研 SSE 库 | 无必要，dio 流式读取即可 |
| GraphQL | 见 ARCHITECTURE §11 |
| 对象存储用云厂商 OSS | 开发环境无凭据；MinIO 本地与生产同 API |

---

## 6. 版本锁定策略

| 策略 | 说明 |
| --- | --- |
| 后端 | `pom.xml` 用 `<parent>` 锁定 Boot 版本；第三方依赖显式写版本，**不用 `LATEST`/`RELEASE`** |
| 前端 | `package.json` 用 `~` 或精确版本；`pnpm-lock.yaml` 提交入库 |
| Flutter | `pubspec.yaml` 用 `^`；`pubspec.lock` 提交入库 |
| 基础镜像 | 用**具体 tag**（如 `pgvector/pgvector:pg16`），不用 `latest`（MinIO 例外：其 latest 语义稳定，但仍记录 digest） |

**为什么不用 `latest`**：一次 `docker compose pull` 可能引入不兼容变更，且回滚时无法确定"上一个版本是什么"。

---

## 7. 待验证项（不编造）

| 编号 | 待验证 | 验证时点 | 若不通过的应对 |
| --- | --- | --- | --- |
| TBD-01 | 各 Provider 流式协议与 usage 回传差异 | 阶段 6 第四批 | 网关增加适配器分支；usage 缺失时标记 `estimated` |
| TBD-02 | ASR/TTS 供应商（国内可用性、时长、并发、价格） | 阶段 6 第八批 | 接口先行，适配器可插拔；未配置时明确报错 |
| TBD-05 | Embedding 维度与 pgvector 索引参数（HNSW vs IVFFlat、`m`/`ef_construction`） | 阶段 3 建表 + 阶段 6 第七批 | 用 1024 维或 `halfvec` 降本；必要时调整 `ef_search` |
| TBD-06 | SMTP 通道 | 阶段 5 | 开发态用 MailHog；生产未配置则阻断上线 |

---

## 8. 环境缺口与补齐计划

| 缺口 | 影响阶段 | 补齐方式 | 备注 |
| --- | --- | --- | --- |
| `pnpm` 未安装 | 阶段 5（后台工程） | `npm i -g pnpm` 或 `corepack enable pnpm`（Node 22 自带 corepack） | 无需 sudo（用户级安装） |
| `flutter` 未安装 | 阶段 5（App 工程） | 下载 Flutter SDK 到用户目录 + 配置 `PATH` | 需约 1.5G 磁盘；`flutter doctor` 会提示 Android 工具链 |
| Android SDK | 阶段 5/8 | 需安装 `cmdline-tools` + platform 34 + build-tools | 若仅做 `flutter analyze`，可不装 SDK；打 APK 必须有 |
| `psql` / `redis-cli` | 阶段 3 便利性 | 用容器内命令 `docker exec -it diewei-postgres psql ...` | 非阻塞 |

**明确声明**：iOS 构建需要 macOS + Xcode，当前环境不具备，**不会声称已完成 iOS 构建或上架**（C11 / D-018）。

---

## 9. 版本升级策略

| 组件 | 节奏 | 约束 |
| --- | --- | --- |
| Spring Boot 补丁版 | 月度评估 | 只升补丁版本，不跨小版本 |
| 依赖安全补丁 | 按 CVE，48h 内 | `dependency-check` 扫描后升级 |
| PostgreSQL | V1 内不升主版本 | 主版本升级需 dump/restore 演练 |
| Flutter | 不随版本漂移 | 锁到某个稳定版，避免渲染差异 |
| Node/前端依赖 | 季度 | 有 `pnpm-lock.yaml` 保障可复现 |

---

## 10. 与阶段 5 的交接

阶段 5 建立工程骨架时，本文档的以下内容为直接依据：

1. `diewei-server/pom.xml` 的 `<parent>` 与 `maven.compiler.release=21`。
2. 9 个 Maven 模块的 `<modules>` 声明与依赖方向（MODULE_DESIGN §1）。
3. ArchUnit 测试类必须存在并可运行（8 条规则）。
4. `diewei-admin-web/package.json` 的依赖集合与 `pnpm-lock.yaml`。
5. `diewei-app/pubspec.yaml` 的依赖集合与分层目录（APP_PAGE_LIST §0.1）。
6. 所有版本以本文档为准；若阶段 5 发现某版本不可用，**必须回写本文档**并记入 DECISION_LOG（AGENTS §8）。
