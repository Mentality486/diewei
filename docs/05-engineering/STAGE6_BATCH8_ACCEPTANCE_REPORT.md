# 阶段 6 第 8 批验收报告：订阅 / 额度 / 用量 / 账号注销

> 批次：阶段 6 第 8 批（11 端点：额度 2 + 用量 2 + 套餐 1 + 订阅 3 + 注销 3）
> 完成时间：2026-12-07
> 门禁：`bash database/scripts/gate_stage6_batch8.sh` → `ALL_GATES_PASSED`
> 提交：`feat(billing): 订阅/额度/用量 + 账号注销冷静期与全量清除（第 8 批）`

---

## 1 本批目标与计划任务

### 1.1 目标

让用户看得见「我用掉了什么、我还剩多少、我买了什么」，并让「把我的数据彻底删掉」这件事第一次真正可执行。

这一批有一个特殊之处：**11 个端点里有 9 个是纯查询**，真正的难点不在接口，而在最后那条注销链路——它要在异步任务里按外键拓扑序清掉 44 张业务表、把三张事实表脱敏保留、再删掉用户与租户，全程用户只能看到「处理中」。查得对不对，用户一眼能看出；删得干不干净，用户永远看不出。

### 1.2 开工前的待决问题

| # | 问题 | 结论 |
| --- | --- | --- |
| 1 | 注销要不要新开一个 `JobType` | 不能：`ck_async_job_type` 已满 10 值（`MEMORY_EXTRACT`…`GROWTH_REFRESH`），`DELETION` 已被记忆删除占用。**复用 `DELETION`，按载荷 `scopeType` 分派**（`FULL_ACCOUNT` vs `SINGLE_MEMORY`/`MESSAGE_RANGE`）。落成 **D-126** |
| 2 | 库的注销状态 6 值 vs 契约 5 值 | 库是 `PENDING/SCHEDULED/RUNNING/SUCCEEDED/FAILED/CANCELLED`，契约是 `COOLING/RUNNING/SUCCEEDED/FAILED/CANCELLED`。**在出口折叠 `PENDING`+`SCHEDULED`→`COOLING`**，不改库——两个部分索引（`ix_deletion_due`、`ux_deletion_active`）的条件写死了 `'PENDING','SCHEDULED'`。落成 **D-127** |
| 3 | 三张事实表要「脱敏保留 3 年」，但其中两张禁止 UPDATE | `audit_log` 与 `quota_transaction` 挂 `trg_*_append_only`（`BEFORE DELETE OR UPDATE`）。**`SET LOCAL diewei.allow_append_only_mutation='on'`**（随事务结束失效，不漏到连接池）。落成 **D-128** |
| 4 | `subject_hash` 的盐从哪来 | 无现成配置项。新建 `diewei.crypto.subject-salt`，**刻意不给默认值，缺配置时写 `null` 而非裸哈希**——`sha256(user_id)` 对从 1 开始的连续整数几秒就能反查，而且空值与裸哈希在库里长得一模一样，事后无法区分。落成 **D-129** |
| 5 | `GET /plans` 是 `auth=NONE`，但过滤器默认全拦 | 加入 `AdminOrUserTokenFilter.PUBLIC_PATHS`（白名单语义：**漏加一个即 401，比黑名单漏加一个即裸奔安全**）。落成 **D-130** |
| 6 | 支付通道没接入，用户点「升级到 PRO」怎么办 | **返 1706 + 写 `RESULT_FAILURE` 审计**（`detail.intent=PAYMENT_CHANNEL_UNAVAILABLE`），不伪造成功、不擅自改 `plan_code`。降级到 FREE 是免费操作，直接执行。落成 **D-131** |
| 7 | 失败留痕写在业务事务里，会被随后的异常回滚 | `BillingAudit` 拆三方法：`record`（跟事务）/ `recordIndependent`（`TransactionTemplate` + `REQUIRES_NEW`）/ `recordAnonymized`（`tenant_id=null`）。落成 **D-132** |
| 8 | 注销后用户还能撤销吗 | 不能，如果按契约字面实现：吊销全部会话 + `login` 返 1113 = 冷静期变成倒计时。**保留发起申请那条会话 + `refresh` 放行 `PENDING_DELETION`**（依据：契约 `refresh` 端点 errors 里本来就没有 1113）。落成 **D-133** |
| 9 | 定时任务线程里 `async_job.tenant_id` 是 NULL | `RedisJobQueue` 从 `TenantContext.peek()` 取租户，`@Scheduled` 线程没有 HTTP 请求。**`JobQueue` 加显式 `tenantId` 重载**。落成 **D-134** |
| 10 | `estimatedCost` 从哪算（`model_usage.amount` 恒 0） | 按 `model_definition.input_price_per_1k/output_price_per_1k` 现场算；账单金额等接支付再补。落成 **D-135** |

### 1.3 计划交付物

- 额度 2 端点（`GET /quota`、`GET /quota/transactions`）
- 用量 2 端点（`GET /usage/summary`、`GET /usage/by-model`）
- 套餐 1 端点（`GET /plans`，公开）
- 订阅 3 端点（`GET /subscription`、`POST /subscription/change`、`POST /subscription/cancel`）
- 注销 3 端点（`POST /account/deletion-request`（202）、`GET /account/deletion-request`、`POST /account/deletion-request/cancel`）
- `DataDeletionRequest` 实体 + Mapper、`AccountPurgeMapper`（外键拓扑序清除）
- `AccountDeletionSweeper`（`@Scheduled`）+ `AccountPurgeService`（执行器）
- `MemoryDeletionJobHandler` 的 `FULL_ACCOUNT` 分派
- 冒烟 `smoke_billing.sh`、门禁 `gate_stage6_batch8.sh`
- 单测 `BillingRulesTest`

### 1.4 实际交付（无删减）

全部交付，端点数量与计划一致：**11 个**。另额外交付 `BillingRulesTest`（29 条）与 `JobQueue` 显式租户重载。

---

## 2 规模

| 指标 | 本批前 | 本批后 | 增量 |
| --- | --- | --- | --- |
| main 文件数 | 342 | **373** | **+31** |
| main 行数 | 37027 | **40578** | **+3551** |
| test 文件数 | 21 | **22** | **+1** |
| test 行数 | 3797 | **4177** | **+380** |
| 单测用例 | 225 | **254** | **+29** |
| 迁移文件 | 12 | **12** | **0**（本批无新增迁移） |
| 迁移行数 | 3075 | **3075** | 0 |
| fat jar 字节 | 95043580 | **95107926** | +64KB |

「+31 个文件」= 新建 33 个 − 删除 3 个（`application/me/QuotaAccountView.java`、`QuotaSummaryView.java`、`SubscriptionView.java` 迁到 `application/billing`）+ 1 个测试文件另计。

新建文件 33 个 / 3010 行：

| 层 | 文件 |
| --- | --- |
| `domain`（5） | `user/entity/DataDeletionRequest`、`user/mapper/DataDeletionRequestMapper`、`user/mapper/AccountPurgeMapper`、`system/model/UsageSummaryRow`、`system/model/UsageByModelRow` |
| `application.billing`（22） | `AccountDeletionMappings`、`AccountDeletionService`、`AccountDeletionSweeper`、`AccountDeletionView`、`AccountPurgeService`、`BillingAudit`、`BillingMappings`、`PlanFeatures`、`PlanService`、`PlanView`、`QuotaAccountView`、`QuotaQueryService`、`QuotaSummaryView`、`QuotaTransactionListView`、`QuotaTransactionView`、`SubjectHasher`、`SubscriptionService`、`SubscriptionView`、`UsageByModelView`、`UsageQueryService`、`UsageSummaryView`（+ 迁入 3 个视图，已在 22 内） |
| `api.billing`（8） | `PlanController`、`QuotaController`、`UsageController`、`SubscriptionController`、`AccountDeletionController`、`dto/AccountDeletionRequest`、`dto/SubscriptionChangeRequest` |
| `test`（1） | `BillingRulesTest` |

修改既有 15 个文件（`+336/-147`），其中值得点名的是：

- `application/me/MeService.java`（110 行改动）：删掉 `byokAllowed()` 恒 `true`、`planName=planCode` 两处将就，改为委托 `QuotaQueryService`/`SubscriptionService`
- `security/queue/RedisJobQueue.java` + `common/port/JobQueue.java`：显式 `tenantId`
- `worker/job/handler/MemoryDeletionJobHandler.java`：`FULL_ACCOUNT` 分派
- `security/filter/AdminOrUserTokenFilter.java`：白名单加 `/api/v1/plans`
- `application/auth/AuthService.java`：`refresh` 放行 `PENDING_DELETION`
- `domain/billing/mapper/{QuotaTransactionMapper,SubscriptionMapper,SubscriptionPlanMapper}.java`、`domain/system/mapper/ModelUsageMapper.java`、`domain/user/mapper/AppUserMapper.java`：五个查询/写入方法

---

## 3 技术决策

十条全部落在 `docs/DECISION_LOG.md` 的 **D-126 ~ D-135**，此处只记「为什么」中最容易被后人改错的部分。

### 3.1 注销复用 `JobType.DELETION`（D-126）

`JobDispatcher` 在构造期按 `jobType()` 建索引，**同一个 `jobType` 注册两个 handler 会让应用直接启动失败**。而 `ck_async_job_type` 的取值集合已经满 10 个、与 Java 枚举一一对应，加值要新建迁移。所以「账号注销」与「记忆删除」共用一个 handler，在 `handle()` 开头按载荷 `scopeType` 分派：

```java
if (DataDeletionRequest.SCOPE_FULL_ACCOUNT.equals(scopeType)) { handleFullAccount(envelope, payload); return; }
if (!SINGLE_MEMORY.equals(scopeType) && !MESSAGE_RANGE.equals(scopeType)) { log.info("非记忆删除任务，跳过…"); return; }
```

这也解释了为什么 `MemoryDeletionJobHandler` 从第 6 批起就一直写着「账号注销（FULL_ACCOUNT）走别的处理器」——那句话现在兑现了，只是兑现方式是同一个类。

### 3.2 脱敏必须开闸，且必须重写幂等键（D-128）

`audit_log` 与 `quota_transaction` 上挂的是 `diewei_forbid_append_only_mutation()`：

```sql
IF coalesce(current_setting('diewei.allow_append_only_mutation', true), 'off') = 'on' THEN RETURN OLD/NEW; END IF;
RAISE EXCEPTION 'table % 是追加型表，禁止 %…' USING ERRCODE = 'restrict_violation';
```

`SET LOCAL` 是事务级的，不会漏到连接池的下一次请求——这比在数据源上放开安全得多。

真正花时间的是第二件事。`quota_transaction` 有唯一索引 `ux_quota_tx_idem (tenant_id, idempotency_key)`。脱敏把 `tenant_id` 压成 0、`idempotency_key` 保留原样（`chat:<消息id>:settle`），于是**第二个租户注销时必然撞键**：

```
ERROR: duplicate key value violates unique constraint "quota_transaction_p0_tenant_id_idempotency_key_idx"
```

修法是 `idempotency_key = 'anonymized:' || id`——仍非空、仍唯一、不再指向任何业务对象。同一个处理还顺带解决了另一个隐患：原键能反查到具体消息，保留它等于脱敏只做了一半。

`model_usage` 与 `audit_log` 只有 `(id, created_at)` 主键，不会撞，因此只需清主体列。

### 3.3 冷静期的三条契约互相冲突（D-133）

三条要求同时成立时系统是死的：

1. 提交注销 → 吊销全部会话（安全）
2. 冷静期内可撤销（产品）
3. `PENDING_DELETION` 状态登录返 1113（契约）

access token 只活 15 分钟。第 1 条做满、第 3 条成立，则用户提交后 15 分钟内没反悔，之后就**再也进不来，撤销接口永远调不到，7 天后必被删**。

折中：**保留发起申请那台设备的会话**（它刚刚用密码确认过身份），并让 `refresh` 放行 `PENDING_DELETION`——依据是契约 `refresh` 端点的 errors 列表里本来就没有 1113，只有 `login` 有。残留风险写进 R-BLG-02：用户若主动退出那台设备，仍需人工介入。

### 3.4 定时任务线程没有租户上下文（D-134）

`RedisJobQueue` 一直以来用 `TenantContext.peek()` 取租户写进 `async_job.tenant_id`，`null` 表示「平台内部任务」——这个语义对媒体清理是对的，对注销是错的：注销删的是具体租户的数据，任务行标成「平台内部」等于放弃了按租户审计。

`@Scheduled` 线程没有 HTTP 请求，`TenantContext` 永远是空的。修法是给 `JobQueue` 端口加一个 `default` 方法（显式 `tenantId`），默认实现忽略它转调旧方法，所以既有的测试替身与调用点不受影响。

### 3.5 视图迁到 `application.billing`，`MeService` 改为委托（D-135）

第 8 批之前，`GET /me` 里的 `quota` 与 `subscription` 两块是 `MeService` 自己拼的，带着三处将就：`byokAllowed()` 硬返 `true`、`planName` 直接拿 `planCode` 顶上、`SubscriptionView` 没有 `entitlements`。

现在同一份数据有两个入口（`/me` 与 `/quota`），**两份实现必然漂移成两个余额**。所以视图迁到 `application.billing`，`MeService` 只做委托 + 兜底：

```java
try { return quotaQueryService.summary(tenantId, userId); }
catch (BizException e) { log.warn("额度摘要不可用，/me 降级返回 null：{}", e.displayMessage()); return null; }
```

兜底的理由是 `/me` 是 App 启动第一个请求，不能因为 `1701`（TOKEN 账户缺失）就让首页打不开；但 `/quota` 该报错就报错。

---

## 4 验证记录

### 4.1 冒烟（`bash database/scripts/smoke_billing.sh`）

| 轮次 | 结果 | 说明 |
| --- | --- | --- |
| 第 1 轮 | **71 / 24** | 4 条断言写法错、4 个真缺陷（见 §6） |
| 第 2 轮 | **91 / 6** | 修完 3.5 个真缺陷；剩 5 条断言口径 + 1 条 `async_job.tenant_id` |
| 第 3 轮 | **96 / 13** | 补出「连续第二轮注销」用例，炸出脱敏撞唯一索引 |
| 第 4 轮 | **117 / 0** | `SMOKE_BILLING_PASSED` |

117 条断言覆盖：

- **公开接口**：`GET /plans` 免登录 200、`tier` 序列化成 `"0"`、FREE `monthlyTokenQuota=200000` / `knowledgeDocLimit=3` / `agentLimit=1` / `features.byok=true`、PRO 价格 `39`（数值比较，容忍 `39.0`）
- **额度**：`availableAmount` 与库一致、无 STORAGE 账户时给 `null` 而不是编一个 0、`resetAt` 无订阅时为 `null`、`canUseBYOK` 来自套餐
- **流水**：新账号只有 1 条 GRANT 时的边界（`hasMore=false`、`nextCursor` 为空、带空游标报 1001）、真发一条对话后分页两页不重复且倒序、`SETTLE` 金额非负、`quotaType` 过滤、非法值报 1001
- **用量**：默认 30 天、`prompt+completion=total`、全成功时 `failureRate=0`、`estimatedCost > 0`、`currency=CNY`、空区间不报错、按模型列表的 `modelCode` 不是 `unknown`
- **订阅**：无订阅 `data` 为 `null`（字段被 `non_null` 省略）、`cancel` 报 1705、`change` 缺幂等键报 1013、超长报 1001、不存在的套餐报 1704、付费档报 1706、同键不同参报 1012、同键同参幂等、换 FREE 不建行
- **注销**：密码错报 1907、202 + `status=COOLING` + 库落 `PENDING` + `scope_type=FULL_ACCOUNT` + `execute_at` 恰好 7 天 + `subject_hash` 非空 + `app_user.status=PENDING_DELETION` + 只剩 1 条未吊销会话 + 审计有 `request_deletion`、重复申请报 1906 且不多建行、冷静期内重新登录被 1113 拒（契约要求）、冷静期内可查剩余天数、撤销后 `CANCELLED`/`cancellable=false`/账号恢复 `ACTIVE`/重复撤销幂等/撤销后能重新登录
- **执行**：`SUCCEEDED` + `finished_at` + `step_status` 非空、Agent / 会话 / `app_user` / `tenant` / `quota_account` 全 0 行、`quota_transaction` 已脱敏且保留、`audit_log` 该租户 0 行、`model_usage` 无残留、`async_job` 收敛且 `tenant_id` 非空、worker 与 api 均无 ` ERROR `

### 4.2 单测

`cd diewei-server && mvn -o -B test` → **BUILD SUCCESS**

| 模块 | 用例 |
| --- | --- |
| `diewei-common` | 26 |
| `diewei-domain` | 9 |
| `diewei-security` | 32 |
| `diewei-gateway` | 18 |
| `diewei-application` | **161**（含新增 `BillingRulesTest` **29**） |
| `diewei-boot`（ArchUnit） | 8 |
| **合计** | **254** |

`BillingRulesTest` 分组：流水类型映射 / 备注脱敏 / 注销状态映射 / 套餐 features 解析 / BYOK 判定 / 游标编解码 / `quotaType` 归一与 limit 夹紧 / 用量区间半开规则 / 失败率与成本标度。

### 4.3 门禁（`bash database/scripts/gate_stage6_batch8.sh`）

`ALL_GATES_PASSED`，EXIT=0。八组：

| 组 | 内容 | 结果 |
| --- | --- | --- |
| 1 | `mvn test` | 0（254 用例） |
| 2 | `mvn clean package -DskipTests` | 0（jar 95107926） |
| 3 | 三个生成器 `--check` | 0 / 0 / 0（157 接口 / 111 错误码 / 219 schema） |
| 4 | `pnpm build` | 0（4.29s） |
| 5 | `flutter analyze` + `flutter test` | 0 / 0（No issues / All tests passed） |
| 6 | `smoke_billing.sh` | 0（117 / 0） |
| 7 | 十套回归冒烟 | 0（见下） |
| 8 | 外部依赖（网关 / embeddings / MinIO） | 0 |

**第 7 组是本批特意加的**：本批动了四个横切面——`JobQueue` 新重载、`AuthService.refresh` 放行 `PENDING_DELETION`、`MeService` 改委托、`PUBLIC_PATHS` 加 `/plans`——任一处写错，症状会出现在别的批次。十套回归结果：

| 冒烟 | 断言 | 失败 |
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

第 8 组：`GATEWAY_MODELS=group/never-stuck,workbuddy/hy4flash-free,workbuddy/deepseek-v4.1-flash`、`EMBEDDINGS_ENDPOINT_HTTP=404`（R-EXT-09 已知缺口，只记录）、`S3_HEALTH=200 S3_BUCKET_PROBE=403 S3_BUCKET=diewei`。

---

## 5 实现要点

### 5.1 注销链路

```
POST /account/deletion-request (202)
  ├─ passwordHasher.matches(...)                     → 不符 1907
  ├─ findActive(...)                                 → 有则 1906
  ├─ data_deletion_request(scope=FULL_ACCOUNT, status=PENDING, execute_at=now+7d)
  │    └─ insertIgnoreActive: ON CONFLICT DO NOTHING → 返 0 则再查一次抛 1906
  ├─ app_user.status = PENDING_DELETION
  ├─ revokeAllOfUser(userId, currentSessionId, USER_ACTION)   ← 保留发起会话（D-133）
  └─ audit(actor=USER, action=request_deletion, result=SUCCESS)

AccountDeletionSweeper  @Scheduled(initialDelay=120s, fixedDelay=600s), 每批 20
  ├─ listDue(now)  WHERE status IN ('PENDING','SCHEDULED') AND execute_at <= now   ← 走 ix_deletion_due
  ├─ markScheduled(id)  PENDING → SCHEDULED      ← 先置位再投递，投递失败下轮还能捞
  └─ jobQueue.enqueue(DELETION, tenantId 显式, "account-deletion:<id>", payload, 3, 3)

MemoryDeletionJobHandler.handle()  按 scopeType 分派 FULL_ACCOUNT
  ├─ findById(requestId) → 状态非 SCHEDULED/RUNNING 则跳过（幂等）
  ├─ claim(id)  SCHEDULED → RUNNING             ← 返 0 表示别的 worker 抢到
  ├─ AccountPurgeService.purge(request, keepJobId)
  │    ├─ SET LOCAL diewei.allow_append_only_mutation='on'
  │    ├─ 44 张表按外键拓扑序 DELETE（每阶段写 step_status，断点可续）
  │    ├─ 3 张事实表脱敏（quota_transaction 键改写，D-128）
  │    ├─ DELETE app_user
  │    └─ 租户内无用户 → DELETE tenant
  └─ finish() → markSucceeded + settleAccountJob
```

### 5.2 按外键拓扑序删 44 张表

顺序不是随便排的：库里有 40+ 条 `NO ACTION` 外键，删父行会被数据库拒绝。`AccountPurgeMapper` 的方法顺序就是拓扑序（子 → 父）：

```
knowledge_embedding → knowledge_chunk → knowledge_document → knowledge_space
media_analysis / audio_transcript / audio_processing_job / media_cleanup_task
message_part → message_media → channel_message_mapping → message → conversation_summary → channel_session
memory_source → memory_version → memory_confirmation → memory_conflict → memory_retrieval_log
  → agent_memory → memory_deletion_task
reminder_execution_log → reminder → key_event
agent_persona_version → agent_persona → agent_setting → agent_model_config → agent_growth_profile
  → conversation → agent
media_asset
job_execution_log → async_job(排除自身) → mail_send_log → channel_binding
speech_generation → user_session → user_device → user_api_key → user_setting → user_profile
  → user_role → entitlement → subscription → quota_account
app_user → tenant
```

两条防护写进类注释，不是为了好看，是因为写错了测试库（只有一个租户）完全正常：

1. **不靠外键级联**——补 `CASCADE` 等于「误删一行静默抹掉全部数据」，这是第 7 批 D-114 的教训
2. **每个方法都带 `AND tenant_id = ?`**——漏写会让所有租户一起被清空

### 5.3 用例设计的两个关键点

**连续注销两轮。** 第 1 轮只注销一个账号，脱敏撞唯一索引的问题是绿的。第 2 轮才有第二个租户进入 `tenant_id=0` 那一格。这个缺陷（R-BLG-01）正是靠「跑第二遍」才暴露。

**真发一条对话再断言用量。** 只靠注册赠送那一条 GRANT，翻页永远只有一页、`totalTokens` 永远 0、`estimatedCost` 永远 0——那样验的其实是「接口返回 200」。现在第 5b 节会建 Agent、建会话、真发一条消息，然后断言 `RESERVE`/`SETTLE` 流水存在、`estimatedCost > 0`、按模型的 `modelCode` 不是 `unknown`。

顺带被这条用例钉住的还有：FREE 档 `agent_limit=1`——第二次建 Agent 断言 `1201`。这本来是个「顺手加上的 bonus」，结果变成对产品约束的真断言。

---

## 6 缺陷与修正

本批 7 个实现缺陷，全部是「第一轮全绿、第二轮才炸」或「断言看起来通过但证明不了任何事」型。

### 6.1 失败审计被自身事务回滚（→ D-132）

`POST /subscription/change` 到付费档要返 1706 并留一条「用户想买但支付没接」的审计。第一版写成：

```java
audit.record(..., AuditLog.RESULT_FAILURE, detail("PAYMENT_CHANNEL_UNAVAILABLE", ...));
throw new BizException(ErrorCode.SUBSCRIPTION_STATE_INVALID, "支付通道尚未接入…已记录你的意向…");
```

`change()` 是 `@Transactional`，`throw` 把审计一起回滚——**「已记录你的意向」是句谎话**。这和第 7 批 D-111 同型（失败状态必须 `REQUIRES_NEW`），只是这次受害者是审计而不是业务状态。

修法：`BillingAudit` 增加 `recordIndependent`，用 `TransactionTemplate` + `PROPAGATION_REQUIRES_NEW` 执行。**没有用自调用注解**——同 Bean 内调用不走代理，第 7 批已经踩过一次。

### 6.2 注销后无法撤销（→ D-133）

第一版照契约字面实现：申请 → `revokeAllOfUser(userId, null, ...)` 吊销全部会话。冒烟第 12 节「冷静期内仍可登录」红，随后 1906/冷静期查询/撤销三节全部 401。

根因不是实现 bug，是三条契约互相矛盾（见 §3.3）。修法保留发起会话 + `refresh` 放行。**修完之后冒烟第 12 节的断言从「仍可登录」改成「重新登录被 1113 拒」**——因为契约确实要求 login 拒绝，改的是「用户还有一条活着的会话」这件事。

### 6.3 定时任务线程没有租户上下文（→ D-134）

`async_job` 里那条 `DELETION` 任务 `status=SUCCEEDED` 但 `tenant_id=NULL`，冒烟按 `tenant_id` 查不到，误判成「任务没收敛」。

查了半天才发现不是删多了也不是删少了，而是**写入时就没有租户**：`RedisJobQueue` 从 `TenantContext.peek()` 取，`@Scheduled` 线程里恒为 `null`。

### 6.4 脱敏撞唯一索引（→ D-128，R-BLG-01）

见 §3.2。**第一个账号注销成功、第二个必然抛 `DuplicateKeyException`**，且整个事务回滚 = 注销永远做不完。这条是补了「连续注销两轮」用例才炸出来的，也是本批最值得记住的一个。

### 6.5 脱敏之后又写回一条带租户的审计（→ D-132 `recordAnonymized`）

`AccountPurgeService.purge()` 先 `anonymizeAuditLogs(tenantId)`，之后为了记「删了多少行」又调了一次 `audit.record(tenantId, userId, ...)` → 注销完成后该租户仍有审计残留。修法是这条改用 `recordAnonymized`（`tenant_id=null`、`actorType=SYSTEM`），语义上也更对：执行者确实不是用户。

### 6.6 执行器删掉了自己的任务行（→ D-126 `keepJobId`）

`purgeAsyncJobs(tenantId)` 把本租户所有 `async_job` 都删了，包括正在跑的这一条 → 回查 `findActiveByDedup` 返 `null` → 状态永不落库、行也消失了。修法是加 `AND (#{keepJobId} IS NULL OR id <> #{keepJobId})`。

### 6.7 `scaleCost(null)` 与 `scaleCost(零)` 给出两种 JSON 形态（→ `UsageQueryService` 修正）

`cost == null ? BigDecimal.ZERO : cost.setScale(6)` 让「没有用量」时输 `0`、「用量为零」时输 `0.000000`。前端做数值对齐时会跳一格。修法是先归一再 `setScale`。这个是单测抓到的，冒烟抓不到。

### 6.8 五类假断言（教训，非代码缺陷）

| 假断言 | 真相 |
| --- | --- |
| `estimatedCost` 期望 `0.000000` | Jackson 把 `BigDecimal.ZERO.setScale(6)` 输出成 `0.0`；数字比较要按数值 |
| `data 为 null` 用 `d["data"]` | `spring.jackson.default-property-inclusion: non_null` 会把 `data:null` 整个字段省掉 → KeyError 被 `2>/dev/null` 吞掉，打印空串看起来像「通过」 |
| `limit=2` 期望返回 2 条 | 新账号只有 1 条 GRANT 流水，返回 1 条是**正确行为** |
| `nextCursor` 非空 | 同上，只有一页时本来就该为空 |
| 冷静期内「仍可登录」 | 契约要求 1113 拒绝；这条断言本身就是错的 |

**共性**：这些断言在实现完全错误时也会绿，因为它们的期望值来自「我以为的」，不是「契约写的」或「库里的」。

---

## 7 质量自检（对照 AGENTS.md §5 十条禁令）

| # | 禁令 | 自检 |
| --- | --- | --- |
| 1 | 不建空类 / 空文件冒充完成 | 33 个新文件全部有实现；`AccountPurgeMapper` 44 个方法就是 44 条 SQL，无占位 |
| 2 | 不用假数据冒充真实数据 | 冒烟第 5b 节真建 Agent、真发对话、真调上游；注销是真删库（断言五张表行数归零），不是断言 200 |
| 3 | 不用 Mock 冒充真实模型调用 | 全批无 Mock；`BillingRulesTest` 只测纯函数（映射、游标、区间、标度），不 mock 依赖 |
| 4 | 不构建就声称完成 | 每轮改完都 `mvn install`；门禁第 2 组 `mvn clean package` 通过 |
| 5 | 不测试就声称通过 | 冒烟 117 条 + 单测 254 条 + 十套回归 417 条，全部实跑并留日志 |
| 6 | 不硬编码密钥 | `subject-salt` 走环境变量 `DIEWEI_SUBJECT_SALT`，**刻意无默认值**；`docker/.env` 只放 dev 值 |
| 7 | 不跳过权限校验 | 11 端点全部从 `Identity` 取主体；`AccountPurgeMapper` 每个方法都带 `tenant_id`；`GET /plans` 是唯一公开接口且不带任何主体数据 |
| 8 | 不吞异常、不做无退避无限重试 | `BillingAudit` 的 catch 只 log（审计是旁路）；`QuotaService` 保留 `MAX_ATTEMPTS=3`；`AccountDeletionSweeper` 失败只 log 并等下轮；任务重投走 `markRetry` 有 `maxAttempts` |
| 9 | 不擅自改产品边界 | 付费档返 1706 而不是伪造成功（D-131）；冷静期保留会话是**向用户可撤销**这个产品承诺靠拢，不是放宽删除（D-133） |
| 10 | 不确定的第三方能力必须标注 | 支付通道未接入 → 1706 + 意向审计，没有编造「已购买」；`estimatedCost` 明确写「估算」，账单金额等接支付 |

---

## 8 出口条件逐条核对

| 条件 | 结果 |
| --- | --- |
| 11 个端点全部可用 | ✅ 契约路径、方法、状态码（含 `GET /plans` 免登录、注销 202）全部对上 |
| 每个端点有端到端断言 | ✅ 117 条 |
| 库 ↔ 契约差异有集中映射 | ✅ `BillingMappings` / `AccountDeletionMappings` / `PlanFeatures` |
| 注销能真的删干净 | ✅ 五张表归零 + 两张事实表脱敏 + `async_job` 收敛 |
| 冷静期可撤销 | ✅ 撤销链路 7 条断言 |
| 不破坏既有功能 | ✅ 十套回归 417 条断言 0 失败 |
| 单测 | ✅ 254（+29） |
| 门禁一键复现 | ✅ `bash database/scripts/gate_stage6_batch8.sh` → `ALL_GATES_PASSED` |
| 治理文档同步 | ✅ `PROJECT_PROGRESS.md` §五之十五 / `DECISION_LOG.md` D-126~D-135 / `TODO.md` 第 8 批节 + B1~B8 / `RISK_REGISTER.md` 第二节 + 两行复盘 / `AGENTS.md` §10 |
| 迁移只增不改 | ✅ 本批无 DDL 变更 |

---

## 9 缺口与风险

新增 3 条（详见 `docs/RISK_REGISTER.md`）：

| 编号 | 风险 | 等级 | 现状 |
| --- | --- | --- | --- |
| **R-BLG-01** | 脱敏后的记录会撞业务唯一索引 | P1 | **已修**（D-128 改写 `idempotency_key`）；保留登记是因为「以后新增事实表要检查有没有带主体的唯一索引」 |
| **R-BLG-02** | 冷静期与登录闸互相锁死 | P1 | **已缓解**（D-133），残留：用户若主动退出那台设备，仍需人工介入 |
| **R-SEC-08** | `subject_hash` 的盐只靠环境变量 | P2 | 盐丢失 → 存量哈希无法再对上；盐泄露 → 「不可逆」不成立 |

关闭 1 条：**R-ARC-05「注销/删除不彻底」**——阶段 3 只给了「运维手工跑 `anonymize_and_purge_account.sql`」的脚本，本批包成了接口 + 异步执行器。

未解决问题（`docs/TODO.md` B1~B8）：

- **B1 额度并发压测**（R-ARC-04，**连续 8 批未关闭**）：本批把额度从内部机制变成用户可见账本，并发错账会被用户直接看见；第 9 批还会加「管理员调额度」写入路径
- **B2 数据导出**：`JobType.EXPORT` 至今无 handler
- **B3 冷静期撤销依赖保留会话**：见 R-BLG-02
- **B4 `subscription` 表从未写入**：`change` 到付费档被 1706 挡住，所以库里 0 行；接支付后要补正向路径
- **B5 `entitlement` 表 0 行**：`entitlements` 现取套餐 `features`，促销/补偿型单独授予未实现
- **B6 PRO `agent_limit=1` 与 FREE 相同**：疑似漏填，等用户确认
- **B7 `billing_rule` 全仓零读取**：价格只用于展示，计费引擎未接
- **B8 盐只在 `docker/.env`**：见 R-SEC-08

---

## 10 下一批

**阶段 6 第 9 批：后台接口 + RBAC（54 端点）**。

开工前必须做的两件事：

1. **R-ARC-04 额度并发压测**（连续 8 批未关闭）。第 9 批会给后台加「管理员调额度」，写入路径多一条，在此之前必须先把现有预扣/结算在并发下的行为测出来
2. **R-EXT-09（无 embedding 上游）**仍在，向量召回的真实效果至今没有一条验证

---

## 附：本批命令速查

```bash
# 编译 / 打包（服务必须停着）
cd diewei-server && mvn -o -B -q -DskipTests install -Dmaven.test.skip=true

# 单测（含 ArchUnit）
cd diewei-server && mvn -o -B test

# 只跑本批单测
cd diewei-server && mvn -o -B -pl diewei-application -am test \
  -Dtest=BillingRulesTest -Dsurefire.failIfNoSpecifiedTests=false

# 冒烟（约 2 分钟；worker 段等 3 分钟）
bash database/scripts/smoke_billing.sh
#   PASS=117 FAIL=0 / SMOKE_BILLING_PASSED

# 门禁八组（约 12 分钟）
bash database/scripts/gate_stage6_batch8.sh
#   ALL_GATES_PASSED

# 查库（psql 只在容器里）
docker exec diewei-postgres psql -U diewei -d diewei -t -A -c "SELECT ..."
```
