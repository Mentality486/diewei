# AGENTS.md — DIEWEI 迭未 · 研发协作约定

> 本文件是本仓库的**最高约定**。任何 Agent（人或 AI）在修改本仓库前必须完整阅读本文件、`docs/PROJECT_PROGRESS.md`、`docs/DECISION_LOG.md`、`docs/TODO.md`、`docs/RISK_REGISTER.md`。
> 每次对话开始的第一件事：读上述五份文件 + 当前阶段目录下的文档，**不得从零开始**。

---

## 1. 项目身份

| 项 | 值 |
| --- | --- |
| 中文名 | 迭未 |
| 英文名 | DIEWEI |
| Slogan | 让智能，持续进化。 |
| 一句话定义 | 个人 AI Agent SaaS 平台：每个用户拥有一个有独立身份、人格、行为规则、长期记忆、用户认知、专属知识库与成长档案的 Agent，随长期交互持续进化。 |
| 核心不是 | 聊天机器人；大模型 API 转发工具；Prompt 套壳；模型聚合器 |

**品牌红线**：不做娱乐化人格、不做多 Agent 角色扮演平台、不做游戏化拟人（不引入等级/亲密度/虚拟形象/恋爱设定）；文案不卖焦虑、不使用"最强大脑""碾压 GPT"之类对比夸张。

---

## 2. 技术栈（不得擅自替换）

| 层 | 选型 |
| --- | --- |
| 后端 | Java 21 + Spring Boot 3.x + Spring Security + Spring Validation + MyBatis Plus + Maven |
| 主库 | PostgreSQL 16 + pgvector |
| 缓存/队列 | Redis（Redis Stream 作异步队列） |
| 对象存储 | S3 兼容（MinIO 开发态） |
| App | Flutter / Dart（Android 优先，iOS 同一套代码） |
| 管理后台 | Vue 3 + TypeScript + Vite + Pinia + Vue Router + Axios + Element Plus |
| 部署 | Ubuntu 24.04 + Docker + Docker Compose + Nginx + HTTPS |
| 架构形态 | Modular Monolith（第一阶段不拆微服务） |

工程标识：后端 `diewei-server`、App `diewei-app`、后台 `diewei-admin-web`；Java 根包 `com.diewei`；库名 `diewei`；API 前缀 `/api/v1`。

**注意 C10**：选用 Java 21（环境已具备 JDK 21），不得退回到 Java 17 语法。

---

## 3. 目录结构约定

```
diewei/
├── AGENTS.md                  # 本文件，最高约定
├── README.md                  # 项目说明与本地启动
├── docs/
│   ├── PROJECT_PROGRESS.md    # 进度真相源（每轮必须更新）
│   ├── DECISION_LOG.md        # 所有决策与变更，只追加
│   ├── TODO.md                # 待办与阻塞
│   ├── RISK_REGISTER.md       # 风险索引（明细在 01-product）
│   ├── 01-product/            # 阶段 1：PRD、故事、流程、页面清单、MVP、验收、风险
│   ├── 02-architecture/       # 阶段 2：架构、模块、时序、部署、技术选型
│   ├── 03-database/           # 阶段 3：ER、数据字典、DDL、迁移、初始化数据
│   ├── 04-api/                # 阶段 4：API_SPEC / OPENAPI.yaml / ERROR_CODES / API_EXAMPLES
│   ├── 05-engineering/        # 阶段 5：工程规范、目录说明、构建报告
│   ├── 07-testing/            # 阶段 7：测试计划、用例、报告、E2E 证据
│   └── 08-deployment/         # 阶段 8：部署、运维、备份恢复、交付
├── database/migrations/       # Flyway 迁移脚本（阶段 3 起）
├── diewei-server/             # 后端（阶段 5 起）
├── diewei-app/                # Flutter App（阶段 5 起）
├── diewei-admin-web/          # 管理后台（阶段 5 起）
└── docker/                    # compose、nginx、env 模板
```

---

## 4. 研发阶段与关卡（禁止跳阶段）

| 阶段 | 内容 | 出口条件 |
| --- | --- | --- |
| 1 | 需求分析 + 正式 PRD | docs/01-product 齐备 + 用户确认 |
| 2 | 系统架构设计 | Mermaid 图 + 选型理由 + 用户确认 |
| 3 | 数据库设计 | 空库一次性执行成功 |
| 4 | API 设计 | OpenAPI 可解析无 error |
| 5 | 工程结构落地 | mvn 编译通过 / flutter analyze 无 error / pnpm build 通过 / compose 起得来 |
| 6 | 模块开发（11 批） | 每批 DoD 通过 |
| 7 | 集成测试 + 业务闭环 | E2E-01~E2E-13 全绿 |
| 8 | 部署上线 + 交付验收 | 生产构建 + 备份恢复演练 |

**未获用户书面确认，不得进入下一阶段。**

---

## 5. 质量禁令（违反即视为未完成）

1. 不建空目录 / 空类 / 空文件冒充完成。
2. 不用假数据冒充真实数据（前端可以空态，不可以假态）。
3. 不用 Mock 冒充真实模型调用（测试桩必须在测试代码内，且标记 `@TestConfiguration`）。
4. 不构建就声称完成。
5. 不测试就声称通过。
6. 不硬编码任何 API Key、密码、密钥（一律环境变量或加密表）。
7. 不跳过权限校验；不信任前端传入的 `tenant_id` / `user_id` / 角色。
8. 不忽略异常、不吞异常、不做无退避的无限重试。
9. 不未经确认修改产品边界（见 DECISION_LOG）。
10. 不确定的第三方能力必须标注"待验证 + 待验证项编号"，**禁止编造**。

---

## 6. 编码约定

### 后端
- 分层：`controller` → `application`（服务编排）→ `domain`（实体/领域服务）→ `infrastructure`（Mapper/外部适配器）。
- DTO 与 Entity 严格分离；Entity 不出 controller 层。请求 DTO 使用 `@Valid` + 字段级校验注解。
- 统一响应体 `ApiResponse<T>`；统一异常处理 `@RestControllerAdvice`；业务异常用错误码枚举，禁止裸 `RuntimeException`。
- 所有对外接口须带 `request_id`（MDC），并贯穿日志、`model_usage`、`audit_log`。
- 租户过滤一律来自 `SecurityContext`，禁止从参数取。
- SQL 一律参数化（MyBatis `#{}`），禁止字符串拼接。
- 时间统一 UTC，落库 `timestamptz`。
- 迁移只用 Flyway，禁止手改线上表。

### Flutter
- 分层：`app`（初始化/路由/主题）→ `core`（网络/存储/错误/工具）→ `domain`（模型/仓库接口）→ `data`（仓库实现/远程/本地）→ `features/<模块>/{view,widget,controller}`。
- 每个页面必须实现 6 态：加载、空、错误、无网络、无权限、正常。
- 文本不可硬编码在 widget 内，走集中文案表。
- 流式消息使用增量追加，不做整条重绘。

### 管理后台
- 权限码驱动：路由守卫 + 按钮级 `v-permission`。
- 任何页面不得渲染聊天正文、记忆正文、文档正文；密钥只展示后 4 位。
- 表单校验与后端一致；危险操作二次确认并必填原因。

---

## 7. 提交约定

- 分支：`main` 为稳定；开发走 `feat/<模块>`、`fix/<问题>`。
- 提交信息：`<type>(<scope>): <说明>`，type ∈ feat/fix/docs/refactor/test/chore/build。
- 一次提交只做一件事；文档变更单独提交，便于追溯。
- 提交前必须：后端 `mvn -q -DskipTests package` 通过；前端 `pnpm build` 通过；Flutter `flutter analyze` 无 error（该项在环境具备后强制）。

---

## 8. 文档纪律

- **代码可以改，文档必须同步改**。接口变更必须同 PR 更新 `docs/04-api/`。
- `docs/PROJECT_PROGRESS.md` 是进度唯一真相源，每轮结束必须更新（做了什么 / 没做什么 / 下一步）。
- `docs/DECISION_LOG.md` 只追加，不删除；已推翻的决策标记"已废弃"，写明被哪条取代。
- 所有"待验证第三方能力"集中登记在 PRD §10（TBD-01~TBD-06），验证完成后回写结论。

---

## 9. 安全红线（不可协商）

1. Agent 默认**无**工具执行权限：无 Shell、无 Python、无 SSH、无 Docker Socket、无主机文件系统、无未授权 MCP。模型只能"提出"调用请求，执行权归后端。
2. 租户数据严格隔离；跨租户访问一律 404（不泄露存在性）。
3. 管理后台 RBAC 到按钮级；管理员默认不可读用户私人聊天内容；break-glass 推迟 V1.1。
4. 用户可导出数据、可申请删除；三种删除粒度（单条记忆 / 一段聊天 / 全账号）必须各自级联到摘要、向量、媒体、缓存。
5. 媒体有生命周期，超期清理必须留审计。
6. 敏感操作全部进 `audit_log`（登录、封禁、额度调整、配置变更、模型启停、角色变更、导出）。

---

## 10. 当前状态速查

- 当前阶段：**阶段 6 第 9 批（后台接口 + RBAC 到按钮级，51 个新增后台端点）完成 + 第 9.5 批收尾补丁完成**（B1b 并发扩面 D-145 / R-OPS-02 真实 SMTP 闭环 / R-EXT-09 向量化测试诚实化），冒烟 **319/319**、门禁**十组全绿**、既有十一套冒烟零回归；App 端 Flutter 五页签与后台 8 页已实现并接真后端，第 11 批 App 补页面已由并行会话完成，等待用户审核
- **第 9 批（2026-12-08）**：**51 个新增后台端点**（后台累计 **54**）= 认证 3（`login`/`refresh`/`logout`，前两个进 `PUBLIC_PATHS` 白名单）+ 自身 2（`/me`、`PUT /me/password`）+ 管理员 3 + RBAC 目录 2（`roles`/`permissions`）+ 用户 8（含设备与额度调整）+ 额度 5（账户/流水/规则读/规则写/异常）+ 用量 1（三种 `groupBy`）+ 套餐 3 + 订阅 2 + 模型 8（供应商 3/模型 4/失败记录 1）+ 系统 7（仪表盘 2/配置 3/安全策略 2）+ 任务 3 + 审计 2 + 注销 2；**RBAC 基础设施从零建起**（`PermissionAspect` + `AdminPermissionCache`，21 个权限码 / 6 个内置角色 / 库内 68 条 `role_permission`）；新增 **81 个 Java 文件 / 13316 行**（main 79 文件 12815 行 + test 2 文件 501 行），改 **22 文件 `+1651/-147`**；全仓 main **452 文件 55016 行** / test **24 文件 4678 行**；**新增迁移 V13**（`app_user.username` + TOTP 两列 + 部分唯一索引，迁移 12 → 13 份）
- **第 9 批新增 9 条决策 D-136~D-144**：**`PermissionAspect` 必须放 `diewei-security`**（D-136，`@Aspect` 能编译但模块无 aop 就**永不执行且不报错**，全仓只有 security/api 有 aop）/ 管理员会话共表靠 `audience` 隔离、refresh 取 `min(配置, 8h)`（D-137）/ **超管由 `AdminBootstrapRunner` 按环境变量创建、绝不写进迁移**（D-138，迁移进 git 历史洗不掉）/ **TOTP 只建 schema 不假装校验**、启用后一律明确失败（D-139）/ 五处枚举错位集中到映射类、入参严格出口允许不对称（D-140）/ **审计明细白名单 + 值截断**（D-141，黑名单漏一个词就是一次泄漏）/ `groupBy` 缺省返回一行 `key=ALL`、无数据给空页（D-142）/ 立即执行注销二次确认复用 **2006**（D-143）/ **两个 SQL 静态扫描进第 4 组门禁**（D-144）
- **第 9 批六个缺陷（全部「第一轮看不出、真跑才炸」）**：①**注解 SQL 里裸 `<>` 让应用起不来**——`COUNT(*) FILTER (WHERE u.status <> 'SUCCESS')` 走 XML 解析 → `SAXParseException`，而**编译过、`mvn test` 全绿、`mvn package` 成功**（Mapper 在单测里不被解析）→ 改 `&lt;&gt;` + 新增 `gate_sql_xml.py`；②**`inputPricePer1k` 被推成 `input_price_per1k`**（驼峰转下划线只在大写字母前插），此前只读不写（读走显式别名）潜伏 4 批，后台建模型第一次 insert 就炸 → 补 `@TableField`。**「读路径正确」不代表实体映射正确**；③**`@Transactional` 里 catch `DuplicateKeyException` 后还去查库** → PG 事务已中止（25P02）→ 本该 409 的请求变 500，同类 7 处；④**文本块拼接丢空格**（`"SELECT """ + COLUMNS` → `SELECTid`）让 `GET /admin/jobs` 必 500，**第 7 批引入、本批才发现**（那批冒烟只断言「用户 token 被拒 `!=200`」，500 也满足）→ 新增 `gate_sql_concat.py`；⑤**审计白名单过窄** → 库里 `detail` 非空而接口裁成 null，**反向说谎**；⑥**`smoke_admin.sh` 四个断言辅助函数从 stdin 读 JSON 却没喂管道** → `JSONDecodeError` 被 `2>/dev/null` 吞掉 → **14 条断言恒失败**，四轮收敛 `261/37 → 260/38 → 293/10 → 305/0`
- **五类假断言（教训）**：断言「不等于成功」（500 也满足）/ 断言「非空」（函数坏了恒假）/ 断言「包含子串」（`b()` 打印 Python repr 用单引号，`grep '"x"'` 匹配不到）/ 断言「空列表」（「确实没有」与「查询写错」不可区分）/ 断言「幂等跳过」（读到上一轮的值）。**每条断言都要能说出「什么情况下它会失败」，说不出来等于没写**
- **第 10 批（2026-12-08，后台 Web 前端，已完成）**：`diewei-admin-web/` 从 8 页补到 26 个新视图 = **38 文件 `+4976/−53`**（8 个新 api 模块 + `utils/format.ts` + `router/index.ts` 38 条路由 + `AdminLayout.vue` 菜单从路由表推导）；**`pnpm build`（`vue-tsc --noEmit && vite build`）0 TS 错误**；全部接真后端、权限码驱动（`meta.permission` + 按钮级 `auth.has()`）；**3 页诚实跳过**（A-30/A-31 Agent 管理无 `/admin/agents` 端点、A-62 续费/退款无端点）；**4 条契约缺口**（C-1 `QuotaAccountDto` 无 userId / C-2 `PlanDto` 无 id / C-3 无 `GET /admin/models/{id}` / C-4 上述三页无端点）——**C-1~C-3 已按用户指示补齐（D-157 后台专用 `AdminQuotaAccountDto`/`AdminPlanDto`、D-158 新增 `GET /admin/models/{id}`），C-4 待定夺**；**决策 D-154~D-158**（D-154 菜单从路由表推导、D-155 前端降级〔已废弃〕、D-156 无端点页不建空壳、D-157 后台专用 DTO、D-158 模型详情端点）；报告 `docs/05-engineering/STAGE6_BATCH10_ACCEPTANCE_REPORT.md`
- **支付通道补批（2026-12-08，非新增批次，按用户 m25334）**：微信支付 APIv3（Native）+ 支付宝当面付（precreate）**下单 → 回调 → 订阅激活**闭环。新增 `payment_order`（迁移 **V14**）、`PaymentGateway` 端口 + `WechatPayGateway`/`AlipayGateway`（RSA-SHA256/RSA2 签名、AES-256-GCM 解密）、`HttpTransport` 端口 + `JdkHttpTransport`（AR-08）、`PaymentOrderService`、用户端点 3 + 回调 2（进 `PUBLIC_PATHS`，强制验签）+ 后台只读 2、错误码 **1709/1710**、admin-web「支付订单」页；契约 168 接口 / 230 schema / 115 码；`gate_payment_e2e.sh` **PASS=29 FAIL=0**、`mvn test` 绿、jar **96495229**、`pnpm build` 0 错；决策 **D-160~D-163**；**真实商户参数未提供，仅 mock 验证；退款/周期额度/App 下单页未做**（R-OPS-03）
- **向量兜底 + UI/UX（2026-12-08，按用户 m25806）**：网关 `127.0.0.1:3425/v1` 无 embedding（5 个对话模型，`/v1/embeddings` 全 400/500）→ 新增 `LocalHashingEmbedder`（D-165，`diewei.embedding.local-fallback` 默认 false、演示 true、`embedding_model=local-hashing-1536` 可区分；**是字面哈希不是语义**），`MemoryVectorizer` 四处降级，knowledge 冒烟 **87/0**（向量行>0、检索 200 召回非空），单测 192 全绿，jar 96498840；演示库默认聊天模型切免费 `workbuddy/hy4flash-free`（仅演示库，不进迁移）。后台 UI/UX（D-166）：`src/styles/global.css` + `AdminLayout` 可折叠分组菜单/面包屑/用户下拉/内容最大宽 + 登录双栏 + 支付订单列宽收敛，`pnpm build` 0 错，截图 `docs/05-engineering/assets/admin/`
- 阶段 6 第 11 批（App 补页面 `738f17c`/`7070f10`）、第 12 批（App 剩余页面 `4b9ade5`/`d75c117`）、导出补批（`627171f`/`7c11468`）均由并行会话完成并提交，本会话不重复
- **第 9.5 批收尾补丁（2026-12-08，非新增批次，按用户 m23542「先把这三件处理掉」）**：①**B1b 并发扩面闭环**（D-145，`stress_quota_multipath.sh` 四路并发同步×16 + SSE×16 + 管理员调额度正/负 → `PASS=23 FAIL=0`，发现并修复「SSE 并发上限 1310 被拒时预扣不归还」，已提交 `52df46f`/`259a1a4`）；②**R-OPS-02 关闭**（D-148~D-150，真实 SMTP + 2014 守卫 + 重置口令，`gate_r_ops_02.sh` `PASS=22 FAIL=0`）；③**R-EXT-09 诚实化**（D-151，embedding 测试改走 `embeddings` 探活，三条数据层谎报登记待定夺）。门禁扩到 **10 组** `ALL_GATES_PASSED`、`smoke_admin.sh` **319/0**、十一套回归零 FAIL、jar 约 96.4 MB。**三个实测缺陷**：启用邮件后双 `MailSender` Bean（`@ConditionalOnMissingBean` 顺序不定）→ 改属性互斥；`smtp_sink` 需 `jakarta.mail-api`(compile) 而非仅 `angus:jakarta.mail`(runtime)；`printf %s \"$PW\"` 在 `"$(...)"` 内变字面引号致长度断言 26≠24
- **第 8 批（2026-12-07）**：11 个端点 = `GET /plans`（**`auth=NONE` 公开**）+ `GET /quota` + `GET /quota/transactions`（游标）+ `GET /usage/summary` + `GET /usage/by-model` + `GET /subscription` + `POST /subscription/change` + `POST /subscription/cancel` + `POST /account/deletion-request`（**202**）+ `GET /account/deletion-request` + `POST /account/deletion-request/cancel`。注销全链路：提交（校验密码 → `data_deletion_request` → `app_user.status=PENDING_DELETION` → 吊销其余会话）→ 7 天冷静期可撤销 → `AccountDeletionSweeper`（`@Scheduled` 每 10 分钟）→ `DELETION` 任务 → `AccountPurgeService` 按外键拓扑序清 **44 张业务表** + 三张事实表脱敏 + 删 `app_user`/`tenant`。新增 **33 个 Java 文件 / 3010 行**，改 **15 文件 `+336/-147`**；全仓 main **373 文件 40569 行** / test **21 文件 3797 行**；**本批无新增迁移**（仍 12 份）
- **第 8 批新增 10 条决策 D-126~D-135**：注销复用 `JobType.DELETION` 按 `scopeType` 分派（D-126，`JobType` 已用满 10 值不能新增）/ `COOLING` ↔ `PENDING`+`SCHEDULED` 在出口折叠（D-127）/ **脱敏要开 `diewei.allow_append_only_mutation` 且必须重写 `idempotency_key`**（D-128）/ `subject_hash` 盐无默认值、缺配置写 `null` 不写裸哈希（D-129）/ `GET /plans` 进白名单（D-130）/ 未接支付时返 **1706** + 失败审计、不伪造成功（D-131）/ **失败留痕必须 `REQUIRES_NEW`**（D-132）/ **冷静期保留发起会话 + `refresh` 放行 `PENDING_DELETION`**（D-133）/ **`JobQueue` 需显式 `tenantId`**（D-134）/ 视图迁到 `application.billing` + `estimatedCost` 现算（D-135）
- **第 8 批四个隐性缺陷（全部「第一轮全绿、第二轮才炸」）**：①**失败审计被自身事务回滚**——`@Transactional` 里写 `RESULT_FAILURE` 再 `throw`，审计跟着回滚，「意向已记录」是谎（D-132）；②**注销后无法撤销**——吊销全部会话 + `login` 1113 = 冷静期变成倒计时（D-133）；③**定时任务线程没有租户上下文**——`RedisJobQueue` 从 `TenantContext.peek()` 取 `tenant_id`，`@Scheduled` 线程里为 null，注销任务被标成「平台内部任务」（D-134）；④**脱敏撞唯一索引**——`quota_transaction` 的 `ux_quota_tx_idem (tenant_id, idempotency_key)` 在 `tenant_id` 压成 0 后跨租户撞键，**第一个账号注销成功、第二个必然抛 `DuplicateKeyException`**（D-128）。**共性：四者都只在「真实执行第二次」时暴露**
- **R-ARC-04 额度并发已于 2026-12-07 闭环**（连续 7 批的欠账）：新增 `database/scripts/stress_quota_concurrency.sh`，12 条并发同步消息真打上游 → `PASS=15 FAIL=0` `R_ARC_04_PASSED`。不变式 `available = total - used - reserved` 恒等（`200000-3577-0=196423`）、`reserved` 归零、`RESERVE`/`SETTLE` 各 12 条一一配对、无重复幂等键、`SETTLE` 累计等于 `used_amount`、`model_usage` 12 行无负 token。**残留（`docs/TODO.md` B1b）**：只覆盖同步路径与 12 并发，SSE 异步路径 / 32+ 并发 / **第 9 批新增的「管理员调额度」写入路径**（`POST /admin/users/{id}/quota/adjust`）未测——两条写入路径走同一行 `quota_account`，从未被同时压过。**第 9.5 批已补 B1b 四路并发（D-145，`PASS=23`）闭环此残留**
- **R-EXT-09（无 embedding 上游）仍未解决**：3425 的 `/v1/embeddings` 对 `text-embedding-3-small` 返 404、对 `group/never-stuck` 返 500 `11351:embedding model not found`（第 9 批门禁第 9 组实测仍 404）→ `MemoryVectorizer` 与知识库检索在本环境只能稳定抛 `1509`，**向量召回 / HNSW / `halfvec` 读写 / 融合排序的真实效果一条都没验证过**。门禁第 9 组把这条**只记录不判定**，但必须打印——否则看门禁全绿会以为向量链路是通的。**第 9.5 批已做诚实化修复（D-151）**：`AdminModelService.test` 对 EMBEDDING 模型改走 `embeddings` 探活（旧实现对 embedding 模型发对话请求必然误报），三条数据层谎报（id=5 假 ENABLED / `ERROR_PREFIX_INDEX` 死枚举 / 1509「稍后重试」误导）登记待用户定夺；**上游本身仍缺失**，向量链路真实效果需有上游环境补验。另 ASR/TTS 无供应商（1806/1807）
- **第 7 批后补修复（2026-12-07，非新增批次）**：①**同步路径丢错误码**（不带 `stream` 发消息在模型不可用时返 `1007`，而流式同场景给 `1601/1604`）→ application 层 `translateFailure` + `userFacingOf`（D-117）；②**`analyze` 误报 1605**（预签名 URL 被 magpie 透传给云端 provider、云端拉不到 `127.0.0.1:9000` → `400/11133` → 被说成「模型不支持视觉」）→ 改 base64 内联 + 抽 `MediaImageEncoder`（D-118）；③**价格单位小 1000 倍**（`V9` 把 per-token 价写进 per-1K 列）→ `V12` 改 `0.000150/0.000600`，**不补 `billing_rule`**（`numeric(14,6)` 存不下 `1.5e-10`，D-119）；④**带图对话从未把图发给上游**（`insertParts` 写了 `part_type='IMAGE'`、`ref_count` 也真加，但 `toRequest` 只发文本 → 用户发图问颜色、模型没收到图照样回答，而冒烟那条「带图对话成功」在图片没发出去时也是绿的）→ `ChatService.imageUrlsOf` 读回图片分段传给 `GatewayMessage.imageUrls`（D-120）。冒烟 `smoke_media.sh` **91/91**（+9）、`smoke_knowledge.sh` 86/86、`smoke_chat.sh` 77/77、`smoke_quota.sh` 22/22，单测 **225 全绿**，jar **95043580**，V12 已执行
- 已完成：`docs/01-product/` 9 份、`docs/02-architecture/` 9 份、`docs/03-database/` 6 份（v1.2，随 V8 重导：64 表 / 869 字段 / 310 约束 / 139 索引）、`docs/04-api/` 5 份、`docs/05-engineering/` 11 份、`database/migrations/` **11 份 / 2987 行**、`tools/api/` + `tools/codegen/`（3 个生成器）、根目录 5 份治理文档
- 已落地三端工程：`diewei-server/`（9 Maven 模块 / main **342 文件 37027 行** / test **21 文件 3797 行** / 单测 **225 用例**）、`diewei-admin-web/`（Vue3，8 页）、`diewei-app/`（Flutter，**38 文件 10532 行 / 底部五页签全部接真后端**）、`docker/`（compose + Dockerfile）
- **App 端五页签已实现（2026-12-07，非新增批次）**：对话 / 记忆 / 成长 / 知识 / 我的，接真后端真模型。`flutter analyze` 无 issue、`flutter test` 2/2、`flutter build web --release` EXIT=0、活体端到端 `LIVE_CHAT_OK`（`deltaCount=40`）。截图 `docs/05-engineering/assets/app/` 8 张。6 个真缺陷见 D-121~D-125（登录不补拉 Agent、`didUpdateWidget` 比较同一实例、缺 `isNetwork`、按钮无可访问名、用户消息状态 `pending`、流结束不回拉用量）
- **App 端两条验收边界（别重复踩）**：①**CDP 打不进 Flutter 输入框**（`Input.insertText` 等三种都能写进语义镜像 DOM 且截图看着正常，但 `TextEditingController` 不更新，点发送被 `text.trim().isEmpty` 吃掉，**一个请求都不发**）→ 「能发能收」由 `diewei-app/test/live_chat_test.dart` 证明（`DIEWEI_LIVE_BASE=... flutter test`）；②**会话内气泡正文不在语义树里**（`body.innerText` 只剩 34 字、`flt-semantics` 节点归零，CanvasKit 把文本画进画布，只有带交互语义的节点才提升到 DOM）→ 断言只能落在**会话列表卡片的消息预览**上，会话内正文靠截图。**像素正确不等于可断言**（D-123/D-124）
- **阶段 6 已实现 97 个端点**（契约 157 中用户端 103）：认证 12（register / verify-email / resend-verification / login / refresh / logout / forgot-password / reset-password / PUT password / GET sessions / DELETE sessions/{id} / DELETE sessions）+ 资料 4（GET /me、PATCH /me/profile、GET /me/settings、PATCH /me/settings）+ 设备 3（POST /devices、GET /devices、DELETE /devices/{id}）+ **Agent 17**（CRUD 5、archive/restore 2、persona 2、persona versions 2 + rollback 1、growth 1、model-configs 2、settings 2）+ **模型 1**（GET /models）+ **会话 7**（GET/POST /conversations、GET/PATCH/DELETE /conversations/{id}、archive/unarchive）+ **消息 6**（POST/GET /conversations/{id}/messages、POST /messages/{id}/cancel|regenerate、DELETE /messages/{id}、**GET /conversations/{id}/messages/stream**（SSE））+ **BYOK 4**（GET/POST /api-keys、POST /api-keys/{id}/test、DELETE /api-keys/{id}）+ **记忆 7**（GET/POST /agents/{id}/memories、GET/PATCH/DELETE /memories/{id}、POST /agents/{id}/memories/search、POST /agents/{id}/memories/lock）+ **待确认与冲突 5**（GET /agents/{id}/memories/pending、POST /memories/{id}/confirm|reject、GET /agents/{id}/memories/conflicts、POST /memories/conflicts/{id}/resolve）+ **删除任务 3**（POST /memory-deletion-tasks、GET /memory-deletion-tasks/{id}、GET /memory-deletion-tasks）+ **人格生成 1**（POST /personas/generate，SSE）+ **知识库 11**（GET/POST /knowledge/spaces、GET/DELETE /knowledge/spaces/{id}、GET /knowledge/spaces/{id}/documents、POST /knowledge/documents/presign、POST /knowledge/documents/{id}/complete、GET/DELETE /knowledge/documents/{id}、POST /knowledge/documents/{id}/reindex、POST /knowledge/search）+ **媒体 8**（POST /media/presign、POST /media/{id}/complete、GET/DELETE /media/{id}、POST /media/{id}/analyze、GET /media/{id}/analysis、POST /media/{id}/transcribe、GET /media/{id}/transcription）+ **语音 2**（POST/GET /messages/{id}/speech）+ **后台 3**（GET /admin/knowledge/jobs、GET /admin/knowledge/storage、GET /admin/cleanup-tasks）
- 阶段 6 第 2 批（`bash database/scripts/gate_stage6_batch2.sh`）：**19 条限流策略全部生效**（Lua 令牌桶 + 本地降级）、会话来源（IP/UA）落库、单测 59 用例、`mvn clean package` jar 61.6MB、三个生成器 `--check`、`pnpm build`、`flutter analyze`+`test` 全绿；冒烟 `bash database/scripts/smoke_auth.sh` **48/48 断言通过**（含 `429 + 1005 + Retry-After: 720s`）
- 已可演示：**端到端跑通并有截图证据**。`bash database/scripts/start_demo.sh`（后端 8080 + 自检）→ `bash database/scripts/build_web.sh`（含 analyze/test）→ `bash database/scripts/serve_web.sh`（前端 8081）→ 浏览器 <http://localhost:8081> 用 `demo@diewei.local` / `demo12345678` 登录（账号由 `make_demo_user.sh` 造）。截图由 `bash database/scripts/shot_login.sh` 驱动无头 Edge 产出到 `docs/05-engineering/assets/`
- **演示链路两个必知前提**（都真实踩过）：①Docker 端口转发会坏——容器 `healthy` 但宿主端口在 SSL 协商阶段被直接关闭，后端报 `PSQLException` + `Caused by: java.io.EOFException`（**区别于「连接被拒绝」**），修法 `docker compose up -d --force-recreate postgres redis minio`；②浏览器是 Windows 进程，其 `127.0.0.1` 是 Windows 回环，转发坏掉时 WSL 内 `curl` 通而浏览器 `ERR_CONNECTION_REFUSED`
- **Web 端中文字体必须随包**：CanvasKit 不读系统字体，缺字形会联网抓 `fonts.gstatic.com`（本机实测不可达）→ 个别汉字变方框。已用 `diewei-app/assets/fonts/DieweiSans.ttf`（Droid Sans Fallback 子集，1.0MB / 12845 字形，覆盖 GB2312 全集）+ `AppTheme.fontFamily` 解决
- 阶段 6 第 3 批（`bash database/scripts/gate_stage6_batch3.sh`）：Agent 域 10 端点、人格版本与回滚、默认 Agent、成长档案只读；单测 74 用例、`mvn clean package` jar 61.7MB、三个生成器 `--check`、`pnpm build`、`flutter analyze`+`test` 全绿；冒烟 `bash database/scripts/smoke_agent.sh` **62/62 断言通过**
- 阶段 6 第 4 批（`bash database/scripts/gate_stage6_batch4.sh`，**七组**）：模型目录 + Agent 用途级模型绑定（CHAT 走视觉能力校验 1605、五种辅助用途、BYOK 四道校验）+ **`agent_setting` 七项读写**；单测 93 用例、`mvn clean package` jar 64887563 字节、三个生成器 `--check`（157 接口 / 111 错误码 / 219 schema）、`pnpm build`、`flutter analyze`+`test` 全绿；冒烟 `smoke_model.sh` **57/57** + `smoke_agent.sh` **118/118**
- 阶段 6 第 5 批（`bash database/scripts/gate_stage6_batch5.sh`，**八组**）：会话与消息 18 端点 + SSE 五事件流式（15s 心跳、`Last-Event-ID` 续传、10 分钟上限、单用户并发 3）+ 额度预扣/结算 + BYOK 四端点 + **模型网关真实现**（`DefaultModelGateway` 249 + `OpenAiCompatibleAdapter` 695，模块 342 → 1686 行）；单测 **152 用例**、`mvn clean package` jar **64892547** 字节、三个生成器 `--check`（157 接口 / 112 错误码 / 219 schema）、`pnpm build`、`flutter analyze`+`test` 全绿；冒烟 `smoke_chat.sh` **77/77** + `smoke_byok.sh` **48/48**
- **第 5 批首次产生真实上游调用**：接本机网关 `http://127.0.0.1:3425`（OpenAI 兼容、**无需鉴权**、3 个模型 `group/never-stuck` / `workbuddy/hy4flash-free` / `workbuddy/deepseek-v4.1-flash`）。**该网关 `/health` 与 `/status` 都 404，探活只能用 `/v1/models`**；模型 id 形如 `provider/model`，`upstream_name` 必须存完整 id（D-087）。推理模型的 `message.content` 可能为 null、正文在 `reasoning_content`——**只用于兜底，绝不能当增量下发**，否则思维链会漏进对话框
- **第 5 批新增 6 条决策 D-085~D-090**：库协议 `OPENAI_COMPATIBLE` vs Java 枚举 `OPENAI`（D-085）、契约有 `CITATION` 库上没有（D-086）、3425 实测事实（D-087）、`user_api_key` 状态语义映射 `ACTIVE→UNVERIFIED/VERIFIED`（D-088）、注册赠送额度改读套餐月额度（D-089，原 500 而一条普通对话耗 197 token）、`contentFormat` 库 `TEXT` → 契约 `PLAIN`（D-090）
- **SSE 只凭票据鉴权的理由**：浏览器原生 `EventSource` 不能设 Authorization 头；若仍强制 Bearer，前端只能把长期 Token 拼进 URL。故 `AuthorizationFilter.TICKET_AUTH_PATHS` 放行 `/api/v1/conversations/*/messages/stream`，由 `MessageService.consumeTicket` 一次性核销（**先 `delete` 再解析**，防重放），票据 4 字段带主体；**续传必须带 Bearer**（`resumeMessageId` 路径不接受纯票据）
- **第 3 批遗留 6 条已收尾**（`67af6be`）：并发 `agent_limit`（`pg_advisory_xact_lock` 移进事务内）、同名创建 500→`1205`、成长档案三计数器实时聚合、`avatarMediaId` 校验、`familiar_topics` 从 `agent_memory` 聚合；①`POST /personas/generate` 仍按 D-070 推迟第 6 批。冒烟 `smoke_agent.sh` **81/81 断言通过**
- **AC-P5-09 已补齐**（`47de1b5` + `a3968c1`）：`bash database/scripts/gate_ac_p5_09.sh` → `PASS=16 FAIL=0` `AC_P5_09_PASSED`。镜像 `diewei-server:latest` 651MB，api/worker 双容器 healthy，worker 不监听 8080，端到端 XADD→消费→XACK 全通。四个被实测推翻的设计见 D-080~D-082（虚拟线程让进程秒退、无 `HttpSecurity` Bean、镜像无 `redis-cli`、Redis 超时小于 block-ms）
- 阶段 6 第 6 批（`bash database/scripts/gate_stage6_batch6.sh`，**八组**）：**15 端点**（记忆 7 + 待确认/冲突 5 + 删除任务 3 + `POST /personas/generate` SSE）+ **异步任务链路从零建起**（`JobQueue` 端口 / `RedisJobQueue` / `async_job` 状态机 / 3 个 JobHandler）+ **记忆注入上下文**（此前从未注入）；单测 **196 用例**（+44）、`mvn clean package` jar **65027175** 字节、三个生成器 `--check`（157 接口 / 112 错误码 / 219 schema）、`pnpm build`、`flutter analyze`+`test` 全绿；冒烟 `smoke_memory.sh` **107/107** + `smoke_worker.sh` **32/32**。**本批无新增迁移**（仍 10 份）。main 272 文件 28294 行 / test 19 文件 3331 行
- **第 6 批新增 8 条决策 D-091~D-098**：D-091 XADD 必须 `afterCommit`（最重要的坑，见下）/ D-092 用量记账主体由 `credentialMode` 决定 / D-093 记忆抽取每轮结算后异步 / D-094 记忆注入三约束 / D-095 记忆删除复用 `JobType.DELETION` 按载荷分派 / D-096 敏感记忆只遮列表 / D-097 reject 置状态不写 `deleted_at` / D-098 锁定只改 `is_locked` + 批量整批拒绝
- **XADD 早于事务提交是本项目最难查的缺陷形态**：`enqueue` 在 `@Transactional` 内投递，worker 用另一条连接读不到未提交的 `async_job` 行 → `findById` 返回 null → 载荷兜底 `"{}"` → 当成不认识的任务 `return`（**不抛**）→ `ack` 掉消息 → 行永远 PENDING 且永不重投。**现象是"队列空、PEL 空、无死信、无 ERROR"，每条线索都干净**，真相只在 `created_at` 与 worker 处理时刻相差 16~18ms。所有入队点必须走 `afterCommit`
- **异步任务的三条铁律**（第 6 批实测）：①载荷真相源是 `async_job.payload` 列，Stream 只带 `jobType/jobId/tenantId` 三字段、只是叫醒信号；②`async_job` 状态机归 `WorkerRuntime.handleOne` 统一维护，**handler 不自管**（handler 失败必须抛异常，不返回状态）；③重投 = `ack` + 重新 `XADD`（不是不 ack 留在 PEL，否则要等 `CLAIM_MIN_IDLE=2min`），死信只在 `attempts` 用尽时才写
- 阶段 6 第 7 批（`bash database/scripts/gate_stage6_batch7.sh`，**八组**）：**27 端点**（知识库 11 + 媒体 8 + 语音 2 + 后台 3）+ **对象存储从零建起**（`StorageGateway` 端口 + `S3StorageGateway` 预签名直传）+ **四个真实 JobHandler**（`DOCUMENT_PARSE` PDFBox/POI 切块 800 重叠 120、`EMBEDDING` 扩 `target=CHUNK`、`MEDIA_CLEANUP`、`ASR`/`TTS` 无供应商时明确 1806/1807）；单测 **225 用例**（+29）、`mvn clean package` jar **95036790** 字节、三个生成器 `--check`（157 接口 / 111 错误码 / 219 schema）、`pnpm build`、`flutter analyze`+`test` 全绿；冒烟 `smoke_knowledge.sh` **86/86** + `smoke_media.sh` **82/82**。新增 **72 个 Java 文件 / 8893 行**，改 15 文件 `+431/-13`；**新增迁移 V11**（`knowledge_document.object_key`），迁移 10 → 11 份
- **第 7 批新增 17 条决策 D-099~D-115**：枚举映射集中在两个 `*Mappings` 类（D-099）/ 中文关键词只能 `ILIKE` 粗排、`0.7*vector+0.3*keyword`、**无向量不降级直接 1509**（D-100）/ `StorageGateway` 端口放 common、实现放 security、key 规则 `{tenantId}/{yyyy}/{MM}/{uuid}.{ext}`（D-101）/ 解析与向量化拆两个 job、切块 800 重叠 120（D-102）/ `ref_count` 只在消息引用时递增（D-103）/ 后台三端点在 `diewei-admin` 且 `payloadKeys` 只给键名（D-104）/ **多模态 `GatewayMessage.imageUrls`**（D-105）/ `object_key` + V11（D-106）/ 音色取「请求 > 平台默认」因 `agent_persona` 无 `voice_code`（D-107）/ presign 直返 `PresignView`（D-108）/ 去重键必须带代号（D-109）/ 同名空间按库返 1001（D-110）/ **失败状态必须 `REQUIRES_NEW` 独立 Bean**（D-111）/ **`@TableLogic` 列不能用 `updateById` 软删**（D-112）/ `DELETE` 幂等只覆盖「已删过」（D-113）/ `message_part` 17 条外键所以先删分段（D-114）/ `ref_count` 只在两处加减（D-115）
- **第 7 批四个最硬的坑（全部实测）**：①**`@Transactional` 内抛异常把失败状态一起回滚**——文档永远停在 `PARSING`，修法是独立 Bean + `REQUIRES_NEW`（D-111，**不能 NESTED**：savepoint 会被外层回滚带走）；②**`@TableLogic` 列的软删不能用 `updateById`**（赋值被静默忽略，`deleted_at` 仍 NULL，"删了又没删"还占着唯一索引）→ 必须显式 SQL（D-112）；③**`ux_async_job_dedup` 把 `SUCCEEDED` 也算占用**→ 固定去重键让 reindex 永远入不了队（接口 202、日志无错、任务不存在）→ 去重键带代号（D-109）；④**`mode=hard` 删会话一直 500**（此前无任何用例走过）：`message_part` 有 **17 条外键**（父表 `NO ACTION` + 16 分区各一条），必须先删分段（D-114）
- **`ref_count` 此前全仓零调用点**（`grep -rn 'increaseRef\|decreaseRef'` 除定义外无命中）→ 1809 永不触发、清理任务会删掉还在被消息用的图。第 7 批新建 `MediaRefCounter` 补真实链路，旧冒烟用 `UPDATE media_asset SET ref_count=1` 手拨证明的只是半条
- **未开始：阶段 6 第 9~11 批**。批次表：第 1~8 批已完成；**第 9 批＝后台接口 + RBAC（54 端点）**；第 10/11 批＝后台与 App 页面
- **第 9 批开工前应先做 R-ARC-04 的扩面压测（B1b）**：本批已闭环 12 并发同步路径，但 SSE 异步路径 / 32+ 并发 / 第 9 批新增的「管理员调额度」写入路径未测。另 **R-EXT-09（无 embedding 上游）仍未解决**：3425 的 `/v1/embeddings` 对 `text-embedding-3-small` 返 404、对 `group/never-stuck` 返 500 `11351:embedding model not found` → `MemoryVectorizer` 与知识库检索在本环境只能稳定抛 `1509`，**向量召回 / HNSW / `halfvec` 读写 / 融合排序的真实效果一条都没验证过**。另 ASR/TTS 无供应商（1806/1807）
- **R-EXT-10 已于 2026-12-07 复测推翻并规避**：初判「网关不接受图片输入」是错的——**base64 与公网 URL 都能识图**（三模型全 200、3 黑点判别题有图答 3 无图答 1、最大测到 1600px/7502KB），真正不行的是**私网 URL**（magpie 把 `image_url` 透传给云端 provider 由它去拉，`127.0.0.1:9000` 拉不到 → `400/11133`）。图片链路已统一改 base64 内联（`MediaImageEncoder`，D-118/D-119），带图对话也已补上发图（D-120）。**当初误判的一半原因是探针用了 1x1 透明占位图**——那种图会被按「解码失败」拒成 400，与「不支持视觉」不可区分；门禁第 8 组现用 96x96 纯色 PNG 且参与判定
- **第 7 批遗留 K1~K9**（详见 `docs/TODO.md`）：K1 网关不收图 / K2 无 embedding / K3 无 ASR-TTS / K4 WEBP 不剥 EXIF（手机拍的 WEBP 仍留 GPS）/ K5 `ILIKE` 无 `pg_trgm` 索引 / **K6 未配 `diewei.storage.endpoint` 时整个应用起不来**（`@ConditionalOnProperty(matchIfMissing=false)` + 构造器注入 → 多环境部署必须配齐）/ K7 `AgentPersona` 无 `voice_code` / K8 `ck_async_job_type` 仍满 10 值 / K9 空间同名口径与契约措辞不一致
- 阻塞项：无（用户确认是唯一门禁）
- 环境缺口：Android SDK 未装（仅打包 APK 需要）；无 sudo 权限；无 Chrome（用 Edge + CDP 截图）
- **接口契约真相源**：`docs/04-api/` 四份文档由 `tools/api/gen_openapi.py` 生成，**禁止手工编辑**；改接口必须改源数据后重跑，并用 `--check` 验证
- **错误码真相源**：`tools/api/api_errors.py`（112 业务码）→ `tools/codegen/gen_java_errorcode.py` → `diewei-common/.../ErrorCode.java`
- **限流真相源**：`tools/api/api_endpoints.py` 的 `RATE_LIMITS`（19 条）+ `ENDPOINTS` → `tools/codegen/gen_rate_policies.py` → `diewei-security/.../ratelimit/RateLimitPolicies.java`（19 策略 / 155 路由）。**禁止手工编辑生成的 Java**，提交前跑 `--check`。改阈值只改 `RATE_LIMITS`，展示串由 `render_rate_limit()` 渲染并自检
- **DDL 真相源**：`database/migrations/`（Flyway 唯一入口），构建期单向拷贝进 `diewei-boot` 的 `target/classes/db/migration`，**不得在 `diewei-server` 内另存一份**。**已交付的迁移只增不改**——需要补 DDL 就新建 Vn。**改完迁移必须重新 `mvn package` 再冒烟**，否则测的是上一版 schema
- **架构门禁**：`diewei-boot/src/test/.../ArchitectureTest.java`（AR-01~AR-08），**必须同时验 `mvn test` 与 `mvn clean package` 两个阶段**（两者的依赖形态不同，规则可见性会变）
- **失败响应必须能带 `data`**：`ApiResponse.fail(ErrorCode, String, T)` 三参重载（D-073）。`BizException.payload` 若不透传，1103 的 `lockedUntil`、1201 的 `current/limit`、1204 的 expected/actual 全部静默丢失。**断言只验 code 不验 data，等于没验结构化契约**
- **ORM 三个必踩坑**（实测）：①`Boolean` 字段不能手写 `isXxx()`，会与 Lombok 的 `getXxx()` 冲突导致 MyBatis `Illegal overloaded getter method`，整个实体映射失效——用 `hasXxx()`；②JSONB 列必须挂 `@TableField(typeHandler = JsonbStringTypeHandler.class)`；③`inet` 列必须挂 `InetStringTypeHandler`（**「PG 会隐式转换」是错的**）。②③都要同时加 `@TableName(autoResultMap = true)`
- **过滤器链**：`RequestIdFilter → CorsFilter → ClientInfoFilter → AdminOrUserTokenFilter → TenantContextFilter → RateLimitFilter → AuthorizationFilter → Controller`（`FilterOrder` 常量，相邻留 10 间隔）
- **开发态一键起服务**：`cd docker && cp .env.example .env && docker compose up -d postgres redis minio`（redis 宿主端口 6380，因 6379 被 Windows 侧占用）
- **门禁一键复现**：阶段 5 `bash database/scripts/gate_stage5.sh`；阶段 6 第 1~7 批 `bash database/scripts/gate_stage6_batch{1,2,3,4,5,6,7}.sh`；冒烟 `smoke_auth.sh` / `smoke_agent.sh` / `smoke_model.sh` / `smoke_chat.sh` / `smoke_byok.sh` / `smoke_memory.sh` / `smoke_worker.sh` / `smoke_knowledge.sh` / `smoke_media.sh`；演示 `bash database/scripts/serve_web.sh`
- **服务必须停着打包**：`mvn clean package` 在服务运行中执行会让 fat jar 的懒加载类抛 `ClassNotFoundException`，请求线程静默消失、curl 拿 `HTTP=000`（`/proc/PID/fd` 指向 `...jar.original (deleted)`）。用 `bash database/scripts/dev_rebuild.sh`
- **改未提交迁移的注释会触发 Flyway checksum 失败**（`Migration checksum mismatch for migration version 9`）：未交付的迁移可用 `flyway_repair.sh` 删历史重放（脚本幂等，重放后行数不翻倍）；**已交付的必须新建 Vn**
- **决策编号先登记再写代码**：第 5 批曾把代码注释写成 D-080~D-084（已被占用）导致 5 个文件 + 1 个迁移全要改，而改迁移注释又触发上面的 checksum 问题。正确顺序是先看 `DECISION_LOG.md` 末尾编号再动手

详见 `docs/PROJECT_PROGRESS.md`。
