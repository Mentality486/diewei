# 阶段 6 第 1 批验收报告 · 认证纵向切片

| 项 | 内容 |
| --- | --- |
| 阶段 | **阶段 6 / 模块开发 / 第 1 批（认证纵向切片）** |
| 报告编号 | DW-RPT-P6-B1 |
| 报告日期 | 2026-12-03 |
| 执行主体 | DIEWEI 研发执行 Agent |
| 上游门禁 | 阶段 5 已完成（`docs/05-engineering/STAGE5_ACCEPTANCE_REPORT.md`，六道门禁全绿） |
| 最终判定 | **通过**（20 个端点真跑通过，五组门禁全绿，冒烟 36/36） |

---

## 1. 批次目标与计划任务

### 1.1 目标

阶段 5 立起来的 9 个 Maven 模块里，`api` 模块当时只有 1 个文件。本批要打通**第一条真实纵向切片**：
`HTTP → Controller → Service → Mapper → PostgreSQL / Redis`，用认证这条最短、最完整的链路把整条栈验证一遍。

选择认证而不是「更简单」的某个 CRUD，理由是它同时压到本项目的四类难点：

| 难点 | 在认证里的体现 |
| --- | --- |
| 事务边界 | 登录失败必须「累加计数后抛 401」，同事务会回滚掉计数 |
| 并发 | 同设备连点两次登录不能撞唯一键；同邮箱并发注册只能成一次 |
| 安全语义 | 不区分「邮箱不存在」与「密码错」；重发验证码无论邮箱是否存在都返回成功 |
| 缓存与状态 | 验证码 10 分钟、锁定 15 分钟、重发冷却 60 秒，全部依赖 Redis TTL |

### 1.2 本批必须回答的 6 个问题

| 编号 | 问题 | 结论落点 |
| --- | --- | --- |
| Q1 | 阶段 5 遗留的「`email_verified` / `PENDING` / `1105` 三方互斥」怎么定夺 | §3.1 D-056：新增独立列，`status` 不再承担验证状态 |
| Q2 | 契约里 20 个端点，DTO 逐字段对得上吗 | §5 逐端点核对，发现并修正 6 处偏差 |
| Q3 | 事务边界到底怎么切，`@Transactional` 够用吗 | §3.2 D-060：`AuthTx` 独立 Bean + `REQUIRES_NEW` |
| Q4 | PATCH 的「不传 / 传 null」三态，Java 里怎么表达 | §3.3 D-059：自定义 `PatchField<T>` |
| Q5 | 编译通过与单测通过，等于能跑吗 | §6.1 **不等于**——首轮冒烟 `PASS=4 FAIL=32`，暴露 3 个只有真打库才出现的缺陷 |
| Q6 | 真实链路端到端通不通 | §4.2 冒烟 36 条断言全绿，落库数据逐条核对 |

### 1.3 计划交付物

| # | 交付物 | 状态 |
| --- | --- | --- |
| 1 | `V7__auth_slice_support.sql`（`email_verified` + `mail_send_log`） | ✅ 91 行，空库 V1–V7 一次通过 |
| 2 | 认证 13 + 资料 4 + 设备 3 = 20 个端点 | ✅ 全部真跑 200/201 |
| 3 | application 层 `AuthService` / `AuthTx` / `MeService` / `DeviceService` | ✅ 共 1997 行 |
| 4 | 端口 4 个 + 实现 4 个 | ✅ `TokenIssuer` / `MailSender` / `ExpiringStore` / `PasswordHasher` |
| 5 | 单测 | ✅ 23 个用例（另 ArchUnit 8 个） |
| 6 | 冒烟脚本 + 门禁脚本 | ✅ `smoke_auth.sh` / `gate_stage6_batch1.sh` |
| 7 | 本验收报告 | ✅ 本文件 |

---

## 2. 实际完成内容

### 2.1 代码规模（`git status` 与 `cloc` 实测）

| 分类 | 文件 | 行数 | 内容 |
| --- | --- | --- | --- |
| `diewei-common` | 29 | 2396 | 端口 4、`PatchField`、工具 4（`Sha256`/`OpaqueTokens`/`Emails`/`Passwords`）、`BizException`/`ApiResponse`/`TenantContext`/`TenantPrincipal`、枚举 8 |
| `diewei-domain` | 26 | 1752 | 实体 10（新增 `UserDevice`/`UserSession`/`CreditRule`/`Subscription`/`MailSendLog`/`AuditLog`）、Mapper 11、`MessageStateMachine` |
| `diewei-security` | 11 | 854 | `JwtTokenProvider`/`JwtTokenIssuer`/`Argon2PasswordHasher`/`RedisExpiringStore`、3 个过滤器、`SecurityConfig` |
| `diewei-application` | 23 | 1997 | `AuthService`(727) / `AuthTx`(273) / `MeService` / `DeviceService` + 14 个 view record |
| `diewei-api` | 17 | 813 | 3 个 Controller（20 端点）+ 12 个 DTO + `Identity` + `GlobalExceptionHandler` |
| `diewei-gateway` | 4 | 342 | 阶段 5 遗留，本批未动 |
| `diewei-boot` | 1 | 30 | 启动类（本批补 `@MapperScan`） |
| **main 合计** | **111** | **8184** | |
| **test** | **4** | **487** | `ArchitectureTest` + `PatchFieldTest` + `PasswordsTest` + `MessageStateMachineTest` |

本批新增/修改（`git status --porcelain`）：**改 8 个、新增 68 个** Java 文件，加 1 个迁移 + 3 个正式脚本。

### 2.2 迁移 `V7__auth_slice_support.sql`

**第一部分：`app_user` 增列**

```sql
ALTER TABLE app_user ADD COLUMN email_verified BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE app_user SET email_verified = TRUE WHERE status = 'ACTIVE' AND deleted_at IS NULL;
CREATE INDEX ix_app_user_unverified ON app_user (created_at)
    WHERE deleted_at IS NULL AND email_verified = FALSE;
```

第二条回填是**升级兼容**：不加的话，升级当天所有存量用户都被「未验证」拦在门外。

**第二部分：新增 `mail_send_log`**（12 列 / 4 约束 / 2 索引）

关键约束与它的理由：

```sql
CONSTRAINT ck_mail_log_provider CHECK (provider <> 'LOG' OR send_status = 'SKIPPED')
```

开发态的 `LoggingMailSender` 只打日志、没有真实投递。若这类记录混进 `SENT`，「用户说没收到邮件」的排查从第一秒就会错。

**刻意不存**验证码与重置链接明文——本表的读者是客服与运维，不该拿到能接管账号的凭证。

### 2.3 端点清单（20 个，与契约逐条对齐）

| 分组 | 端点 | 事务/幂等特性 |
| --- | --- | --- |
| 认证 | `POST /auth/register` | 六表同事务；幂等靠 `ux_app_user_email` |
| | `POST /auth/verify-email` | 一次性；同码最多 5 次；重复验证视为成功 |
| | `POST /auth/resend-verification` | 60 秒冷却 + 每日 5 次；邮箱不存在也返成功 |
| | `POST /auth/login` | 非幂等；失败计数走 `REQUIRES_NEW`；连续 5 次锁 15 分钟 |
| | `POST /auth/refresh` | 轮换；重放吊销整族（1107） |
| | `POST /auth/logout` | 幂等；`allDevices` 分支 |
| | `POST /auth/forgot-password` | 60 秒冷却；邮箱不存在也返成功 |
| | `POST /auth/reset-password` | 令牌一次性；成功后吊销全部会话 |
| | `PUT /auth/password` | 保留当前会话，踢掉其它 |
| | `GET /auth/sessions` | 只读 |
| | `DELETE /auth/sessions/{id}` | 幂等；不能吊销当前会话 |
| | `DELETE /auth/sessions` | 幂等 |
| 资料 | `GET /me` | 聚合 user/profile/settings/quota/subscription |
| | `PATCH /me/profile` | 三态补丁 |
| | `GET /me/settings` | 只读 |
| | `PATCH /me/settings` | 三态补丁 + 区间校验 |
| 设备 | `POST /devices` | 按指纹 upsert（201） |
| | `GET /devices` | 未吊销按 `last_active_at DESC` |
| | `DELETE /devices/{id}` | 先吊会话再吊设备；幂等 |

---

## 3. 四个技术决策

### 3.1 D-056 邮箱验证状态用独立列，`status` 只表达生命周期

阶段 5 登记的「三方互斥」是真实冲突：

- `app_user` 没有 `email_verified` 列，验证状态只能由 `status` 表达；
- 但 `ck_app_user_status` 只允许 `ACTIVE/LOCKED/DISABLED/PENDING_DELETION`，**没有 `PENDING`**；
- `API_SPEC.md:132` 说注册即 `ACTIVE`，`:150` 要求 verify-email「成功后置 `status='ACTIVE'`」，`:186` 又要求登录在未验证时返回 `1105`。

三者无法同时成立。定夺为**新增独立布尔列**，三条理由：

1. 契约的 `UserBrief` 本来就有 `emailVerified: boolean`（`api_schemas.py:291`），独立列是它的自然落点；
2. `status` 若塞进 `PENDING`，登录判定就要猜「PENDING 是等验证还是等审核」，而 `LOCKED/DISABLED/PENDING_DELETION` 三者都是「不能登录」，语义被污染；
3. 验证状态是**事实**，账号状态是**策略**；混在一列后想改策略得先改事实。

**代价**：`API_SPEC.md:150` 的措辞现在与实现不一致。已登记 `TODO.md`，修订需改 `tools/api/api_endpoints.py` 后重跑生成器（不能手改四份产物）。

### 3.2 D-060 `AuthTx` 独立 Bean，失败计数与会话吊销走 `REQUIRES_NEW`

这是本批最容易写错的地方。如果按直觉在 `AuthService.login` 上标 `@Transactional`：

```java
// 错写法
@Transactional
public LoginView login(...) {
    if (!passwordMatches) {
        userMapper.incrementFailure(userId);   // ① 计数 +1
        throw new BizException(UNAUTHENTICATED); // ② 抛异常
    }
}
```

② 一抛，事务回滚，① 的计数**一起被撤销**。结果是：**连续 5 次锁定永不触发**，攻击者可以无限尝试。
`refresh` 的重放检测同理：吊销整族后抛 1107，若同事务回滚，等于把刚做的止血撤掉。

所以：

- `recordLoginFailure / recordLoginSuccess / revokeFamily / revokeSession / revokeAllOfUser / updatePasswordHash / markEmailVerified / logAudit / logMail` 全部 `@Transactional(REQUIRES_NEW)`；
- `createAccount / createSession / rotateSession` 用普通 `@Transactional`（账号创建六表必须同生同死；轮换必须原子，否则「吊销旧成功、插入新失败」会让用户在刷新途中被静默登出）；
- 这些方法必须放在**另一个 Bean**里：`@Transactional` 靠代理生效，同类自调用不走代理，注解只是装饰。

审计日志还有一个额外要求：**必须吞异常**。安全红线要求敏感操作进 `audit_log`，而这些动作通常以业务异常收场；同事务会让审计随回滚消失——**最该被审计的失败尝试，恰好一条都记不下来**。

### 3.3 D-059 PATCH 三态用自定义 `PatchField<T>`

契约要求「只传要改的字段；`null` 表示清空，不传表示不改」。Java 里没有现成表达：

| 方案 | 为什么不成立 |
| --- | --- |
| `String` | Jackson 把「缺省」与「显式 null」都映射成 `null` |
| `Optional<String>` | 缺省参数同样得到 `Optional.empty()`；record 规范构造器不接受直接落 `Optional` |
| `JsonNullable`（openapi-generator） | 引入一个只为 PATCH 存在的三方注解包，且与 `springdoc` 的 schema 生成互相干扰 |

自研 `PatchField<T>`（`cleared()` / `of()` / `value()` / `isCleared()` / `orElse()`）。**三处必须重写**，每一处都是踩过才知道：

1. 内嵌 `Deserializer` 必须 `public`——Jackson 反射实例化，包私有的会在**运行期**抛 `IllegalAccessException`，编译期完全发现不了；
2. 必须重写 `getNullValue`，否则显式 `null` 不进 `deserialize`；
3. **必须重写 `getAbsentValue` 返回 `null`**——Jackson 对 record 规范构造器的「参数缺席」走 `PropertyValueBuffer._findMissing` → `deser.getNullValue(...)`。只重写 `getNullValue` 会让「不传」与「传 null」压成同一个 `cleared()`。

第 3 条的实测表现见 §6.1 缺陷三。

### 3.4 D-061 端口接口放 `common`，实现放各子模块

最初把 `TokenIssuer` 等接口写在 `diewei-application`（主调用方在那里），结果是接口与主要实现同模块、单测无法替换、依赖方向自引用。改为 `com.diewei.common.port` 后方向是 `application → common ← security`，与已有的 `ModelGateway` 一致。

`PasswordHasher` 刻意只暴露 `encode` / `matches`，**不暴露算法参数**：Argon2 参数（memory/iterations/parallelism）错了是安全事故，不该由业务代码决定。`matches` 在入参为 null 或哈希无法识别时**返回 false 而非抛异常**（历史哈希迁移后应表现为「登录失败」而不是 500）。

---

## 4. 验证记录

### 4.1 五组门禁（`bash database/scripts/gate_stage6_batch1.sh`）

| # | 门禁 | 命令 | 结果 |
| --- | --- | --- | --- |
| 1 | 单元测试 | `mvn -o -B test` | **31 用例全绿**：`PatchFieldTest` 5 / `PasswordsTest` 12 / `MessageStateMachineTest` 6 / `ArchitectureTest` 8 |
| 2 | 打包 | `mvn -o -B clean package` | jar **64,582,798 字节（61.6 MB）** |
| 3 | 生成器一致性 | `gen_java_errorcode.py --check` + `gen_openapi.py --check` | `[OK] 112 个业务码一致`；`✅ 155 个接口 / 111 个错误码 / 217 个 schema 一致` |
| 4 | 后台构建 | `pnpm build` | `✓ built in 4.08s` |
| 5 | App 静态检查与测试 | `flutter analyze` + `flutter test` | `No issues found!` + `+2: All tests passed!` |

**两个 Maven 阶段必须分开验**：ArchUnit 的 AR-01~AR-08 在 `mvn test` 与 `mvn clean package` 下依赖形态不同（兄弟模块分别是 `target/classes` 目录与 jar），阶段 5 踩过「`mvn test` 绿而 `clean package` 红」的坑。

### 4.2 真实链路冒烟（`bash database/scripts/smoke_auth.sh`）

**36 条断言，36 通过。** 真打 PostgreSQL + Redis，不是 mock。

| 阶段 | 实测结果 |
| --- | --- |
| 注册 | 201，`{"userId":5,"tenantId":7,"needEmailVerify":true,"verifyExpiresIn":600}` |
| 重复注册 | `1101` |
| 弱密码 | `1001`（DTO `@Size` 先命中，见 §5 偏差 1） |
| 未验证登录 | `1105 "请先完成邮箱验证"` |
| 错误密码 / 不存在邮箱 | **均 `1002`**（不区分） |
| 未登录 `/me` | 401 |
| 登录 | access JWT：`exp-iat=900`，claims 含 `tid:7` / `did` / `sid:10`；`expiresIn:900`、`tokenType:"Bearer"` |
| `/me` | `settings` 全字段（`themeMode:"SYSTEM"`/`fontScale:1.00`/`memoryConfirmThreshold:0.750`/`contextMessageLimit:20`）；`quota.token.totalGranted=500`、`availableAmount=500`；`planCode:"FREE"` |
| 刷新 | 轮换成功 |
| **重放旧票** | `1107` |
| **重放后新票** | `1106`（整族已被吊销） |
| 会话列表 | `items[0].current=true` |
| 吊销当前会话 | `1006` |
| 改资料 | `nickname="小冒"` |
| 设置越界 | `1001` |
| 改设置 | `themeMode:"DARK"` |
| 设备注册 | 201，id=10 |
| 解绑 / 重复解绑 | 200 / 200（幂等） |
| 登出后刷新 | `1106` |
| **落库核对** | `user=1`、`session_rows=4`、`audit_rows=27`、`quota_tx=5` |

`quota_tx=5` 与 `500 tokens` 同时成立，证明注册赠送走的是 `credit_rule.cr:signup` 而不是硬编码（D-062）。

### 4.3 迁移验证（`bash database/scripts/check_migrations.sh`）

在 `diewei-pg-verify`（`pgvector/pgvector:pg16`，端口 55432）上新建空库跑 V1–V7：**逐个 OK，无一 FAIL**。反例测试 `INSERT ... provider='LOG', send_status='SENT'` 被 `ck_mail_log_provider` 拒绝（约束真实生效）。表数 V1–V6 = 125 / V1–V7 = 126（逻辑表 63 → 64）。

---

## 5. 对照契约时修正的 6 处偏差

| # | 最初的猜法 | 契约原文 | 偏差性质 |
| --- | --- | --- | --- |
| 1 | 弱密码返回 `1102` | `@Size(min=10)` 在 DTO 层先命中返回 `1001`；`1102` 只规定规则不规定码 | **不是缺陷**，两者都在契约内。冒烟断言改为接受二者 |
| 2 | `ChangePasswordRequest` 用 `currentPassword` | 字段名是 **`oldPassword`**（`api_schemas.py:315`） | 契约写死，猜错就是 400 |
| 3 | `SessionDto.deviceId` 是设备记录主键 | 是**设备指纹串**；吊销接口收的才是会话主键 | 二者都是 Long 形态的字符串，猜错不会编译报错 |
| 4 | 登录响应用 `{"tokens": {...}}` 嵌套 | 令牌**平铺**在 `LoginResponse` 顶层（`api_schemas.py:283`） | 前端按嵌套解析会全部 `undefined` |
| 5 | `DeviceDto.current` 由服务端标记 | 用**本次请求的 token 指纹**比对得出 | 逻辑正确但实现细节容易漏 |
| 6 | 会话列表外的「全部会话」是另一路径 | `DELETE /auth/sessions` 与 `/sessions/{id}` 是**两个不同端点** | `allDevices` 是 logout 的参数，不是 sessions 的参数 |

**6 处没有一处是契约写错，全部是理解偏差。** 与阶段 5 的结论一致：写代码时对照契约的成本，远低于上线后前后端各按自己理解实现再对账。

---

## 6. 本批暴露并修掉的 3 个真实缺陷

首轮冒烟 `PASS=4 FAIL=32`。三个缺陷的共同点是：**编译通过、单测通过、`mvn package` 通过，一个都没拦住。**

### 6.1 缺陷一：Lombok 与手写 getter 冲突（致命）

```
org.apache.ibatis.reflection.ReflectionException: Illegal overloaded getter method
with ambiguous type for property 'emailVerified' in class
'com.diewei.domain.user.entity.AppUser'.
```

- **根因**：`@Getter` 为 `Boolean emailVerified` 生成 `getEmailVerified()`，我另写 `isEmailVerified()`。同属性两个返回类型不同的 getter，MyBatis **拒绝该实体的全部映射**（不是警告，每次插入都 500）。
- **修法**：改名 `hasVerifiedEmail()`。`AuthService` 5 处 + `MeService` 1 处同步改。
- **为什么单测没拦**：单测用的是 `PatchField` / `Passwords` / `MessageStateMachine`，都不碰 ORM。ArchUnit 只看包依赖，看不到 JavaBeans 规范。

### 6.2 缺陷二：jsonb 列写 `String` 被 PG 拒

```
column "detail" is of type jsonb but expression is of type character varying
```

`audit_log.detail` 与 `user_setting.extra` 都是 `JSONB`，实体字段是 `String`，JDBC 直接绑 `varchar` 被 PG 拒绝。这个异常还被 `AuthTx.logAudit` 的 try/catch 吞掉，表现是「审计一条不写、业务看起来正常」。

- **修法**：新建 `JsonbStringTypeHandler extends BaseTypeHandler<String>`，`ps.setObject(i, param, Types.OTHER)`。
- **为什么不用 `PGobject`**：`postgresql` 驱动在本模块是 runtime 作用域，不该在编译期依赖驱动 API；`Types.OTHER` 让 PG 按目标列类型自行转换。
- **必须配 `@TableName(autoResultMap = true)`**，否则 MyBatis-Plus 忽略 `@TableField(typeHandler=...)`。

### 6.3 缺陷三：PATCH 三态失效（最隐蔽）

现象：`PATCH /me/settings` 只传 `{"themeMode":"DARK"}` → `1001 "fontScale 须在 0.85~1.50 之间"`。

缺席字段被当成了「清空」。根因见 §3.3 第 3 条。修法：`Deserializer` 补 `getAbsentValue` 返回 `null`。补了单测 `absentStaysNull` 锁死这条语义。

### 6.4 三条教训

1. **编译通过 + 单测通过 ≠ 可跑。** 涉及 ORM 映射与列类型的地方，必须真打一次库。
2. **吞异常的代码最容易掩盖问题。** `logAudit` 的 try/catch 本意是「审计失败不该让登录失败变 500」，但它同时把「审计一条都没写」藏了起来。冒烟脚本的 `audit_rows=27` 这条断言就是为了把它逼出来。
3. **框架的「缺省值」语义要查文档验证，不能靠直觉推。** `getNullValue` 与 `getAbsentValue` 是两个不同的钩子，直觉只会让人重写前者。

---

## 7. 质量自检（对照 `AGENTS.md` §5 十条禁令）

| # | 禁令 | 本批执行情况 |
| --- | --- | --- |
| 1 | 不建空目录/空类/空文件冒充完成 | 68 个新文件全部有实现与调用方；无占位类 |
| 2 | 不用假数据冒充真实数据 | 冒烟是真实 HTTP + 真实 PG/Redis；报告中的数字全部来自实测输出 |
| 3 | 不用 Mock 冒充真实调用 | 无 mock。`LoggingMailSender` 是**真实实现**（开发态投递策略），且通过 `isDeliverable()` 明确自报「不可投递」，写入 `mail_send_log` 时 `send_status=SKIPPED` |
| 4 | 不构建就声称完成 | `mvn clean package` + `pnpm build` + `flutter analyze` 全跑过 |
| 5 | 不测试就声称通过 | 31 个单测 + 36 条冒烟断言全部实跑 |
| 6 | 不硬编码密钥 | 冒烟脚本从 `docker/.env` 读取后 export；代码中无密钥字面量 |
| 7 | 不跳过权限校验；不信任前端传 tenant_id | 20 个端点中 12 个需要登录；`tenant_id`/`user_id` 一律从 `TenantContext`（由 JWT claims 填充）取，无一处从参数取 |
| 8 | 不忽略/不吞异常 | **两处刻意吞异常已写理由**：`logAudit` / `logMail`（审计写失败不该改业务结果），且都 `log.error` 留痕。其余全部上抛或转业务码 |
| 9 | 不未经确认修改产品边界 | 未改产品边界；D-056 是阶段 5 明确移交本批定夺的 |
| 10 | 不确定的第三方能力标注待验证 | SMTP 通道仍标 TBD-06；`mail_send_log` 让「未接入」可审计，但未解决 |

**额外自检**：

- 无 `RuntimeException` 裸抛（业务失败一律 `BizException` + `ErrorCode`）。
- SQL 全部 `#{}` 参数化，无字符串拼接。
- 时间全部 UTC，`Clock` 从容器注入（`TimeConfig`），便于测试。
- 迁移只增不改（V7 新建，未动 V1–V6）。

---

## 8. 批次出口条件逐条核对

| # | 条件（`PROJECT_PROGRESS.md` §七 7.1 单批 DoD） | 状态 | 证据 |
| --- | --- | --- | --- |
| 1 | `mvn clean package` + `mvn test` 两个阶段都过 | ✅ | §4.1 第 1、2 项 |
| 2 | DTO 与 `docs/04-api/` 契约逐字段核对 | ✅ | §5 的 6 处偏差即核对结果 |
| 3 | 错误码不手改生成文件 | ✅ | `--check` 通过；未新增错误码 |
| 4 | 租户过滤走 `TenantContext` | ✅ | `Identity.tenantId()` 唯一入口 |
| 5 | 写接口的幂等性处理 | ✅ | 注册靠唯一索引；登出/解绑显式幂等；刷新靠令牌一次性消费 |
| 6 | 存储层改动附「真跑一次」证据 | ✅ | §4.3 迁移验证 + §4.2 落库核对 |
| 7 | 新增 ORM 实体真打一次库 | ✅ | 正因如此才发现 §6.1 与 §6.2 |
| 8 | 批量接口跑 `smoke_*.sh`，断言数 ≥ 端点数的 1.5 倍 | ✅ | 36 断言 / 20 端点 = 1.8 倍 |

**结论：第 1 批出口条件全部达成。**

---

## 9. 缺口与风险变化

### 9.1 本批缺口（8 条，已登记 `TODO.md`）

| # | 缺口 | 影响 | 计划 |
| --- | --- | --- | --- |
| 1 | **限流未实现**（`RateLimitFilter` 是空占位，19 项策略未落地） | 登录 10 次/分钟、重发 5 次/小时等策略目前**不生效** | **第 2 批首要任务** |
| 2 | `API_SPEC.md:150` 措辞与 D-056 冲突 | 文档与实现不一致 | 改 `api_endpoints.py` 后重跑生成器 |
| 3 | `admin`/`worker` 仍无纵向切片 | 两模块只有 pom | 第 8 批 / 第 7 批 |
| 4 | `MeService.byokAllowed()` 恒 true | 前端会显示 BYOK 可用 | 待 ConfigService（第 6 批） |
| 5 | `SubscriptionView.planName` 用 `planCode` 顶替 | 界面显示 `FREE` 而非「免费版」 | 引 `subscription_plan` 实体后补 |
| 6 | `SessionView.ipAddress` 恒 null | 会话列表无 IP 展示 | `user_session` 无 IP 列，需先改 DDL |
| 7 | `LoginResponse.agent` 恒 null | 登录后需再调一次 Agent 接口 | 第 3 批 |
| 8 | 生产态 `isDeliverable()=false` 未接启动校验 | 生产忘记配 SMTP 也能起来 | D-010 接线，阶段 8 |

### 9.2 风险变化

- **关闭 2 条**：①「`email_verified`/`PENDING`/`1105` 三方互斥」（D-056）；②「DDL 不一致」的部分表现（V7 只增不改 + 数据字典从 `pg_catalog` 重导）。
- **缓解 1 条**：R-EXT-05「邮件通道未接入」→ 从「不可观测」降为「可观测未解决」。
- **仍高 2 条**：R-SEC-05 限流缺位、R-ARC-04 额度并发只在注册赠送路径真跑过。
- **新增 2 条 P2**：`PatchField` 依赖 Jackson 的 `getAbsentValue` 钩子（升级需回归，已有单测）；`AuthService` 727 行，后续批次的鉴权请求若继续塞入会失控。

---

## 10. 下一批计划（第 2 批）

| # | 任务 | 依据 |
| --- | --- | --- |
| 1 | **`RateLimitFilter` 落地**：19 项策略（按 IP / 按用户两档）、Redis 计数、`429 RATE_LIMITED` + `Retry-After` | `api_endpoints.py:24-44` |
| 2 | 会话安全加固：`user_session` 增 IP/UA 列（新建 V8），补 `SessionView.ipAddress` | §9.1 第 6 条 |
| 3 | `mail_send_log` 查询接口（后台侧） | D-057 |
| 4 | `API_SPEC.md:150` 措辞修订 | §9.1 第 2 条 |
| 5 | 生产态 `isDeliverable()` 启动校验 | D-010 |

---

## 附：本批实测环境

| 项 | 值 |
| --- | --- |
| 工作区 | `/home/wangchong/projects/diewei` |
| 开发库 | `diewei-postgres`(5432) / `diewei-redis`(6380→6379) / `diewei-minio`(9000-9001)，均 healthy |
| 验证库 | `diewei-pg-verify`（`pgvector/pgvector:pg16`，55432），PostgreSQL **16.16** / pgvector **0.8.7** |
| 冒烟端口 | **18099**（18080 被本机 `hub-server` 占用；脚本开头检测占用则 FATAL 退出） |
| JDK / Maven | 21.0.13.1 / 3.9.9 |
| 迁移规模 | V1–V7 共 **2740 行 / 64 表 / 867 字段 / 310 约束 / 138 索引** |
