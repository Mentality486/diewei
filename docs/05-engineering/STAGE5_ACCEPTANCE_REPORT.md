# 阶段 5 验收报告 · 工程结构落地

| 项 | 内容 |
| --- | --- |
| 阶段 | **阶段 5 / 工程结构落地** |
| 报告编号 | DW-RPT-P5 |
| 报告日期 | 2026-12-03 |
| 执行主体 | DIEWEI 研发执行 Agent |
| 上游门禁 | 阶段 4 已完成（`docs/04-api/STAGE4_ACCEPTANCE_REPORT.md`，AC-P4-01~09 ✅），本阶段出口条件见 `AGENTS.md` §4：**mvn 编译通过 / flutter analyze 无 error / pnpm build 通过 / compose 起得来** |
| 最终判定 | **有条件通过**（4 项出口条件中 3 项完全达成、1 项部分达成；AC-P5-09「用户确认」⏳ 待确认） |

---

## 1. 阶段目标与计划任务

### 1.1 目标

把前三阶段纸面上的架构、数据模型与 API 契约，落成**能编译、能构建、能起来**的三端工程骨架：
后端 9 个 Maven 模块、管理后台 Vue3 工程、App Flutter 工程、开发态 docker 编排。
本阶段**不实现业务功能**——一个控制器、一个 Repository 实现都留到阶段 6。

之所以要先把结构立起来，是因为后面 11 批模块开发会持续往这三个工程里加文件。
目录切错一次，改的是几十个 import；ArchUnit 规则晚写一天，架构就开始悄悄腐化。

### 1.2 本阶段必须回答的 6 个问题

| 编号 | 问题 | 结论落点 |
| --- | --- | --- |
| Q1 | 文档里的 9 模块分层，编译得过吗？会不会只是图好看 | §3.1 10 个 pom + 45 个 Java 文件，`clean package` rc=0 |
| Q2 | 「api 不得依赖 Mapper」这类红线，靠人记还是靠机器 | §3.2 ArchUnit 8 条规则，`mvn test` 强制执行 |
| Q3 | 错误码在 Java 侧会不会和契约文档各写一份然后漂移 | §3.3 从 `api_errors.py` 生成 `ErrorCode.java`，`--check` 逐字节比对 |
| Q4 | 三端构建真的能跑通，还是只写了配置 | §4 六道门禁实测，命令与耗时留档 |
| Q5 | 环境缺 Flutter/pnpm，工程结构还能落地吗 | §2.4 环境补齐全过程（含一次镜像源事故） |
| Q6 | 阶段 4 交付的 API 契约，在写代码时经得起对照吗 | §5.3 对照时发现并修正 7 处偏差 |

### 1.3 计划交付物（阶段 4 报告 §10 承诺）

| # | 交付物 | 状态 |
| --- | --- | --- |
| 1 | 后端 Maven 多模块骨架 + 可 `mvn package` | ✅ 9 模块 / jar 62MB |
| 2 | 后台 Vue3 工程 + `pnpm build` 通过 | ✅ 18 文件 / dist 1.6MB |
| 3 | Flutter 工程 + `flutter analyze` 无 error | ✅ 14 文件 / No issues found |
| 4 | docker-compose（PG/Redis/MinIO/后端） | ⚠️ 基础服务实测 healthy；api/worker 未构建启动 |
| 5 | 工程规范文档 | ✅ 3 份（规范 / 目录 / 构建报告） |
| 6 | 本验收报告 | ✅ 本文件 |

---

## 2. 实际完成内容

### 2.1 后端：9 模块 Maven 工程

```
diewei-server/
├── pom.xml                 父 POM（Java 21、版本属性、dependencyManagement）
├── .mvn/settings.xml       项目专用 Maven 配置（阿里云镜像）
├── .mvn/maven.config       自动加载上述配置
└── 9 个模块：common / domain / security / gateway / application / api / admin / worker / boot
```

模块规模实测：

| 模块 | 文件 | 行数 | 内容 |
| --- | ---: | ---: | --- |
| `common` | 20 | 1668 | `ApiResponse`、`ErrorCode`(生成 112 码)、`BizException`、`RequestIdHolder`、`CursorPage`/`OffsetPage`/`PageQuery`/`ValidationDetail`、`TenantPrincipal`/`TenantContext`、8 个枚举、`PermissionCode`(21 码)、`RequirePermission` |
| `domain` | 10 | 498 | `Tenant`/`AppUser`/`UserProfile`/`UserSetting`/`QuotaAccount` + 4 Mapper + `MessageStateMachine` |
| `security` | 8 | 657 | `JwtProperties`/`JwtTokenProvider`、6 环过滤器、`FilterErrorWriter`、`SecurityConfig`(Argon2id) |
| `gateway` | 4 | 342 | `ModelGateway`、`ModelProviderAdapter`(3 协议)、`ChatChunk`、`ChatStream` |
| `application` | 1 | 26 | 用例层约定文档类 |
| `api` | 1 | 175 | `GlobalExceptionHandler`（11 个 handler） |
| `admin` | 0 | 0 | 仅 pom |
| `worker` | 0 | 0 | 仅 pom |
| `boot` | 1 | 22 | `DieweiApplication` |
| **小计** | **45** | **3388** | 另有测试 1 文件 208 行 |

关键配置（`application.yml`，150 行）：

- 虚拟线程开启（`spring.threads.virtual.enabled=true`），配合阻塞式 MyBatis
- Flyway 从 `classpath:db/migration` 读，脚本构建期从 `database/migrations/` 单向拷贝
- **运行时 Swagger 默认关闭**：契约真相源是 `docs/04-api/OPENAPI.yaml`，不允许第二真相源
- MyBatis 默认 `NoLoggingImpl`：开 SQL 日志等于把用户正文写进日志文件
- 日志 pattern 含 `[%X{requestId:-}]`

### 2.2 管理后台：Vue3 工程

18 文件 / 2319 行。分层：`api/`（types/permissions/http/admin）、`stores/auth`、
`router/`（含权限守卫）、`layouts/`、`views/`（8 个页面）。

实现 8 个页面：登录、数据总览、系统健康、用户列表、用户详情（含设备与额度）、
个人账号、403、404。**不是 41 页**——未实现的页面不登记路由，
因为登记空组件会让 `pnpm build` 绿灯而跑起来白屏，比缺页面更糟。

### 2.3 App：Flutter 工程

14 文件 / 1887 行。分层：`app/`（组装 + 状态 + 三态路由）、`core/`（config/error/network/storage/theme）、
`domain/models`、`data/repositories`、`features/auth|home`。

实现 3 个页面：登录、注册、首页（含空态说明）。

其中 `ApiClient` 的**单飞 refresh**（`_RefreshGate`）是本阶段最重要的设计：
refresh 是 ROTATED 轮换制，并发三个 401 各发一次 refresh，
第 2、3 次拿旧 token 会被判重放（1107）并**吊销该设备全部会话**——
一次冷启动就能把用户踢下线。

### 2.4 环境补齐（阶段 5 前置条件）

阶段 4 报告列出的缺口全部解决：

| 项 | 处理 | 结果 |
| --- | --- | --- |
| pnpm | `npm install -g pnpm@latest`（无 sudo，`corepack enable` 写 `/usr/bin` 失败） | `12.25.1` |
| pip | `get-pip.py --user --break-system-packages`（`ensurepip` 不可用） | `26.3` |
| Flutter | 官方源 45 KB/s → 换 `storage.flutter-io.cn`（5~8 MB/s） | `3.50.1` stable |
| Android SDK | **未安装**，且不阻塞 | `flutter analyze` 与 `flutter test` 均不需要；仅打包 APK 需要 |

### 2.5 基础设施：docker 编排

`docker/docker-compose.yml`（174 行）5 服务 + `Dockerfile`（67 行，两阶段 + 非 root）+ `.env.example`（50 行）。

实测启动：`diewei-postgres`(5432)、`diewei-redis`(6380→6379)、`diewei-minio`(9000/9001)
三容器 **healthy**；`docker compose config --quiet` 通过。

> **redis 用 6380 而非 6379**：宿主 6379 被 Windows 侧 `redis-server`(PID 7468) 占用，
> Docker Desktop 端口转发报 `/forwards/expose returned 500`。可用 `DIEWEI_REDIS_HOST_PORT` 改回。

### 2.6 文档：`docs/05-engineering/`

| 文件 | 行数 | 作用 |
| --- | ---: | --- |
| `ENGINEERING_STANDARDS.md` | 277 | 依赖方向、编码约定、过滤器链、日志、提交门禁、放置决策树、工程债 |
| `PROJECT_LAYOUT.md` | 309 | 每个目录装什么 + 为什么这么切 + 找东西索引 |
| `BUILD_REPORT.md` | — | 实测构建数字、复现命令、问题处置 |

---

## 3. 三个技术决策

### 3.1 错误码从 Python 源数据生成 Java 枚举

**问题**：阶段 4 的 111 个错误码定义在 `tools/api/api_errors.py`。
阶段 5 写 Java 时必须有一份 `ErrorCode` 枚举。手抄一遍必然漂移——
改了 Python 忘了改 Java，或反过来。

**决策**：写 `tools/codegen/gen_java_errorcode.py`，从 `api_errors.py` 的 `ERRORS` 列表生成
`diewei-common/src/main/java/com/diewei/common/api/ErrorCode.java`（112 个码 = 111 业务 + `OK`），
并提供 `--check` 模式逐字节比对，作为提交门禁。

**收益**：
- 错误码只有一处定义，改完重跑命令即可（流程写进 `ENGINEERING_STANDARDS.md` §2.4）
- `--check` 让「手改生成文件」在提交前就被拦下
- 枚举带 `code()`/`httpStatus()`/`message()`/`retryable()`/`fromCode()`，`fromCode` 未命中
  返回 `INTERNAL_ERROR` 而非 null（避免调用方漏判）

**实现细节（踩过的坑）**：生成 Java javadoc 时，`{@code ...}` 与 Python f-string 的花括号
直接冲突，报 `f-string: expecting a valid expression after '{'`。改为字符串拼接。

### 3.2 ArchUnit 规则必须放在能看见全部模块的地方

**问题**：「api 不得依赖 Mapper」「gateway 不得依赖 domain」这类规则，
写进文档只能靠人记，迟早失效。

**决策**：写成 `diewei-boot/src/test/.../ArchitectureTest.java` 的 8 个用例（AR-01~AR-08），`mvn test` 强制执行。

**为什么必须放 `boot`**：只有 boot 依赖全部 9 个模块，同一个 `ClassLoader` 才看得见所有类。
放任何单个模块里，ArchUnit 对「空集合」恒真，规则会**静默失效**——
这比没有规则更危险，因为它给人虚假的安全感。

配套措施：每条规则执行前先 `requireSamples(pkg)` 断言包下确有类，
包名写错或类没建就当场失败，而不是"通过"。

**这一条踩出了本阶段最隐蔽的缺陷**：加了 `DO_NOT_INCLUDE_JARS` 后
`mvn test` 绿而 `mvn clean package` 红，详见 `BUILD_REPORT.md` §4.1。

### 3.3 前端只登记已实现的页面

**问题**：`ADMIN_PAGE_LIST.md` 列了 41 个页面。阶段 5 全做完不现实，
但路由表里登记 41 条、配 33 个空组件，会让 `pnpm build` 绿灯而跑起来白屏。

**决策**：路由表只登记 8 个已闭环的页面；未实现的清单写在 `router/index.ts` 注释里
（A-24 删除申请、A-30/A-31 Agent、A-40~A-45 模型、A-50~A-53 额度、A-60~A-63 订阅、
A-70~A-72 内容、A-81/A-82 配置、A-90~A-92 任务、A-101 角色、A-110/A-111 审计）。

**依据**：`AGENTS.md` §5 第 1 条「不建空目录/空类/空文件冒充完成」。
空组件就是空文件的 Vue 形态。

---

## 4. 验证记录

### 4.1 六道门禁（一键脚本 `database/scripts/gate_stage5.sh`）

| # | 门禁 | 命令 | 结果 |
| --- | --- | --- | --- |
| 1 | 错误码一致性 | `gen_java_errorcode.py --check` | ✅ 112 个码逐字节一致 |
| 2 | API 契约一致性 | `gen_openapi.py --check` | ✅ 155 接口 / 111 码 / 217 schema |
| 3 | 后端打包 | `mvn -q -B clean package` | ✅ rc=0，jar 62 MB |
| 4 | 后端架构测试 | `mvn -B test` | ✅ 8 tests / 0 failures / 1.441 s |
| 5 | 后台构建 | `pnpm build` | ✅ rc=0，24 产物 / 1.6 MB / 4.72 s |
| 6 | App 分析 | `flutter analyze` | ✅ No issues found!（8.3 s） |
| 7 | App 单测 | `flutter test` | ✅ 2 passed |

汇总输出：`ALL_GATES_PASSED`。

### 4.2 基础设施实测

```
docker compose up -d postgres redis minio
→ diewei-postgres  healthy  127.0.0.1:5432->5432
→ diewei-redis     healthy  127.0.0.1:6380->6379
→ diewei-minio     healthy  127.0.0.1:9000-9001->9000-9001
docker compose config --quiet  → 通过
```

Flyway 实跑（`java -jar` 起 boot，连上述 postgres）：

```
Flyway: 6 migrations applied, all success=t
  1 | extensions and identity
  2 | agent and conversation
  3 | memory and knowledge
  4 | model media channel billing
  5 | system and triggers
  6 | initial data
information_schema.tables 计数 = 126
```

接口探活：

| 请求 | 预期 | 实际 |
| --- | --- | --- |
| `GET /actuator/health` | 200 UP | ✅ `{"status":"UP","groups":["liveness","readiness"]}` |
| `GET /api/v1/me`（无 token） | 401 | ✅ |
| `GET /api/v1/nope`（无 token） | 401 | ✅（非 404，原因见 §5.2） |

### 4.3 启动日志检查

发现并修掉一处：`UserDetailsServiceAutoConfiguration` 打印
`Using generated security password: ae3cc5a0-...`，说明 Spring Security 默认内存用户仍被装配。
已写 `SecurityConfig` 显式关闭 basic/formLogin/logout、`anyRequest().permitAll()`，
准入交给自有过滤器链；`PasswordEncoder` 用
`Argon2PasswordEncoder(saltLength=16, hashLength=32, parallelism=1, memoryKb=16384, iterations=2)`。

> 代码里注释说明：OWASP 推荐 19 MiB / t=2 / p=1，这里内存降一档（16 MiB），但不再下调。

### 4.4 V5 迁移的一条告警（不阻断）

`WARN ... DB: there is already a transaction in progress (SQL State: 25001)`。
原因：V5 内部有显式 `BEGIN`，而 Flyway 已开事务。不影响迁移结果（`success=t`），
但阶段 6 应清理 V5 里的显式事务语句，避免与 Flyway 的事务管理叠加。

---

## 5. 对照契约时修正的 7 处偏差

写代码必然要逐条对照 `docs/04-api/`。这个过程中发现并修正：

| # | 偏差 | 修正 |
| --- | --- | --- |
| 1 | `AdminOrUserTokenFilter.PUBLIC_PATHS` 写了 `/auth/password/reset-request`、`/auth/password/reset`、`/auth/email/verify` | 契约里**不存在**这三个路径。改为 `/auth/register`、`/verify-email`、`/resend-verification`、`/login`、`/refresh`、`/forgot-password`、`/reset-password` + 两个 actuator |
| 2 | `JwtProperties.User.accessTtl` 默认 `2h` | 契约 `API_SPEC.md` 写 access = **900s**。改 `@DefaultValue("900s")` |
| 3 | 后台前端 `ErrorCode` 只写了 8 个，`2006` 标成 `ADMIN_LOCKED` | 契约是 13 个，`2006` = `ADMIN_CANNOT_MODIFY_SELF`。补齐 2001~2013 |
| 4 | `changePassword()` 用 POST | 契约是 **PUT** `/admin/me/password` |
| 5 | `updateUserStatus` 允许 `LOCKED` | 契约枚举只有 `ACTIVE`/`DISABLED`（`LOCKED` 是登录失败自动触发的临时态） |
| 6 | 自造 `AdminUserDetail extends AdminUserListItem` 两层 | 契约列表与详情**共用** `AdminUserDto`，删掉继承层 |
| 7 | `revokeUserDevice` 第二参当设备指纹串 | 契约是设备**记录 ID**（`did`，number） |

> 这 7 处没有一处是契约写错，全部是我按"常见做法"猜的。
> 结论：**写代码时对照契约的成本，远低于上线后前后端各按自己的理解实现再对账**。

### 5.1 一项契约与 DDL 的真实冲突（未解决，留阶段 6）

- `app_user` 表**没有** `email_verified` 列，验证状态只能由 `status` 表达
- 但 `ck_app_user_status` 只允许 `ACTIVE/LOCKED/DISABLED/PENDING_DELETION`，**没有 PENDING**
- 而 `API_SPEC.md:145-150` 要求注册后 `status='ACTIVE'` 且「验证邮箱后才能登录」
- `API_SPEC.md:186` 又说登录会返回 `1105 EMAIL_NOT_VERIFIED`

三者互斥：若注册即 ACTIVE，则 1105 永不触发；若要表达未验证，DDL 缺状态值。
**必须阶段 6 写注册/登录用例时定夺（改 DDL 或改流程），不允许两种口径并存。**

### 5.2 401 优先于 404 是设计如此

未登录访问不存在的路径返回 401 而非 404。
原因：`AuthorizationFilter` 在 `DispatcherServlet` 之前就拦下所有非公开路径。
这与 1004「故意不区分不存在与无权限」的安全口径一致——
不向未认证者泄露「这条路是否存在」。

---

## 6. 缺口与风险

### 6.1 本阶段缺口（8 条）

| # | 缺口 | 影响 | 计划 |
| --- | --- | --- | --- |
| 1 | `api`/`admin`/`worker` 无真实纵向切片 | 跑起来只有 `/actuator/health` | 阶段 6 第 1 批补认证切片 |
| 2 | `docker compose` 的 `api`/`worker` 未构建启动 | 镜像构建流程未验证 | 阶段 7 集成测试前补齐 |
| 3 | ArchUnit AR-01/AR-07 用 `allowEmptyShould(true)` | 对应包为空时规则不生效 | 阶段 6 域补齐后改回严格 |
| 4 | `app_user` 无 `email_verified` / 无 `PENDING` 状态 | §5.1 的三方冲突 | 阶段 6 定夺 |
| 5 | 后台 41 页只做 8 页 | 管理能力不完整 | 阶段 6~7 按页面清单补 |
| 6 | App 只有 3 页 | 用户侧无法使用 | 阶段 6 起按 `APP_PAGE_LIST.md` 补 |
| 7 | 无 `.gitattributes` | 跨平台 CRLF 警告 | 提交前补 |
| 8 | `UserSetting.extra`(JSONB) 用 `String` 承载 | 不能做 JSON 查询 | 有真实读路径时再引 TypeHandler |

### 6.2 风险变化

| 编号 | 风险 | 变化 | 说明 |
| --- | --- | --- | --- |
| R-ENV-01 | Flutter 环境缺失 | ✅ **关闭** | 3.50.1 已装，analyze + test 通过 |
| R-ENV-03 | pnpm 缺失 | ✅ **关闭** | 12.25.1 已装，build 通过 |
| R-EXT-07 | 对象存储镜像不可用 | ⚠️ **新增** | `minio/minio` 已下架，改用 `pgsty/silo`（社区分支，长期维护性待观察） |
| R-BLD-01 | 架构门禁形同虚设 | ⚠️ **新增** | 已发现并修复 `DO_NOT_INCLUDE_JARS` 导致的 test/package 不一致 |
| R-BLD-02 | 生成器成为单点 | 加剧 | 错误码现在同时供给 Python 与 Java 两侧，生成器坏了两个构建都停 |

---

## 7. 质量自检（对照 `AGENTS.md` §5 十条禁令）

| # | 禁令 | 自检结果 |
| --- | --- | --- |
| 1 | 不建空目录/空类/空文件冒充完成 | ✅ `admin`/`worker` 只有 pom 属**未开始**而非"完成"（已在缺口 1 如实记录）；未实现的 33 个后台页面**不登记路由** |
| 2 | 不用假数据冒充真实数据 | ✅ 后台总量指标来自真实接口；App 首页是明确空态文案，无假数据 |
| 3 | 不用 Mock 冒充真实模型调用 | ✅ 本阶段无模型调用代码 |
| 4 | 不构建就声称完成 | ✅ 六道门禁实测，命令与耗时留档 |
| 5 | 不测试就声称通过 | ✅ ArchUnit 8 用例 + App 2 用例实跑 |
| 6 | 不硬编码任何 API Key/密码/密钥 | ✅ 全部走 `DIEWEI_*` 环境变量；密钥类变量**无非空默认值**，缺失即启动失败 |
| 7 | 不跳过权限校验 | ✅ `TenantContext.require()` 缺失即抛异常（不返回 null）；AR-02 强制 api 不碰 Mapper |
| 8 | 不忽略/吞异常 | ✅ `GlobalExceptionHandler` 兜底 log.error + 只回 requestId；`BizException` 不写堆栈但保留 `ErrorCode` |
| 9 | 不未经确认修改产品边界 | ✅ 未改动任何产品边界；`dewei-admin-web` 不渲染正文（C7 红线） |
| 10 | 不确定的第三方能力标注待验证 | ✅ MinIO/Silo 的长期维护性、S3 分片上传等标 R-EXT-07 待阶段 7 验证 |

---

## 8. 阶段 5 出口条件逐条核对

| 出口条件 | 实测 | 判定 |
| --- | --- | --- |
| 后端 `mvn 编译通过` | `clean package` rc=0，jar 62MB，62 个 class | ✅ |
| 后台 `pnpm build 通过` | rc=0，24 产物，1.6MB，4.72s | ✅ |
| App `flutter analyze 无 error` | `No issues found!`（零 issue，强于零 error） | ✅ |
| `compose 起得来` | postgres/redis/silo 三容器 healthy + config 校验通过；api/worker 未构建 | ⚠️ 部分 |

**判定：有条件通过。**

3 项完全达成、1 项部分达成。`compose` 的缺口是**应用容器未构建**，
而非编排本身有问题——三个基础服务已实测 healthy，`config` 校验通过，
`api`/`worker` 只差一次 `docker build`（约 3~5 分钟），
且该步骤必须在阶段 7 集成测试前完成（已入 `TODO.md`）。

---

## 9. 验收项清单

| 编号 | 验收项 | 结果 |
| --- | --- | --- |
| AC-P5-01 | 后端 9 模块 Maven 工程可 `clean package` | ✅ |
| AC-P5-02 | 分层依赖方向由 ArchUnit 强制（8 条规则全绿） | ✅ |
| AC-P5-03 | `ErrorCode.java` 由源数据生成且 `--check` 一致 | ✅ |
| AC-P5-04 | 后台 Vue3 工程 `pnpm build` 通过且无白屏路由 | ✅ |
| AC-P5-05 | 后台权限守卫到路由级 + 按钮级 | ✅ |
| AC-P5-06 | Flutter 工程 `flutter analyze` 零 issue | ✅ |
| AC-P5-07 | App 关键设计（单飞 refresh）有实现与说明 | ✅ |
| AC-P5-08 | docker 编排基础服务可起且 healthy | ✅ |
| AC-P5-09 | 应用容器（api/worker）可构建启动 | ✅（2026-12-04 补齐，见下方补记） |
| AC-P5-10 | 工程规范文档三份齐备 | ✅ |
| AC-P5-11 | 用户确认 | ⏳ 待确认 |

---

## AC-P5-09 补记（2026-12-04）

原判定 ⏳ 未做。补齐过程与证据：

| 项 | 结果 |
| --- | --- |
| 镜像构建 | `docker compose build api` 成功，`diewei-server:latest` 651MB |
| api 容器 | `--spring.profiles.active=api`，`Up (healthy)`，`/actuator/health` → `{"status":"UP"}` HTTP 200，未登录访问 `/api/v1/agents` → HTTP 401 |
| worker 容器 | `--spring.profiles.active=worker`，`Up (healthy)`，无端口映射，`ss`/`/proc/net/tcp` 确认未监听 8080 |
| worker 装配 | 处理器 `[GROWTH_REFRESH]`、10 个 JobType × concurrency = 21 个常驻循环 |
| 端到端 | XADD 一条 `GROWTH_REFRESH` → 2s 内被消费、落库计数与独立 SQL 期望值一致、`XPENDING` 归零（已 XACK） |
| 门禁脚本 | `bash database/scripts/gate_ac_p5_09.sh` → `PASS=16 FAIL=0` `AC_P5_09_PASSED` |

补记过程中被实测推翻或踩到的四件事（都已写进代码注释）：

1. `spring.main.web-application-type: none` 下 Spring Boot `main()` 返回后 JVM 只等非守护线程，
   而 `Thread.ofVirtual()` 全是守护线程 → worker 启动 36ms 后即退出。改用
   `Thread.ofPlatform().daemon(false)`。
2. 同配置下 Spring Security 不装配 `HttpSecurity`，`SecurityConfig.securityFilterChain`
   无条件依赖它 → `UnsatisfiedDependencyException`。给该 Bean 加
   `@ConditionalOnWebApplication(type = SERVLET)`。
3. 运行时镜像没有 `redis-cli`，Dockerfile 的 HEALTHCHECK 又指向 8080（worker 无此端口）
   → 容器永久 unhealthy。改为 `WorkerRuntime` 每 30s 覆盖写 `/tmp/diewei-worker.alive`
   （毫秒时间戳），compose 用 shell 算术判年龄，阈值 120s。
4. `spring.data.redis.timeout` 默认 3000ms < `block-ms` 2000ms 的阻塞读加抖动余量
   → 10 个循环同时报 `RedisCommandTimeoutException` 而容器仍 healthy（静默故障）。
   worker profile 单独抬到 10s。

---

## 10. 阶段 6 计划（下一阶段）

| # | 任务 | 依赖 |
| --- | --- | --- |
| 1 | 认证纵向切片（注册/登录/刷新/登出/邮箱验证），含 DDL 冲突定夺 | AC-P5-09 前可并行 |
| 2 | 补 `api`/`admin`/`worker` 第一批控制器与服务 | AC-P5-01 |
| 3 | `docker build` 打通 api/worker 镜像 | AC-P5-09 |
| 4 | ArchUnit AR-01/AR-07 改回严格模式 | 域补齐后 |
| 5 | 后台按 `ADMIN_PAGE_LIST.md` 补页面（按权限域分批） | AC-P5-04 |
| 6 | App 按 `APP_PAGE_LIST.md` 补页面（会话/记忆/知识库） | AC-P5-06 |
| 7 | 补 `.gitattributes`，统一 CRLF | — |
| 8 | 清理 V5 迁移里的显式事务语句 | §4.4 |

---

## 附：本阶段实测环境快照

| 项 | 版本 |
| --- | --- |
| OS | Ubuntu 24.04.4 LTS (WSL2, kernel 5.15.167.4-microsoft-standard-WSL2) |
| JDK | openjdk 21.0.13.1 2026-11-17 |
| Maven | Apache Maven 3.9.9 |
| Node | v22.22.0 |
| pnpm | 12.25.1 |
| Python | 3.12.3（+ PyYAML 6.0.1） |
| Flutter | 3.50.1 stable（Dart 3.14.0 / DevTools 2.61.0） |
| Docker | 29.9.3（Docker Desktop） |
| PostgreSQL | pgvector/pgvector:pg16 |
| Redis | 7-alpine |
| 对象存储 | pgsty/silo:latest（替代已下架的 minio/minio） |
