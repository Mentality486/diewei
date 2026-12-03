# DIEWEI 迭未 · 工程目录说明

> 阶段 5 交付物。回答两个问题：**每个目录装什么**，以及**为什么这么切**。
> 看代码前先看这一页，能省掉大量「这个类该放哪」的来回试探。

---

## 1. 仓库全景

```
diewei/
├── AGENTS.md                    最高约定（改代码前必读）
├── README.md                    项目说明与本地启动
├── .gitignore
│
├── docs/                        文档（阶段 1~4 已齐备，阶段 5 补 05-engineering）
│   ├── 01-product/              产品：PRD、故事、流程、页面清单、MVP、验收
│   ├── 02-architecture/         架构：总览、模块、时序、数据流、部署、选型
│   ├── 03-database/             ER、数据字典、索引约束、迁移计划、向量设计
│   ├── 04-api/                  API 契约（★ 真相源，生成物，禁止手改）
│   ├── 05-engineering/          本目录：工程规范与构建报告
│   └── PROJECT_PROGRESS.md 等   四份治理文档
│
├── database/
│   ├── migrations/              Flyway 脚本 V1~V6（★ DDL 真相源）
│   └── scripts/                 一次性探查/统计脚本（下划线前缀，不入交付）
│
├── tools/
│   ├── api/                     OpenAPI 生成器（源数据 + 生成脚本）
│   └── codegen/                 Java ErrorCode 生成器
│
├── diewei-server/               后端（Java 21 + Spring Boot 3.3.13）
├── diewei-admin-web/            管理后台（Vue 3 + TS + Vite）
├── diewei-app/                  App（Flutter）
└── docker/                      compose、Dockerfile、env 模板
```

**两条"单一真相源"必须记住**：

| 真相源 | 位置 | 生成物 | 校验命令 |
| --- | --- | --- | --- |
| 数据库 DDL | `database/migrations/*.sql` | 无（构建时复制进 jar 的 `db/migration`） | `mvn test`（Flyway 实跑） |
| API 契约 | `tools/api/*.py` 源数据 | `docs/04-api/` 四份 | `gen_openapi.py --check` |
| 错误码 | `tools/api/api_errors.py` | `docs/04-api/ERROR_CODES.md` + `ErrorCode.java` | 两个 `--check` |

---

## 2. 后端：`diewei-server/`

### 2.1 顶层

```
diewei-server/
├── pom.xml                      父 POM：Java 21、版本属性、dependencyManagement
├── .mvn/
│   ├── settings.xml             项目专用 Maven 配置（阿里云镜像）
│   └── maven.config             自动带 `--settings .mvn/settings.xml`
├── diewei-common/               零业务依赖的跨层契约
├── diewei-domain/               实体 + Mapper + 领域逻辑
├── diewei-security/             JWT、过滤器链、权限
├── diewei-gateway/              模型供应商适配
├── diewei-application/          用例编排 + 事务边界
├── diewei-api/                  端用户 REST
├── diewei-admin/                后台 REST
├── diewei-worker/               Redis Stream 消费 + 定时任务
└── diewei-boot/                 启动类 + 配置 + ArchUnit + Flyway 打包
```

模块依赖方向见 `ENGINEERING_STANDARDS.md` §1，由 ArchUnit 强制。

### 2.2 `diewei-common`（20 文件 / 1668 行）

```
com/diewei/common/
├── api/
│   ├── ApiResponse.java         统一响应体 record(code,message,data,requestId,timestamp)
│   ├── ErrorCode.java           ★ 生成文件，112 个码，禁止手改
│   ├── BizException.java        业务异常（不写堆栈）
│   ├── RequestIdHolder.java     MDC 读写，头名 X-Request-Id
│   ├── CursorPage.java          游标分页（无 total，D-044）
│   ├── OffsetPage.java          后台服务端分页（有 total）
│   ├── PageQuery.java           页码查询，size 上限 100 自动夹紧
│   └── ValidationDetail.java    字段级校验错误详情
├── context/
│   ├── TenantPrincipal.java     record(tenantId,userId,agentIdHint,deviceId,requestId)
│   └── TenantContext.java       TransmittableThreadLocal；require() 缺失即抛
├── enums/                       7 个枚举，取值全部对齐 DDL CHECK 约束
│   ├── MessageStatus / JobType / JobStatus / MemoryType
│   └── QuotaType / QuotaTxType / MediaType / ModelPurpose
└── security/
    ├── PermissionCode.java      21 个权限码（对齐 V6 种子）
    └── RequirePermission.java   注解：value + audit
```

**为什么 `common` 里没有 `record ApiResponse` 之外的逻辑**：这一层被所有模块依赖，
放任何有状态的东西都会让「改一处、全模块重编」变成常态。

### 2.3 `diewei-domain`（10 文件 / 498 行）

按**聚合**分包，每个包里 `entity/` + `mapper/`：

```
com/diewei/domain/
├── tenant/      Tenant, TenantMapper
├── user/        AppUser, UserProfile, UserSetting + 三个 Mapper
├── billing/     QuotaAccount
└── conversation/MessageStateMachine
```

已落地的实体只覆盖阶段 6 第一批要用的表。**其余 100+ 张表刻意没建实体**：
没有用例的实体就是死代码，还会让 ArchUnit 的包判空规则失去意义。

`MessageStateMachine` 用 `EnumMap<MessageStatus, Set<MessageStatus>>` 表达合法流转，
`FAILED` 无出边（重试建新记录，不复用失败记录）。`canTransit(from,to)` 对 `from==to`
返回 true —— 幂等重放不算非法流转。

### 2.4 `diewei-security`（8 文件 / 657 行）

```
com/diewei/security/
├── jwt/
│   ├── JwtProperties.java       record，双域（user/admin）各自 secret+audience+ttl
│   └── JwtTokenProvider.java    签发/解析，启动期校验密钥长度 ≥32 字节
├── filter/
│   ├── FilterOrder.java         六个序号常量，留 10 的间隔便于插队
│   ├── RequestIdFilter.java     order 10
│   ├── AdminOrUserTokenFilter.java  order 30，用户/管理员双域分流
│   ├── AuthorizationFilter.java order 60
│   └── FilterErrorWriter.java   手写 JSON（过滤器早于 DispatcherServlet）
└── config/
    └── SecurityConfig.java      Argon2id 编码器 + 关闭默认 basic/formLogin
```

### 2.5 `diewei-gateway`（4 文件 / 342 行）

```
com/diewei/gateway/
├── ModelGateway.java            接口：stream / complete
└── provider/
    ├── ModelProviderAdapter.java  三协议适配接口 + 内嵌 DTO
    ├── ChatChunk.java             record(delta, finishReason, usage, last)
    └── ChatStream.java            Iterable + AutoCloseable，next()=null 表示结束
```

三条设计约束：
- **不用 `Flux`**：MVC + 虚拟线程模型，WebFlux 与阻塞 MyBatis 混用会污染事件循环。
- **不依赖 `domain`**（AR-05）：网关不认识业务实体，只认 `ChatRequest`/`ChatChunk`。
- `ProviderCredential.toString()` 覆写为 `apiKey=****`，防密钥进日志。

### 2.6 `diewei-application`（1 文件 / 26 行）

目前只有一个 `PackageInfo` 文档类，说明本层职责、事务边界、AR-06 禁令。
**这是刻意的**：阶段 5 只做结构，第一个真实用例（注册）在阶段 6 落地。
不写空 Service 占位——`AGENTS.md` §5.1 禁止用空类冒充完成。

### 2.7 `diewei-api`（1 文件 / 175 行）

`advice/GlobalExceptionHandler.java`，11 个 `@ExceptionHandler` 分支。
这是阶段 5 唯一有真实逻辑的 api 层文件，因为**异常处理是基础设施，不是业务**。

细节：兜底 handler 用**类名字符串**识别 `AccessDeniedException`/`AuthenticationException`，
避免 api 模块为了两个类型去依赖 Spring Security。

### 2.8 `diewei-boot`（2 文件 + 1 测试 / 421 行）

```
com/diewei/boot/
├── DieweiApplication.java       @SpringBootApplication + @ConfigurationPropertiesScan
└── architecture/ArchitectureTest.java   8 条 ArchUnit 规则
resources/application.yml       1 份配置，全部占位符走 DIEWEI_* 环境变量
```

`pom.xml` 里的 `copy-flyway-migrations` 执行把仓库根的 DDL 拷进 `target/classes/db/migration`。
**单向同步**：真相源只有 `database/migrations/`，不在 `src/main/resources` 存第二份。

---

## 3. 管理后台：`diewei-admin-web/`

```
diewei-admin-web/
├── package.json                 显式依赖，无 auto-import 魔法
├── pnpm-workspace.yaml          ★ pnpm 12 的 allowBuilds（不是 onlyBuiltDependencies）
├── vite.config.ts               alias @ 、/api 代理、manualChunks 分包
├── tsconfig.json                strict + noUncheckedIndexedAccess
├── index.html                   noindex,nofollow（后台不进搜索引擎）
└── src/
    ├── main.ts                  挂 Pinia + Router + ElementPlus(zhCn)
    ├── App.vue                  仅 router-view
    ├── env.d.ts                 vite/client + *.vue 声明
    ├── api/
    │   ├── types.ts             ApiResponse / CursorPage / OffsetPage / ErrorCode
    │   ├── permissions.ts       21 个权限码 + 中文名
    │   ├── http.ts              axios 实例、token、拦截器、unwrap
    │   └── admin.ts             后台接口封装（登录/总览/用户/设备/额度）
    ├── stores/auth.ts           会话状态 + has()/hasAll()
    ├── router/index.ts          路由表 + 权限守卫（只登记已实现页面）
    ├── layouts/AdminLayout.vue  侧栏（从路由推导）+ 顶栏 + 退出
    └── views/
        ├── LoginView.vue        登录（TOTP 按需展开）
        ├── dashboard/           OverviewView, HealthView
        ├── users/               UserListView, UserDetailView
        ├── me/ProfileView.vue   账号信息 + 改密
        └── error/               ForbiddenView, NotFoundView
```

**页面只做了 8 个，不是 41 个**：`ADMIN_PAGE_LIST.md` 列了 41 页，
阶段 5 的出口是「工程结构落地 + `pnpm build` 通过」，不是 41 页全做完。
登记未实现的页面会让 build 绿灯而跑起来白屏——比缺页面更糟。
`router/index.ts` 顶部注释里列了待补清单。

---

## 4. App：`diewei-app/`

```
diewei-app/
├── pubspec.yaml                 material_ui / http / flutter_secure_storage / shared_preferences
├── analysis_options.yaml        strict-casts + strict-inference + strict-raw-types
├── android/  ios/               flutter create 生成，未改动
├── lib/
│   ├── main.dart                仅 runApp
│   ├── app/
│   │   ├── app.dart             DieweiApp：组装依赖 + MaterialApp
│   │   ├── app_state.dart       ChangeNotifier：鉴权态 + 主题
│   │   └── bootstrap.dart       三态路由：启动页 / 登录页 / 首页
│   ├── core/
│   │   ├── config/app_config.dart     API 地址（--dart-define 覆盖）
│   │   ├── error/api_exception.dart   ErrorCodes + ApiException + JsonRead 扩展
│   │   ├── network/api_client.dart    HTTP + 单飞 refresh + 错误归一
│   │   ├── storage/token_store.dart   安全存储（Keychain/Keystore）
│   │   └── theme/app_theme.dart       亮/暗主题、间距常量
│   ├── domain/models/user.dart  User / UserStatus / MeResponse / LoginResult
│   ├── data/repositories/auth_repository.dart
│   └── features/
│       ├── auth/                login_page, register_page
│       └── home/home_page.dart
└── test/widget_test.dart        2 个 smoke 用例
```

`ApiClient` 的 `_RefreshGate` 是这段代码里最需要保护的部分，理由见
`ENGINEERING_STANDARDS.md` §6（并发 refresh 会触发重放检测并吊销会话）。

---

## 5. `docker/`

```
docker/
├── docker-compose.yml   5 服务：postgres / redis / silo / api / worker
├── Dockerfile           两阶段：maven 构建 → JRE 运行，非 root 用户
├── .env.example         环境变量模板（.env 被 .gitignore 忽略）
└── .env                 本地实际值，不入库
```

端口（宿主侧，均绑 `127.0.0.1`）：

| 服务 | 宿主端口 | 说明 |
| --- | --- | --- |
| postgres | 5432 | `DIEWEI_DB_HOST_PORT` 可改 |
| redis | **6380** | 6379 被 Windows 侧 redis-server 占用，可改回 |
| minio (silo) | 9000 / 9001 | API / 控制台 |
| api | 8080 | |

对象存储镜像用 `pgsty/silo` 而非 `minio/minio`：后者已于 2025-10 从 Docker Hub 下架。

---

## 6. `tools/`

```
tools/
├── api/
│   ├── api_errors.py        111 个错误码的唯一定义（分段 1xxx~20xx）
│   ├── api_schemas.py       217 个 schema（42 枚举 + 175 对象）
│   ├── api_endpoints.py     155 个端点 + 19 条限流策略
│   ├── gen_openapi.py       生成 OPENAPI/API_SPEC/ERROR_CODES/API_EXAMPLES
│   └── check_error_codes.py 错误码双向校验
└── codegen/
    └── gen_java_errorcode.py  从 api_errors.py 生成 ErrorCode.java
```

**为什么用生成器而不是手写**：阶段 4 的四份契约文档 2.6 万行，
手写必然漂移；生成器把「接口改了什么」变成一次可 diff 的运行。
阶段 5 把同一条思路延伸到 Java 侧——错误码只定义一次。

---

## 7. 一次性脚本的约定

`database/scripts/` 下的 `_*.sh` / `_*.py` 是**一次性探查脚本**，
命名以 `_` 开头表示「不属于交付物」，只用于复现文档里的实测结论。
不被任何构建引用，不保证跨环境可用。

---

## 8. 找东西的快捷索引

| 想找 | 去这里 |
| --- | --- |
| 某个错误码的含义 | `docs/04-api/ERROR_CODES.md` 或 `ErrorCode.java` |
| 某个接口的请求/响应 | `docs/04-api/API_SPEC.md` |
| 某张表的列定义 | `docs/03-database/DATA_DICTIONARY.md` 或 `database/migrations/` |
| 过滤器顺序 | `diewei-server/diewei-security/.../filter/FilterOrder.java` |
| 分页规则 | `diewei-server/diewei-common/.../api/CursorPage.java` / `OffsetPage.java` |
| 事务边界 | `diewei-server/diewei-application/.../common/PackageInfo.java` 的 javadoc |
| 架构红线 | `diewei-server/diewei-boot/src/test/.../ArchitectureTest.java` |
| 后台页面规划 | `docs/01-product/ADMIN_PAGE_LIST.md` |
| App 页面规划 | `docs/01-product/APP_PAGE_LIST.md` |
