# DIEWEI 迭未 · 工程规范

> 本文件是阶段 5 的交付物之一，把 `AGENTS.md` §6 的约定落到**可执行**的粒度：
> 每条规范尽量给出「怎么判断违反了」和「拿什么命令查」，而不是只给原则。
>
> 上游依据：`AGENTS.md`（最高约定）、`docs/02-architecture/MODULE_DESIGN.md`（分层与过滤器链）、
> `docs/02-architecture/TECH_STACK_DECISION.md`（选型与禁用项）、`docs/04-api/ERROR_CODES.md`（错误码）。
> 冲突时以上游为准，本文件负责把上游展开成日常操作。

---

## 1. 依赖方向：九模块与一条单行道

后端拆成 9 个 Maven 模块，**依赖只能向下，不能横向、不能回指**：

```
boot  ──► api, admin, worker, security
              │
              ▼
         application ──► domain, gateway
              │
              ▼
         security ──► domain
              │
              ▼
           domain ──► common
              │
              ▼
         gateway（只依赖 common，独立）
```

| 模块 | 职责 | 允许依赖 | 禁止 |
| --- | --- | --- | --- |
| `diewei-common` | 跨层契约：`ApiResponse`、`ErrorCode`、`BizException`、`TenantContext`、枚举 | 仅第三方（web/validation/ttl/lombok） | 不得依赖任何 `diewei-*` |
| `diewei-domain` | 实体、Mapper、领域服务、状态机 | `common` | 不得依赖 `api`/`security`/`application`；不得出现 HTTP/Spring MVC 类型 |
| `diewei-security` | JWT、过滤器链、租户上下文填充、权限注解 | `common`, `domain` | 不得依赖 `application`/`api` |
| `diewei-gateway` | 模型供应商适配、SSE 解析、重试与熔断 | `common` | **不得依赖 `domain`**（AR-05） |
| `diewei-application` | 用例编排、事务边界、跨聚合组合 | `common`, `domain`, `gateway` | 不得依赖 `api`/`admin` |
| `diewei-api` | 端用户 REST 控制器、DTO、SSE 输出 | `application`, `security`, `common` | 不得直接引用 `Mapper`（AR-02） |
| `diewei-admin` | 后台控制器 | 同上 | 同上；DTO 不得含正文类字段（AR-07） |
| `diewei-worker` | Redis Stream 消费、定时任务 | `application`, `common` | 不得依赖 `api`/`admin` |
| `diewei-boot` | 启动类、`application.yml`、Flyway 打包、ArchUnit | 全部 | 只有它能 `@SpringBootApplication` |

**这 8 条不是口号，是测试**。`diewei-boot/src/test/java/com/diewei/boot/architecture/ArchitectureTest.java`
里有 8 个用例（AR-01~AR-08），`mvn test` 会跑。违反依赖方向的代码合不进去。

> 为什么 ArchUnit 放在 `boot`：只有 `boot` 依赖全部 9 个模块，同一个 ClassLoader 才看得见所有类。
> 放单模块里，ArchUnit 对「空集合」恒真，规则会静默失效——这比没有规则更危险。

---

## 2. Java 编码约定

### 2.1 类型与命名

| 对象 | 后缀 | 位置 | 约束 |
| --- | --- | --- | --- |
| 请求体 | `*Request` | `api/.../dto` | `record` + Bean Validation 注解；**不得**复用 Entity |
| 响应体 | `*Response` / `*Dto` | 同上 | `record`；时间字段用 `OffsetDateTime` |
| 实体 | 无后缀 | `domain/<聚合>/entity` | 对应一张真实表；类名 = 表名转驼峰 |
| Mapper | `*Mapper` | `domain/<聚合>/mapper` | 只允许 `extends BaseMapper<T>` + `@Select` |
| 用例 | `*Service` | `application/<域>` | `@Transactional` 只能出现在这里 |
| 控制器 | `*Controller` | `api` / `admin` | 只做参数校验、调用例、包 `ApiResponse` |
| 领域服务 | `*Service` / `*StateMachine` | `domain/<聚合>` | 纯逻辑，无 I/O |

- 表名与列名用 `snake_case`，Java 用 `camelCase`，靠 MyBatis-Plus 的 `map-underscore-to-camel-case` 桥接，**不手写 `@TableField` 改列名**（除逻辑删除字段）。
- 内部模块包名一律 `com.diewei.<模块去前缀>`：`diewei-common` → `com.diewei.common`。

### 2.2 Lombok

允许：`@Getter`、`@Setter`、`@RequiredArgsConstructor`、`@Slf4j`、`@Builder`、`@Data` **禁用**。

`@Data` 会同时生成 `equals`/`hashCode`，对 Lombok 生成的可变实体来说，
这两个方法基于全部字段，放进 `HashSet` 或在 MyBatis 一级缓存里比较时会出微妙错误；
而 `toString` 会把密码哈希、API Key 打进日志。**要 `toString` 就手写并显式跳过敏感字段。**

> 反例（已避免）：`ProviderCredential` 手写了 `toString()` 只输出 `apiKey=****`。

### 2.3 异常

- 业务异常**只用** `BizException`，携带 `ErrorCode`。禁止裸 `RuntimeException`、禁止 `throw new Exception`。
- `BizException` 构造时 `super(message, null, false, false)`——**不写堆栈**。业务异常是预期路径，
  写堆栈会让日志里 90% 是「用户输错密码」这种噪音，真正的问题被淹掉。
- 系统异常交给 `GlobalExceptionHandler` 兜底：记录完整堆栈到日志，**客户端只拿到 `requestId`**。
  不返回 `e.getMessage()`：Jackson 的解析异常消息里会带原始 JSON 片段，可能含用户隐私。
- 越权一律 `ErrorCode.NOT_FOUND`（1004），不用 `FORBIDDEN`——不泄露「这个 ID 存在但不属于你」。
  `FORBIDDEN`(1003) 只用于「有身份但缺权限码」。

### 2.4 错误码

**`ErrorCode.java` 是生成文件，禁止手改。**

```bash
# 改错误码的唯一正确流程
vim tools/api/api_errors.py          # 1. 改源数据
python3 tools/codegen/gen_java_errorcode.py            # 2. 重新生成
python3 tools/codegen/gen_java_errorcode.py --check    # 3. 验证一致（CI 门禁）
python3 tools/api/gen_openapi.py                       # 4. 同步 OpenAPI/API_SPEC/ERROR_CODES
python3 tools/api/gen_openapi.py --check               # 5. 验证
```

生成器从 `tools/api/api_errors.py` 的 `ERRORS` 列表产出 112 个码（111 业务码 + `OK`），
`--check` 逐字节比对，任何手改都会在构建时被拦下。

### 2.5 时间与数字

- 库内 `timestamptz`，Java 用 `OffsetDateTime` 或 `Instant`，**不用** `LocalDateTime`（无时区，跨时区必错）。
- 接口层 JSON 时间统一 UTC ISO-8601（`spring.jackson.time-zone: UTC`，`write-dates-as-timestamps: false`）。
- 金额、额度、比例用 `BigDecimal`，禁止 `double`/`float`。
- 分页 `size` 上限 100，由 `PageQuery` 的紧凑构造器夹紧；越界不报错，静默夹到边界（避免前端传错整页 400）。

### 2.6 SQL

- 一律 MyBatis 参数化 `#{}`。**禁止 `${}` 拼接**（SQL 注入，无例外）。
- 手写 `@Select`/`@Update` 必须自己写 `deleted_at IS NULL`。
  **`@TableLogic` 只对 MyBatis-Plus 自生成语句生效，不管手写 SQL**——漏写会查出已注销账号，
  这是最容易被忽略的一类数据泄露。
- 深分页用游标（`WHERE (created_at, id) < (?, ?)`），不用 `OFFSET`（3 亿量级会全表扫）。

---

## 3. 请求链路与过滤器

固定 6 环，顺序不可调（`MODULE_DESIGN.md` §4.1，常量在 `security/filter/FilterOrder.java`）：

| 顺序 | 过滤器 | 职责 | 失败行为 |
| --- | --- | --- | --- |
| 10 | `RequestIdFilter` | 取/生成 `X-Request-Id`，写 MDC | 头格式非法则改生成 UUID（防日志注入） |
| 20 | `CorsFilter` | 跨域 | — |
| 30 | `AdminOrUserTokenFilter` | 验 JWT，填 `TenantContext` | 受保护路径无效 → 401 |
| 40 | `TenantContextFilter` | 兜底校验上下文非空 | 缺失 → 401 |
| 50 | `RateLimitFilter` | 按策略限流 | 超限 → 1005 (429) |
| 60 | `AuthorizationFilter` | 校验权限码 | 缺码 → 1003 (403) |

三条必须记住的细节：

1. **公开路径上的无效 token 被忽略，受保护路径上立即 401**。同一个人带着过期 token 访问登录页不该被拦。
2. **过滤器早于 `DispatcherServlet`，`@RestControllerAdvice` 兜不住它抛的异常**。所以过滤器自己写响应体
   （`FilterErrorWriter`，手写 JSON + `isCommitted()` 保护）。
3. **`TenantContext` 在 `finally` 里清**。线程池 + `TransmittableThreadLocal` 复用线程，
   不清会把 A 用户的 `tenantId` 带给 B 用户的请求——这是最严重的越权形态。

`TenantContext.require()` 在上下文缺失时**抛异常而不是返回 null**。
理由：返回 null 会让每个调用方都写判空，漏一个就是越权；抛异常则是「漏了就 500，测出来」。

---

## 4. 配置与环境变量

- 所有密钥走环境变量，命名 `DIEWEI_*`，在 `application.yml` 里以 `${VAR:默认值}` 引用。
- **密钥类变量不给非空默认值**：`${DIEWEI_JWT_USER_SECRET:}` 留空，`JwtTokenProvider` 启动时校验 ≥32 字节，
  缺失即启动失败。绝不回落弱默认值（`AGENTS.md` §5.6）。
- `docker/.env.example` 是模板，`.env` 被 `.gitignore` 忽略。
- compose 里覆盖的环境变量名**必须**与 `application.yml` 的占位符一字不差。
  曾经的坑：`.env` 写 `DB_HOST`，应用读 `DIEWEI_DB_URL`，改了不生效且没有任何报错。
- Flyway 只在 `api` 侧启用（`DIEWEI_FLYWAY_ENABLED: "false"` 给 `worker`）。两实例并发迁移会撞 Flyway 锁。
- 运行时 Swagger 默认关闭（`DIEWEI_OPENAPI_ENABLED:false`）。契约真相源是 `docs/04-api/OPENAPI.yaml`，
  同时存在两份 OpenAPI 必然漂移。

---

## 5. 日志

- 每行必带 `requestId`：`logging.pattern.console` 里有 `[%X{requestId:-}]`。
- 日志里**禁止**出现：消息正文、记忆正文、文档正文、API Key、密码、token 原文、用户邮箱完整串。
- MyBatis 默认 `NoLoggingImpl`。开 SQL 日志等于把用户正文写进日志文件。
- 业务异常（4xx）不记堆栈，`warn` 一行足够；5xx 才 `log.error` 带堆栈。
- 敏感操作的 `audit_log` 由用例层显式写入，不靠 AOP 猜。

---

## 6. Flutter 约定

分层（`AGENTS.md` §6）：

```
lib/
├── app/        初始化、路由、主题、AppState
├── core/       网络 / 存储 / 错误 / 配置 / 主题基元
├── domain/     模型（不可变类 + copyWith）
├── data/       仓库实现（远程 + 本地）
└── features/<模块>/{view,widget,controller}
```

- **每个页面实现 6 态**：加载、空、错误、无网络、无权限、正常。空态不放假数据。
- 依赖走构造函数注入，不引 `provider`/`riverpod`：本阶段跨页依赖只有 4 个，
  引入容器会让「谁依赖谁」从类型签名上消失。
- **`material_ui` 而非 `flutter/material.dart`**：本 SDK（3.50.1）已把后者标记为废弃，
  `flutter analyze` 只要有 info 就返回非 0，等于把「零 error」这条出口条件污染掉。
- `ApiClient` 的 refresh **必须单飞**（`_RefreshGate`）。refresh 是 ROTATED 轮换制，
  并发 3 个 401 各发一次 refresh，第 2、3 次拿旧 token 会被判重放（1107）并吊销该设备全部会话——
  一次冷启动就能把用户踢下线。
- 网络失败**不清凭据**，只有协议/格式化错误才清。地铁里断网一次就把用户登出，是最招人烦的体验之一。
- 文案集中，不硬编码在 widget 里（阶段 5 的页面文案较少，暂内联，阶段 6 抽 `l10n`）。

---

## 7. 管理后台约定

- 权限码驱动：路由 `meta.permission` + 按钮级 `v-permission`。前端隐藏按钮**不是安全边界**，
  只是体验优化；真正的判定在后端。
- 任何页面**不得渲染**聊天正文、记忆正文、文档正文；密钥只展示后 4 位（C7 / D-011 红线）。
- token 存 `sessionStorage` 而非 `localStorage`：后台会话 8 小时，
  `localStorage` 会让共享电脑的下一个使用者直接进后台。
- 表单校验与后端一致；危险操作二次确认 + 必填原因（≥5 字，对应 2012 `REASON_REQUIRED`）。
- 菜单从路由表推导，不在两处各维护一份——漂移的表现是「菜单能点开但 403」。
- 只登记**已实现**的页面。占位空组件会让 `pnpm build` 绿灯而跑起来白屏。

---

## 8. 提交与分支

```
main                稳定分支，只接受通过门禁的合并
feat/<模块>         新功能
fix/<问题>          缺陷修复
docs/<范围>         仅文档
```

提交信息：`<type>(<scope>): <说明>`，`type ∈ feat/fix/docs/refactor/test/chore/build`。

**一次提交只做一件事。文档变更单独提交**，便于 `git log` 追溯「规范什么时候改的」。

### 提交前门禁

```bash
# 后端
cd diewei-server && mvn -q -DskipTests package && mvn test
#   还要跑：python3 tools/codegen/gen_java_errorcode.py --check
#           python3 tools/api/gen_openapi.py --check

# 后台
cd diewei-admin-web && pnpm build

# App
cd diewei-app && flutter analyze && flutter test
```

四条必须全绿才提交。`AGENTS.md` §5 第 4、5 条：不构建不声称完成，不测试不声称通过。

---

## 9. 新增文件的放置决策树

```
要加的东西是……
├── 一个新的接口？
│   ├── 端用户 → api/.../<域>/<X>Controller.java + dto/
│   └── 后台   → admin/.../<域>/<X>Controller.java + dto/
├── 一个新的业务用例（跨聚合/跨事务）？
│   └── application/<域>/<X>Service.java
├── 只是一张表的读写？
│   └── domain/<聚合>/mapper/<X>Mapper.java
├── 一个新的状态流转？
│   └── domain/<聚合>/<X>StateMachine.java
├── 一个新的模型供应商？
│   └── gateway/provider/<Vendor>Adapter.java（implements ModelProviderAdapter）
├── 一个新的错误码？
│   └── tools/api/api_errors.py（改源数据后重跑生成器，见 §2.4）
├── 一张新表？
│   └── database/migrations/V<n>__<说明>.sql（Flyway，禁止手改线上表）
└── 一个新的 App 页面？
    └── diewei-app/lib/features/<模块>/<x>_page.dart
```

---

## 10. 已知的工程债（阶段 5 遗留，写在这里以免被忘记）

| 项 | 影响 | 计划 |
| --- | --- | --- |
| `api`/`admin`/`worker` 只有 pom + 一个异常处理器，没有纵向切片 | 9 模块只有骨架，跑起来只有 `/actuator/health` | 阶段 6 第 1 批补认证纵向切片 |
| ArchUnit 的 AR-01/AR-07 用了 `allowEmptyShould(true)` | 对应包为空时规则不生效 | 阶段 6 域补齐后改回严格模式 |
| `app_user` 无 `email_verified` 列，`ck_app_user_status` 也无 `PENDING` | 「注册后需验证邮箱才能登录」无法表达，1105 永不触发 | 阶段 6 写注册用例时定夺（改 DDL 或改流程） |
| `UserSetting.extra`（JSONB）用 `String` 承载 | 无 TypeHandler，不能做 JSON 查询 | 有真实读路径时再引 |
| `docker compose` 的 `api`/`worker` 服务未实测启动 | 镜像构建流程未验证 | 阶段 7 集成测试前补 |
| `minio/minio` 镜像已下架，改用 `pgsty/silo` | 部署文档 §4 的镜像名已失效 | 阶段 8 部署前同步修订 |
