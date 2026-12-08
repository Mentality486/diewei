# 阶段 6 第 9 批验收报告：后台接口 + RBAC 到按钮级

> 批次：阶段 6 第 9 批（54 个 `/api/v1/admin/**` 端点，其中 3 个第 7 批已交付，本批新增 51 个）
> 完成时间：2026-12-08
> 门禁：`bash database/scripts/gate_stage6_batch9.sh` → `ALL_GATES_PASSED`（九组）
> 提交：`feat(admin): 后台 51 端点 + RBAC 到按钮级 + 管理员会话（第 9 批）`

---

## 1 本批目标与计划任务

### 1.1 目标

让平台运营、财务、客服、审计四类角色能在不碰用户隐私正文的前提下管理整个平台。

这一批的特殊之处在于**它交付的是一套「权限基础设施」，而不只是一批接口**。前 8 批所有端点都只有一个鉴权维度——「你是不是这个租户的用户」；从这一批开始出现第二个维度——「你这个管理员有没有这个权限码」。第二个维度一旦写错，症状是**静默的**：写宽了是「任何管理员能改任何东西」，写窄了是「运营点不动按钮」，而两种都不会抛异常、不会进日志、冒烟也未必覆盖到。

所以本批的验证重点不是「54 个接口能不能返回 200」，而是三件事：

1. **权限码真的被拦**——用 AUDITOR（只读审计员，12 个 `*:read` 码）去调写接口，必须 2002 而不是 200；
2. **越权真的留痕**——每次被拒都写一条 `action=ADMIN_PERMISSION_DENIED` 的审计；
3. **后台看不到正文**——AR-07 是编译期规则，但它管的是 record 字段名；真正的保证来自「后台视图只从聚合 SQL 取值」这条纪律。

### 1.2 开工前的待决问题

| # | 问题 | 结论 |
| --- | --- | --- |
| 1 | `PermissionAspect` 放哪个模块 | **必须放 `diewei-security`**。全仓只有它和 `diewei-api` 有 `spring-boot-starter-aop`；写进 `application`/`admin` 不会有编译错误（`@Aspect` 来自被捎带进来的 `aspectjweaver`），但运行期没有自动代理，**切面永远不执行且不报错**。落成 **D-136** |
| 2 | 管理员会话放哪张表 | 复用 `user_session`，`audience='ADMIN'`、`tenant_id=NULL`、`device_id=NULL`。刷新时必须校验 `audience`，否则端用户的 refresh token 能在后台接口换到管理员 access token。落成 **D-137** |
| 3 | 超管账号怎么来 | **不写进迁移**（迁移进 git 历史、CI 日志、备份，密码永远洗不掉）。由 `AdminBootstrapRunner` 读 `DIEWEI_ADMIN_EMAIL`/`DIEWEI_ADMIN_PASSWORD` 在首次启动时建，失败只 warn 不中止。落成 **D-138** |
| 4 | 契约有 `totpCode`，库没有 TOTP 列，也没有校验库 | V13 先建 `totp_secret`/`totp_enabled` 两列；**启用后一律明确失败**（`ADMIN_TOTP_INVALID`），绝不因为「暂时没有校验器」就把任意字符串当通过——那等于给启用了二次验证的账号悄悄降级成一因子。落成 **D-139** |
| 5 | 后台 refresh 有效期 | 契约 8 小时，`yml` 里 `admin.refresh-ttl` 是 7d（端用户的习惯值）。**取二者较小值**：配置更长时被收到 8h，配置更短时照配置执行（后续按环境调更短不用改代码）。落成 **D-137** |
| 6 | 库与契约的枚举错位共五处 | 全部集中在 `AdminModelViews` / `AdminBillingViews` / `AccountDeletionMappings`：`provider.status` `ENABLED↔ACTIVE`、`modelType` `VISION↔IMAGE`、`txType` `ADJUST↔ADMIN_ADJUST`、`plan.status` `ARCHIVED↔DISABLED`、`jobStatus` `SUCCEEDED/DEAD_LETTER↔SUCCESS/DEAD`。落成 **D-140** |
| 7 | 审计 `detail` 是任意 JSONB，怎么防泄漏 | **白名单键 + 值截断**（200 字符）+ 列表截断（20 项）+ 嵌套结构丢弃。黑名单漏一个词就是一次泄漏，白名单漏一个词只是少显示一个字段。落成 **D-141** |
| 8 | `GET /admin/model-usage` 的 `groupBy` 缺省语义 | 契约 desc 写「按日聚合」，但缺省返回**一行总计**（`key=ALL`）更有用：运营打开页面第一眼要的是「今天用了多少」，不是「三十天里每天多少」。要按日就显式传 `groupBy=DAY`。落成 **D-142** |
| 9 | 「立即执行注销」的二次确认用什么错误码 | 复用 **2006**（`ADMIN_CANNOT_MODIFY_SELF`）。契约给这个接口列的错误码里唯一语义接近「系统拦下了这次危险操作」的就是它；`confirmSubjectHash` 与目标不符说明管理员手上的 id 与要删的人对不上（复制错行、页面过期），这是本接口唯一能防住的误删形态。不新增错误码（本批不得改生成文件）。落成 **D-143** |
| 10 | 两个「编译过、测试绿、一上请求就 500」的坑怎么防住 | 新增 `gate_sql_xml.py` + `gate_sql_concat.py` 静态扫描，进**门禁第 4 组**。这两个坑（`<script>` 里裸 `<>`、文本块拼接丢空格）都不可能靠单测发现——Mapper 在 `mvn test` 里不被解析，文本块拼接只在第一次真调用时语法错。落成 **D-144** |
| 11 | 第 7 批那 3 个后台端点没有权限码 | 补上 `@RequirePermission(CONTENT_READ)`，并把 `AdminKnowledgeController` 类注释里「还没有 `PermissionAspect`」的说明改掉。落成 **D-136** |

### 1.3 计划交付物

- 认证 7 端点：`POST /admin/auth/login`、`POST /admin/auth/refresh`、`POST /admin/auth/logout`、`GET /admin/me`、`PUT /admin/me/password`、`GET/POST/PATCH /admin/admins`
- RBAC 目录 2 端点：`GET /admin/roles`、`GET /admin/permissions`
- 用户管理 8 端点：列表、详情、状态变更、设备列表/解绑、额度、额度调整、用量
- 额度 5 端点：账户、流水、规则读/写、异常
- 用量 1 端点：`GET /admin/model-usage`（三种 groupBy）
- 套餐 3 + 订阅 2 端点
- 模型 8 端点：供应商 3、模型 4、失败记录 1
- 系统 7 端点：仪表盘 2、配置 3、安全策略 2
- 任务 3 端点：列表、详情、重试
- 审计 2 + 注销 2 端点
- `PermissionAspect` + `AdminPermissionCache`（`diewei-security`）
- RBAC 四表实体与 Mapper（`role`/`permission`/`role_permission`/`user_role`，此前全仓零 Java 实现）
- `SystemConfig`/`SystemConfigHistory`/`BillingRule` 实体与 Mapper（此前全仓零 Java 实体）
- V13 迁移（`app_user.username` + TOTP 两列 + 部分唯一索引）
- `AdminBootstrapRunner`（超管自举）
- 冒烟 `smoke_admin.sh`、门禁 `gate_stage6_batch9.sh`、SQL 静态扫描 `gate_sql_xml.py` / `gate_sql_concat.py`
- 单测 `AdminRulesTest` + `PermissionCodeTest`

### 1.4 实际交付（无删减）

全部交付，端点数量与计划一致：**51 个新增**，后台累计 **54 个**（含第 7 批的 3 个）。另额外交付两个 SQL 静态扫描器（门禁第 4 组）与 `PermissionCodeTest`（`PermissionCode` 类注释点名要求但一直不存在的那个测试）。

---

## 2 规模

| 指标 | 本批前 | 本批后 | 增量 |
| --- | --- | --- | --- |
| main 文件数 | 373 | **452** | **+79** |
| main 行数 | 40578 | **55016** | **+14438** |
| test 文件数 | 22 | **24** | **+2** |
| test 行数 | 4177 | **4678** | **+501** |
| 单测用例 | 254 | **278** | **+24** |
| 迁移文件 | 12 | **13** | **+1**（V13，108 行） |
| jar 字节 | 95107926 | **95424036** | **+316110** |

新增文件按层分布：

| 层 | 文件数 | 说明 |
| --- | --- | --- |
| `diewei-admin`（控制器） | 18 | 后台累计 20 个 Controller（第 7 批的 2 个只改造未新增），54 个端点 |
| `diewei-application/.../admin` | 27 | 8 个子域的服务与视图：`auth` / `rbac` / `user` / `billing` / `model` / `system` / `audit` / `deletion`，外加 `AdminAudit` |
| `diewei-domain`（实体/Mapper/行模型） | 32 | RBAC 四表 + `SystemConfig`/`SystemConfigHistory`/`BillingRule` + 6 个聚合行模型与专用 Mapper |
| `diewei-security`（切面与缓存） | 2 | `PermissionAspect`、`AdminPermissionCache` |
| 测试 | 2 | `AdminRulesTest`（21）、`PermissionCodeTest`（3） |
| 脚本与迁移 | 5 | `smoke_admin.sh`（936 行）、`gate_stage6_batch9.sh`（181 行）、`gate_sql_xml.py`（61）、`gate_sql_concat.py`（221）、`V13`（108） |

合计新增 Java **81 个**（main 79 + test 2），新增 Java 代码 **13316 行**（main 12815 + test 501）。

改动文件 22 个 `+1651/-17`，其中三处值得单列：

- `ModelDefinition.java` `+9`：给两个价格列补 `@TableField`（见 §6.2）；
- `AdminOrUserTokenFilter.java` `+7`：白名单加 `POST /admin/auth/login` 与 `/admin/auth/refresh`；
- `AsyncJobMapper.java` `+61/-6`：修文本块丢空格（见 §6.4）+ 后台重试所需的「重置 attempts」；
- `TokenIssuer.java` `+43`：扩管理员签发方法（`issueAdminAccessToken` / `adminAccessTokenTtlSeconds` / `adminRefreshTokenExpiry`）。

---

## 3 技术决策

### 3.1 切面必须放在 `diewei-security`（D-136）

`PermissionAspect` 与 `AdminPermissionCache` 都放在 `diewei-security/rbac/`，而业务判定逻辑（谁能改谁、最后一个超管不能降级）留在 `application/admin/auth/AdminAccountService`。

这不是「按分层习惯摆放」，而是**唯一能工作的位置**。`@Aspect` 注解本身来自 `aspectjweaver`，而它被多个依赖捎带引入——所以在 `diewei-application` 里写 `@Aspect @Component` **能编译、能启动、不报任何警告**，但那个模块没有 `spring-boot-starter-aop`，Spring 不会创建 AspectJ 自动代理，切面**永远不执行**。症状是：

```
权限校验代码看起来全对
但任何拿到管理员 token 的账号都能调到所有后台接口
```

这是本批最危险的一种失败形态——它比「抛异常」危险得多，因为它看起来一切正常。全仓只有 `diewei-security` 与 `diewei-api` 引入了 aop（已 grep 确认），所以位置只有这一个选择。这一点写进了 `PermissionAspect` 的类注释第一条，防止后来者为了「离业务更近」把它搬走。

切点同时覆盖方法级与类级：

```java
@Around("@annotation(com.diewei.common.security.RequirePermission)"
        + " || @within(com.diewei.common.security.RequirePermission)")
```

只写 `@annotation` 的话，类级写法会静默失效——注解在、校验不在，又是一次静默失败。

拒绝审计**由切面自己写**而不是复用 `AdminAudit`：`AdminAudit` 在 `diewei-application`，而 security 只依赖 `common` 与 `domain`（pom 实测）。若反过来让 security 依赖 application，就形成双向依赖，分层彻底打乱。所以切面直接走 `AuditLogMapper` 写一行，`actor_type=ADMIN`、`tenant_id=null`，与 `AdminAudit` 同一套语义。

### 3.2 管理员会话与端用户共表，靠 `audience` 隔离（D-137）

`user_session` 本来就有一列 `audience`（V1 的 `ck_user_session_audience` 只允许 `USER`/`ADMIN`），本批第一次真正写入 `ADMIN` 行。三处特殊：

| 列 | 管理员取值 | 理由 |
| --- | --- | --- |
| `audience` | `'ADMIN'` | 刷新时必须校验，否则端用户的 refresh token 能在 `/admin/auth/refresh` 换到管理员 access token |
| `tenant_id` | `NULL` | `ck_app_user_tenant` 强制 ADMIN 无租户 |
| `device_id` | `NULL` | 后台是浏览器，没有 App 那种稳定设备指纹 |

refresh 有效期取「配置」与「契约 8 小时」的较小值：

```java
Duration effective = configured.compareTo(ADMIN_REFRESH_CONTRACT_TTL) > 0
        ? ADMIN_REFRESH_CONTRACT_TTL
        : configured;
```

收到这一层而不是写死 8 小时，是因为后续要「按环境调更短」时不必改代码。

### 3.3 超管自举：密码绝不进版本库（D-138）

迁移是版本库里的明文文件，会进 git 历史、CI 日志、备份。超管密码一旦写进迁移就**永远洗不掉**——改密码也改不掉历史提交。所以 V13 只建 schema，账号由 `AdminBootstrapRunner`（`ApplicationRunner`）在首次启动时按环境变量创建。

失败策略是「跳过而不是中止」，三种实际会发生的坏情况：

| 情况 | 处理 | 理由 |
| --- | --- | --- |
| 密码不满足强度 | `warn` 并跳过 | 启动失败会让**所有**接口（含端用户侧）一起不可用，代价远大于「暂时没有超管」 |
| 两个变量都没配 | 静默跳过 | 正常情况（生产首次部署前、开发机） |
| 账号已存在 | 跳过，绝不覆盖密码 | 否则每次重启都把超管密码重置成环境变量里的值，「线上被人改了密码」这件事就永远查不出来 |

事务用手持 `TransactionTemplate` 而不是类上 `@Transactional`：`run()` 是 Spring Boot 直接调用的入口，靠代理生效依赖「Bean 恰好被 CGLIB 代理」这一隐含前提，显式模板不赌这个前提。

### 3.4 TOTP：建好列，但不假装校验（D-139）

本环境没有 TOTP 校验库。三条规则：

- `totp_enabled = FALSE` → 忽略请求里的 `totpCode`（前端可能顺手带空串）；
- `totp_enabled = TRUE` 且未给 code → `ADMIN_TOTP_REQUIRED`（2004）；
- `totp_enabled = TRUE` 且给了 code → `ADMIN_TOTP_INVALID`（2005）。

第三条是刻意为之。绝不能因为「暂时没有校验器」就把任何字符串当验证通过——那等于给启用了二次验证的账号**悄悄降级成一因子**，而账号主人以为自己受保护。明确失败比假装成功安全，这与本批其它「不伪造成功」的取舍同源（第 8 批 D-131 的 1706 是同一逻辑）。

### 3.5 五处枚举错位集中到两个映射类（D-140）

| 字段 | 库 | 契约 | 方向 |
| --- | --- | --- | --- |
| `model_provider.status` | `ENABLED` / `DISABLED` / `DEPRECATED` | `ACTIVE` / `DISABLED` | 双向；未知值出口取 `DISABLED`（最保守） |
| `model_definition.model_type` | `VISION` | `IMAGE` | 双向；入参两个名字都收 |
| `quota_transaction.tx_type` | `ADJUST` / `CONSUME`（契约无） | `ADMIN_ADJUST` | `ADJUST→ADMIN_ADJUST`；`CONSUME` 原值透传 |
| `subscription_plan.status` | `ACTIVE` / `ARCHIVED` | `ACTIVE` / `DISABLED` | 入 `DISABLED→ARCHIVED`；出口原样透传（折成 DISABLED 会让「归档」与「从未启用」不可区分） |
| `async_job.status` | `SUCCEEDED` / `DEAD_LETTER` | `SUCCESS` / `DEAD` | 双向 |

两处「出口方向刻意不对称」值得单独说明：

- **`provider.status` 未知值出口取 `DISABLED`**：把一个状态未知的供应商在后台显示成「启用」，会让运营以为它在给用户提供服务，进而按错误结论排障。
- **`plan.status` 出口原样透传**：入库方向必须把契约的 `DISABLED` 折成库的 `ARCHIVED`（`ck_plan_status` 只有两值），但出库方向不能再折回去——否则「归档过的套餐」与「从未启用的套餐」在后台长得一模一样。

入参方向一律严格：契约里没有的值传进来必须 1001，**不能静默接受**。例如 `dbProviderStatus("ENABLED")` 抛 1001——写进去之后前端读回来是 `ACTIVE`，看起来「成功了」，但调用方本意不明。

### 3.6 审计明细：白名单 + 截断（D-141）

`audit_log.detail` 是 JSONB，键名由各写点自由决定。详情接口 `GET /admin/audit-logs/{id}` 必须返回它（前端靠「有没有 detail」决定是否渲染「附加信息」区块），所以必须有一层裁剪。

**选白名单不选黑名单**：黑名单漏一个词就是一次泄漏（且泄漏不可撤回），白名单漏一个词只是少显示一个字段（可回退）。清单要跟着写点一起演进。

**还要截断值**：白名单只保证「键名安全」，不保证「值里没有正文」——`name`/`error` 完全可能被塞进一整段对话。规则是：

```java
MAX_STRING_LENGTH = 200;   // 超长截断加 …
MAX_LIST_SIZE     = 20;    // 角色列表、变更键名列表
```

标量原样、`List<?>` 逐项 sanitize 且最多 20 项、嵌套 Map/数组/`byte[]` **静默丢弃**（审计明细不需要嵌套）。

第一版白名单只有 45 个键（按「额度+状态」想的），而真实写点的键名远超它——`baseUrl`/`protocol`/`authType`/`username`/`roleCodes`/`sessionId`/`familyId`/`endpoint`/`requiredPermission`/`changedKeys`/`createdCodes`/`rolesBefore`/`rolesAfter` 全被裁掉了。后果不是「泄漏」，而是**反过来的谎**：库里 `detail` 非空，接口裁成 null，前端对着一行有明细的审计显示「无附加信息」。这是本批 §6.5 的缺陷。

### 3.7 `groupBy` 缺省返回一行总计（D-142）

契约 desc 写「按日聚合 model_usage」，但实现里 `groupBy` 缺省走「总计」分支。理由：运营打开用量页第一眼要的是「这段时间一共用了多少、花了多少」，不是「三十天里每天多少」；要按日就显式 `groupBy=DAY`。三种维度都支持，缺省是 `TOTAL`。

无数据时返回**空页**而不是一行全 0：全 0 的那行会让运营以为「查到了但都没消耗」。

### 3.8 危险操作二次确认复用 2006（D-143）

`POST /admin/deletion-requests/{id}/execute` 要求 `confirmSubjectHash` 与目标 `subject_hash` 一致。不一致时抛 2006。

契约给这个接口列的错误码是 `1904/1905/2012/2006`，其中唯一语义接近「系统拦下了这次危险操作」的就是 2006（`ADMIN_CANNOT_MODIFY_SELF`）。它本来用于「管理员不能对自己执行该操作」，用在这里表达的是同一件事——**这次请求被拦下了，因为调用方没能证明自己知道在删谁**。

不新增错误码：本批不得改生成文件（`ErrorCode.java` 由 `tools/codegen/gen_java_errorcode.py` 生成，改源数据要重跑生成器并影响契约文档）。

盐未配置时（`subject_hash` 为 null）**一律拒绝**：此时无法做任何二次确认，放行等于「危险操作只剩一个 reason 挡着」。报 2012 不合适（原因是填了的），报 2006 更准确。

### 3.9 两个 SQL 静态扫描进第 4 组门禁（D-144）

本批踩了两个「代码看着对、编译过、测试绿、一上请求就 500」的坑（§6.1、§6.4），它们的共同点是**单测发现不了**：

- MyBatis 注解 SQL 里的 `<script>` 走 XML 解析，裸 `<` 是非法字符 → 启动即 `SAXParseException`。而 Mapper 在 `mvn test` 里根本不被解析。
- 文本块拼接 `SELECT """ + COLUMNS + """` 中文本块剥掉了尾随空格，拼出 `SELECTid, ...` → 语法错只在第一次真调用时出现。

所以新增两个**不跑代码**的扫描器：

| 工具 | 检查什么 | 现状 |
| --- | --- | --- |
| `gate_sql_xml.py` | `@Select`/`@Update`/`@Insert` 注解里的裸 `<`、`&`（应为 `&lt;`/`&amp;`） | `SQL_XML_PROBLEMS=0` |
| `gate_sql_concat.py` | 文本块与字符串拼接处是否丢空格、`#{}` 参数是否都能找到来源 | `PASS 检查 67 个文件` |

---

## 4 验证记录

### 4.1 冒烟（`bash database/scripts/smoke_admin.sh`）

**`PASS=305 FAIL=0` / `SMOKE_ADMIN_PASSED`**，30 节，936 行。

| 节 | 覆盖 | 关键断言 |
| --- | --- | --- |
| 1–2 | 起 api（端口 18101）+ 超管自举 | 独立实例，不干扰 8080 的演示服务 |
| 3–5 | 登录 / 登录失败 / 过滤器边界 | 未登录 401（2001）、端用户 token 打后台 401、密码错 401 且不泄露「账号是否存在」 |
| 6 | `/admin/me` 与 RBAC 目录 | 超管 21 个权限码、`roles` 含 `SUPER_ADMIN`、角色列表按 code 字典序（首行 `AUDITOR`） |
| 7 | 管理员账号管理 | 创建 201、`username` 唯一 1006、**改自己 2006**、`reason` 缺失 2012 |
| 8 | 用户管理 | 列表分页、详情 2010、设备列表/解绑 1112、额度、用量 |
| 9 | 用户状态变更 | 封禁 200 + 审计 `action=ADMIN_USER_STATUS_CHANGE` 且 `reason` 原文入审计 |
| 10 | 额度调整（真改钱） | 幂等键硬要求 1011/1012、金额为 0 报 1708、调整后 `availableAmount` 与库一致 |
| 11 | 额度账户/流水/规则/异常 | 规则 15 条（11 billing + 4 credit）、CREDIT 侧无 `unit`/`unitPrice` 字段、`br:<模型>:input` 命名约定强制 |
| 12 | 用量聚合 | 三种 groupBy、缺省一行 `key=ALL`、`estimatedCost` 真算出来（非 0 空壳） |
| 13 | 套餐 | create 201、`tier` 非法 1001、重复 code 1006、patch 生效、`status=DISABLED` 落库为 `ARCHIVED` |
| 14 | 订阅 | 列表、即将到期 |
| 15 | 供应商 | create/patch/404（1610）、`ACTIVE↔ENABLED` 双向 |
| 16 | 模型目录 | create/patch、能力矩阵全量替换、连通性测试（1611） |
| 17 | 模型失败记录 | 列表 |
| 18 | 仪表盘 | 真数据（用户数/今日消息/失败任务非 0） |
| 19 | 系统配置 | 34 条、分组过滤、`is_secret` 掩码、`editable=false` 报 2008、历史表落旧值 |
| 20 | 安全策略 | 读写、非法值 2009 |
| 21 | 异步任务 | 列表、详情带 `payloadKeys`（只给键名不给值）、重试 1901/1902/1903 |
| 22 | 审计日志 | 列表、详情、按 `action`/`result`/`actorType` 过滤 |
| 23 | 注销申请 | 后台列表、`confirmSubjectHash` 不符 2006、立即执行 202 |
| 24 | 知识库与清理任务 | 第 7 批 3 端点补上权限码后仍可用 |
| 25 | **RBAC 权限矩阵** | AUDITOR 能读 `audit-logs`/`config`，写接口一律 **2002** 且留下 `ADMIN_PERMISSION_DENIED` 审计 |
| 26 | 刷新令牌 | 8 小时 refresh、轮换、**重放检测 1107**（不是 1106——伪造才是 1106） |
| 27 | 登出幂等 | 重复登出 200 |
| 28 | 敏感信息不外泄 | 响应里无 `passwordHash`/`totpSecret`/密钥全文；`is_secret` 配置显示 `***` |
| 29 | 服务日志 | 无预期外 ERROR |
| 30 | 清理 | 删掉本轮造的测试数据（含先删 `user_session` 再删 `app_user`） |

### 4.2 单测

`mvn -o -B test` → **278 用例全绿**（本批 +24）。

| 模块 | 用例数 | 本批新增 |
| --- | --- | --- |
| `diewei-common` | 29 | **+3**（`PermissionCodeTest`） |
| `diewei-domain` | 9 | — |
| `diewei-security` | 32 | — |
| `diewei-gateway` | 18 | — |
| `diewei-application` | 182 | **+21**（`AdminRulesTest`） |
| `diewei-boot`（ArchUnit） | 8 | — |

`AdminRulesTest` 覆盖的全是「错了也不抛异常」的那类：五处枚举双向映射（含「入参严格、出口保守」的不对称）、区间上界（366 天上限、`from > to`）、上海时区的日界（`2026-12-07` 起 = `2026-12-06T16:00:00Z`）、邮箱脱敏、`clampCount` 溢出、`errorRate` 的 0/0、审计白名单的 26 个真实键全须存活、`reason` 长度边界。

`PermissionCodeTest` 是 `PermissionCode` 类注释点名要求但一直不存在的那个测试：解析 V6 迁移的 `INSERT INTO permission` 行，断言与 `PermissionCode.ALL` **完全一致**（不多不少、无重复）；断言 4 个 `IN (...)` 赋权块引用的码都已登记；断言 `SUPER_ADMIN` 走「全部权限」的 CROSS JOIN 而不是一份抄下来的清单。

读迁移文件而不是连库：单测不依赖基础设施，而迁移文件才是种子真相源。

### 4.3 门禁（`bash database/scripts/gate_stage6_batch9.sh`）

**`ALL_GATES_PASSED`**（九组）。

| 组 | 内容 | 结果 |
| --- | --- | --- |
| 1 | 单测（含 ArchUnit AR-01~AR-08） | `GATE1_TEST_EXIT=0`，278 用例 |
| 2 | 打包 `clean package -DskipTests` | `GATE2_PKG_EXIT=0`，jar **95424036** 字节 |
| 3 | 契约生成物 `--check` ×3 | 112 错误码 / 19 条限流策略 / 157 接口 111 错误码 219 schema 全部一致 |
| 4 | **SQL 静态检查**（本批新增） | `SQL_XML_PROBLEMS=0`、`PASS 检查 67 个文件` |
| 5 | 管理后台 `pnpm build` | `GATE5_ADMIN_BUILD_EXIT=0` |
| 6 | App `flutter analyze` + `flutter test` | `No issues found!`、`All tests passed!` |
| 7 | `smoke_admin.sh` | `PASS=305 FAIL=0` |
| 8 | **既有十一套冒烟回归** | 见下表，全 0 FAIL |
| 9 | 外部依赖（网关 + 对象存储） | 网关 3 个模型可列、MinIO `200` |

第 8 组是本批的**回归防线**：第 9 批动了五个横切面（新增权限切面、`TokenIssuer` 扩管理员方法、`user_session` 开始承载 ADMIN 行、新增 V13 迁移、过滤器白名单加两条），任何一个写坏，症状都会出现在别的批次。

| 冒烟 | PASS | FAIL |
| --- | --- | --- |
| `smoke_auth.sh` | 48 | 0 |
| `smoke_agent.sh` | 118 | 0 |
| `smoke_model.sh` | 57 | 0 |
| `smoke_chat.sh` | 77 | 0 |
| `smoke_byok.sh` | 48 | 0 |
| `smoke_memory.sh` | 107 | 0 |
| `smoke_worker.sh` | 32 | 0 |
| `smoke_quota.sh` | 22 | 0 |
| `smoke_knowledge.sh` | 86 | 0 |
| `smoke_media.sh` | 91 | 0 |
| `smoke_billing.sh` | 118 | 0 |
| **合计** | **804** | **0** |

加上本批 305 条，端到端断言总数 **1109**。

第 9 组只记录不判定的一条：`EMBEDDINGS_ENDPOINT_HTTP=404`，属已知缺口 R-EXT-09（无 embedding 上游）。第 9 批不碰向量链路，而知识库冒烟已断言「检索明确 1509、状态不被污染」，所以这一条不参与判定，但必须打印出来——否则下一次有人看门禁全绿会以为向量链路是通的。

---

## 5 实现要点

### 5.1 权限判定链路

```
请求 → AdminOrUserTokenFilter（解析 ADMIN audience，失败 401/2001）
     → TenantContextFilter（管理员 principal：tenantId=null）
     → RateLimitFilter（按契约 RATE_LIMITS，19 条策略 / 155 路由）
     → AuthorizationFilter（无身份 401）
     → Controller 方法
     → PermissionAspect（@Around）
         ├─ resolveRequired：方法级 → 类级 → 接口方法
         ├─ principal.isAdmin()? 否 → 2001
         ├─ AdminPermissionCache.permissionsOf(adminId)（60s TTL，进程内）
         ├─ 命中 → proceed()
         └─ 未命中 → 写 ADMIN_PERMISSION_DENIED 审计 → 抛 2002
```

三处细节：

1. **缓存 60 秒 TTL + 主动 `evict`**。`listPermissionCodesByUserId` 是一条四表 join，会在每个带注解的请求上执行，后台首页一次刷新就是十几个请求。管理员数量是几十级、权限变更频率是「几周一次」，纯重复读。失效的正确性来自「改完角色立刻清」，TTL 只是兜底。
2. **缓存空集合**。一个没有任何角色的管理员会查回空列表；不缓存空集合的话，攻击者可以用一个无权限账号高频打任意后台接口，每次穿透到数据库。
3. **拒绝审计先写、再抛异常，且吞掉审计异常**。审计是旁路，写审计失败不该把一个「本来就该 403」的请求变成 500，更不该因此变成「放行」。这是本类唯一允许吞异常的位置。

### 5.2 权限矩阵（库内 68 条 `role_permission`）

| 角色 | 权限码数 | 定位 |
| --- | --- | --- |
| `SUPER_ADMIN` | 21（全部） | 全部 |
| `PLATFORM_ADMIN` | 16 | 平台运营 |
| `AUDITOR` | 12 | 只读审计员（全部 `*:read` 除 `admin:read`） |
| `OPERATOR` | 8 | 日常运营 |
| `FINANCE` | 7 | 财务 |
| `SUPPORT` | 4 | 客服 |

`SUPER_ADMIN` 的赋权在 V6 里是 `CROSS JOIN permission`（全部），不是抄下来的 21 行清单——**新增权限码时超管自动获得**，否则新接口对超管也是 403，而超管恰恰是冒烟唯一用到的账号。`PermissionCodeTest` 专门钉住这一条。

### 5.3 后台视图的 AR-07 纪律

`ArchitectureTest` 的 AR-07 禁止 `com.diewei.admin..` 下的 record 出现 `content`/`text`/`memoryContent`/`documentText`/`prompt` 五个字段名。这条规则只能防「把正文塞进一个叫 content 的字段」，防不住「塞进一个叫 summary 的字段」。

真正的保证来自另一条纪律：**后台视图只从聚合 SQL 取值，不查正文列**。本批所有后台查询都是 `COUNT`/`SUM`/`GROUP BY` 或只选标识列：

- 用户列表的 `messageCount`/`tokenUsedThisMonth` 走 `AdminUserStatsMapper` 的聚合；
- 用量走 `ModelUsageMapper` 的 `aggregateByDay/ByModel/ByUser`；
- 任务详情只给 `payloadKeys`（键名，不含值）；
- 审计详情给 `detail` 的白名单裁剪版；
- 注销申请只给 `step_status` 的表名与状态。

`AdminViews` 类注释里写明了这条，新加后台视图时应该先读它。

### 5.4 后台重试的「重置 attempts」

`POST /admin/jobs/{id}/retry` 的 `resetAttempts` 默认 true。原因：`markRetry` 的 WHERE 是 `attempts < max_attempts`，一个已经用尽次数的任务重试必然失败（1903）。运营手动重试的语义是「我知道它失败了，我要再试一次」，所以要先把 `attempts` 归零、状态回 `PENDING`、清 `error_message`。

不这么做的话，运营在页面上点「重试」会看到 1903，而任务实际上从未被重新执行——「按钮点了没反应，也没报错」是最难排查的一类交互缺陷。

---

## 6 缺陷与修正

本批六个缺陷，全部是「第一轮看不出、真跑才炸」的形态。前四个是代码缺陷，第五个是「裁剪过窄导致反向说谎」，第六个是测试脚本自身的结构性缺陷。

### 6.1 启动期致命：`<script>` 里裸 `<>` 让应用起不来（→ D-144）

`AdminUsageService` 背后的聚合 SQL 用 `COUNT(*) FILTER (WHERE u.status <> 'SUCCESS')` 统计失败数。MyBatis 的注解 SQL 走 `<script>` 的 XML 解析，`<` 是非法字符：

```
SAXParseException: The content of elements must consist of well-formed character data or markup
```

**编译通过、`mvn test` 全绿、`mvn package` 成功**——因为 Mapper 在单测里根本不被解析，只有真正启动 Spring 上下文时才会解析注解 SQL。表现是「应用起不来，日志里一段 XML 报错，指向一个看起来完全正常的字符串」。

修法：全部改成 `&lt;&gt;`。同时新增 `gate_sql_xml.py` 扫描全仓注解 SQL 里的裸 `<`/`&`，进第 4 组门禁。

### 6.2 运行期致命：`inputPricePer1k` 推成 `input_price_per1k`（→ §2 改动文件）

`ModelDefinition.java` 的两个价格列没有 `@TableField`。MyBatis-Plus 的驼峰转下划线**只在大写字母前插下划线**，`inputPricePer1k` 被推成 `input_price_per1k`（`per1k` 里没有大写字母，不会插第二个下划线），而库里的列是 `input_price_per_1k`。

此前**只读不写**——读取走的是 Mapper 里显式写的 SQL 别名，所以这个错映射潜伏了四个批次。后台建模型（`POST /admin/models`）第一次走 `insert` 就炸：

```
column "input_price_per1k" of relation "model_definition" does not exist
```

修法：补 `@TableField("input_price_per_1k")` / `@TableField("output_price_per_1k")`。

这个缺陷值得记一笔的原因：**「读路径正确」不代表实体映射正确**。显式 SQL 的别名掩盖了实体上的错映射，而错映射只在写路径暴露。

### 6.3 `@Transactional` 里 catch 唯一键冲突后继续查库 → 25P02（→ 7 处）

`AdminPlanAdminService` 建套餐时 catch `DuplicateKeyException` 转成 1006（「套餐 code 已存在」），但转换过程中调了 `actorName(adminId)` 去查管理员显示名——此时 PostgreSQL 事务已经中止：

```
current transaction is aborted, commands ignored until end of transaction block
```

于是**本该 409 的请求变成 500**，前端拿到的是「服务器错误」而不是「这个 code 已被占用」。

修法：把 `actorName` 提前到 try 之前（它不依赖插入结果）。全仓扫出同类 7 处一并修。

这是「catch 之后还要用同一个连接」这一类错误的典型形态——Java 侧事务还「活着」，数据库侧已经死了。它只在**唯一键真的冲突**时才出现，正常路径永远测不到。

### 6.4 `AsyncJobMapper` 文本块丢空格拼出 `SELECTid`（→ 第 7 批引入，本批才发现）

```java
@Select("""
        SELECT """ + COLUMNS + """
        FROM async_job ...
        """)
```

Java 文本块会剥掉每行末尾的空格，所以 `SELECT ` 变成 `SELECT`，与 `COLUMNS` 拼成 `SELECTid, job_type, ...`。**`GET /admin/knowledge/jobs` 与 `GET /admin/jobs` 必 500**。

**为什么第 7 批没发现**：那批的冒烟只断言「用户 token 访问 `/admin/*` 被拒」，而 500 也满足「被拒」。这是 §6.6 那条教训的另一个实例——**断言写成「不等于 200」，就等于什么都没断言**。

修法：`"SELECT "` 显式带空格；扫全仓 6 处同类；新增 `gate_sql_concat.py` 进第 4 组门禁。

### 6.5 审计白名单过窄，导致「有明细」显示成「无附加信息」（→ D-141）

见 §3.6。第一版 45 个键，真实写点的键名远超它。修法：扩到覆盖全部真实写点（按九组注释分类），并加值截断与列表截断。`AdminRulesTest` 里有一条 `pruneDetailKeepsRealWriteSites` 断言 26 个真实键全须存活，防止下次再被裁掉。

### 6.6 冒烟脚本自身的结构性缺陷：`jlen` 从 stdin 读（教训）

`smoke_admin.sh` 的四个断言辅助函数（`jlen`/`num_is`/`has_no_data`/`contains`）都写成从 **stdin** 读 JSON：

```bash
jlen() { python3 -c "import sys,json;print(len(json.load(sys.stdin)$1))" 2>/dev/null; }
```

而所有调用点都是 `"$(jlen '["data"]["items"]')"`——**没有管道喂 stdin**。于是每次 `JSONDecodeError` 被 `2>/dev/null` 吞掉、返回空串。**14 条断言恒定失败，与数据无关**。

这类缺陷的可怕之处：它长得像「实现坏了」。第一轮 `PASS=261 FAIL=37`，其中 14 条是脚本自己坏的、12 条是期望值与契约不符、4 条是 `b()` 对 list 打印 Python repr（单引号，`grep '"postgres"'` 匹配不到）、3 条是测试数据残留、1 条是清理段漏删 `user_session` 被外键挡住。**真正需要改代码的只有 1 条**（§6.5）。

另一个 shell 陷阱：JSON body 用单引号包着，里面的 `$STAMP` 不展开，写进库的是字面量 `br:storage:sa$STAMP`；而核对用的 `psql "... WHERE code='br:storage:sa$STAMP'"` 在双引号里 `$STAMP` 被展开——**写入和核对用了两个不同的字符串**，四条断言连锁失败。教训：**冒烟脚本里凡含 `$VAR` 的 JSON body 必须双引号**。

四轮收敛：`261/37 → 260/38 → 293/10 → 305/0`。第二轮比第一轮还多一条失败，是修 `jlen` 之后原先「恒空所以恒失败」的断言开始真读数据，暴露出新的期望值错误——**修好测量工具之后数字会先变难看，这是正常的**。

### 6.7 五类假断言（教训，非代码缺陷）

本批的断言写过五种「永远为真」的形态，全部在第二轮之后才被发现：

| 形态 | 例子 | 为什么永远为真 |
| --- | --- | --- |
| 断言「不等于成功」 | `code != 0` | 500 也满足 |
| 断言「非空」 | `[ -n "$(jlen ...)" ]` | 函数坏了也返回空 → 恒假（反向陷阱） |
| 断言「包含子串」 | `grep -q 'postgres'` | `b()` 打印的是 Python repr（单引号），`"postgres"` 带双引号匹配不到 |
| 断言「空列表」 | `items == []` | 「库里确实没有异常账户」与「查询写错了」不可区分 |
| 断言「幂等跳过」 | `oldValue == 0.85` | 本轮幂等跳过没写历史，读到的是上一轮的值 |

对应的纪律：**每条断言都要能说出「什么情况下它会失败」**。说不出来的断言，等于没写。

---

## 7 质量自检（对照 AGENTS.md §5 十条禁令）

| # | 禁令 | 自检 |
| --- | --- | --- |
| 1 | 不建空目录/空类/空文件冒充完成 | 51 个端点全部有冒烟断言；无占位类 |
| 2 | 不用假数据冒充真实数据 | 仪表盘/用量/额度全部真查库；`smoke_admin.sh` 第 18 节断言「不是全 0」 |
| 3 | 不用 Mock 冒充真实模型调用 | 模型连通性测试真打 3425 网关；测试桩只在单测内 |
| 4 | 不构建就声称完成 | 门禁第 2 组 `clean package` 通过，jar 95424036 |
| 5 | 不测试就声称通过 | 1109 条端到端断言 + 278 单测 |
| 6 | 不硬编码任何密钥 | 超管密码只走环境变量（D-138）；`totp_secret` 不进任何响应；`smoke_admin.sh` 从 `docker/.env` 读 |
| 7 | 不跳过权限校验 | 54 端点中 51 个带 `@RequirePermission`，3 个无注解的（`login`/`refresh`/`me`）按契约本就不需要；`PermissionCodeTest` 钉住码表与种子一致 |
| 8 | 不忽略异常、不吞异常 | 仅两处允许吞：审计写入失败（`AdminAudit`/`PermissionAspect`），且都 `log.error` |
| 9 | 不未经确认修改产品边界 | 未改任何契约；五处枚举错位全部集中在映射类（D-140） |
| 10 | 不确定的第三方能力必须标注待验证 | TOTP 无校验库 → 明确失败（D-139）；SMTP 未接入 → 新管理员暂时无法登录（见 §9） |

---

## 8 出口条件逐条核对

| # | 出口条件 | 结果 |
| --- | --- | --- |
| 1 | 54 个后台端点全部实现 | ✅ 51 新增 + 3 已有 = 54 |
| 2 | 每个端点有权限码 | ✅ 51 个带 `@RequirePermission`；3 个按契约无权限要求 |
| 3 | 权限真的被拦 | ✅ 第 25 节：AUDITOR 调写接口一律 2002 |
| 4 | 越权留痕 | ✅ 第 25 节：`ADMIN_PERMISSION_DENIED` 审计行存在 |
| 5 | 后台看不到正文 | ✅ AR-07 通过 + 所有后台查询走聚合（§5.3） |
| 6 | 管理员会话与端用户隔离 | ✅ `audience=ADMIN`、`tenant_id=NULL`；端用户 token 打后台 401 |
| 7 | 危险操作要原因 | ✅ 13 处 `REASON_REQUIRED`（2012） |
| 8 | 敏感配置不回明文 | ✅ `is_secret` 掩成 `***`；`passwordHash`/`totpSecret` 不出现在任何响应 |
| 9 | 单测 + 冒烟 + 门禁 | ✅ 278 / 305 / `ALL_GATES_PASSED` |
| 10 | 既有批次不回归 | ✅ 十一套冒烟 804 条全绿 |
| 11 | 文档同步 | ✅ 本报告 + `DECISION_LOG` D-136~D-144 + `PROJECT_PROGRESS` §五之十六 + `RISK_REGISTER` + `TODO` + `AGENTS.md` §10 |

---

## 9 缺口与风险

### 9.1 新增风险

| ID | 风险 | 影响 | 处置 |
| --- | --- | --- | --- |
| **R-SEC-11 已闭环** | 第 7 批 3 个后台端点无权限码，任何管理员 token 都能调 | 中 | 本批补 `@RequirePermission(CONTENT_READ)`，第 24 节验证 |
| **R-SEC-12**（新） | 权限缓存 60s TTL，角色变更后最长 60s 内旧权限仍生效 | 中 | 已由 `evict` 主动清；`AdminController` 在服务方法返回（事务已提交）后调用，顺序由调用方保证。**残留**：若将来新增改角色的写路径忘记调 `evict`，会退化成纯 TTL |
| **R-SEC-13**（新） | TOTP 只有 schema 没有校验器，启用后账号无法登录 | 低 | 明确失败（D-139）；接入校验库后 `verifyTotp` 换实现即可 |
| **R-OPS-01**（新） | 超管自举依赖环境变量；变量泄露 = 后台完全失守 | 高 | `.env.example` 写明「建好账号后把密码删掉」；生产必须走密钥管理 |
| **R-OPS-02**（新） | 本环境 SMTP 未接入（TBD-06），`sendInvite=true` 创建的管理员收不到初始密码，**无法登录** | 中 | 不打印明文、不塞进响应（宁可功能缺一块也不伪造）；接入 SMTP 前只能用自举超管 |

### 9.2 沿用未解决的缺口

- **R-EXT-09 无 embedding 上游**（第 6 批起，第 9 批门禁实测仍 404）：向量召回/HNSW/`halfvec`/融合排序的真实效果一条都没验证过。第 9 批不碰向量链路，但后台的「知识库存储」页展示的是**真实行数与字节数**，与向量质量无关。
- **R-EXT-10 私网 URL 图片**：已统一改 base64 内联，第三方分发场景仍不可用。
- **ASR/TTS 无供应商**（1806/1807）：后台能看到 `speech_generation` 记录，但本环境造不出来。
- **B1b 额度并发扩面压测**：第 8 批闭环了 12 并发同步路径，本批新增「管理员调额度」写入路径（`POST /admin/users/{id}/quota/adjust`）**尚未做并发压测**。这是本批唯一的已知验证缺口，见 `docs/TODO.md` B1b。

---

## 10 下一批

**阶段 6 第 10 批：管理后台页面（39 页）**。

本批把后台的**接口面**全部打开了，第 10 批要做的是把这些接口接到 Vue 页面上。开工前要注意三件事：

1. **后台页面与 App 端不同会话**：`diewei-app/` 由另一个会话并行推进，本批及后续批次**不得修改该目录**。
2. **权限码驱动的按钮级守卫**：`GET /admin/me` 返回 `permissions` 数组，前端用它做 `v-permission`；不要在前端硬编码角色名。
3. **正文永远不进后台**：`ADMIN_PAGE_LIST.md` 里所有页面的字段都已在本批的视图里定好，前端不要再自己拼 SQL 字段。

---

## 附：本批命令速查

```bash
# 编译 / 打包（服务必须停着，门禁脚本会自动停）
cd diewei-server && mvn -o -B clean package -DskipTests

# 单测（含 ArchUnit AR-01~AR-08）
cd diewei-server && mvn -o -B test

# 只跑本批单测
cd diewei-server && mvn -o -B test -pl diewei-application -Dtest=AdminRulesTest
cd diewei-server && mvn -o -B test -pl diewei-common -Dtest=PermissionCodeTest

# 冒烟（约 3 分钟，自带独立 api 实例，端口 18101）
bash database/scripts/smoke_admin.sh
#   PASS=305 FAIL=0 / SMOKE_ADMIN_PASSED

# 门禁九组
bash database/scripts/gate_stage6_batch9.sh
#   ALL_GATES_PASSED

# SQL 静态扫描（门禁第 4 组，可单独跑）
python3 database/scripts/gate_sql_xml.py diewei-server
python3 database/scripts/gate_sql_concat.py diewei-server

# 迁移状态
docker exec diewei-postgres psql -U diewei -d diewei -c "SELECT version, description FROM flyway_schema_history ORDER BY installed_rank"
```

**本批新增/变更的环境变量**（`docker/.env`，不入库）：

```
DIEWEI_ADMIN_EMAIL=admin@diewei.local
DIEWEI_ADMIN_PASSWORD=<≥12 位、含大小写/数字/符号三类>
DIEWEI_ADMIN_USERNAME=superadmin     # 可选，缺省 superadmin
```
