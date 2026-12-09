# TODO — DIEWEI 待办与阻塞

> 每轮更新。`[ ]` 未开始 / `[~]` 进行中 / `[x]` 完成 / `[!]` 阻塞。
> 阻塞项必须写清"卡在哪、需要谁、需要什么"。

---

## 阶段 1（需求分析 + PRD）

- [x] 读总控提示词并梳理全部需求
- [x] 冲突检测与裁决（C1–C14）
- [x] 明确第一阶段只做 App + 后台
- [x] 明确 Android/iOS 交付范围（C11）
- [x] 明确 App 与后台职责边界（C7）
- [x] 明确 MVP 与后续版本（MVP_SCOPE.md）
- [x] 用户流程设计（USER_FLOWS.md，F-01~F-13）
- [x] App 页面结构（APP_PAGE_LIST.md，P-01~P-98）
- [x] 后台页面结构（ADMIN_PAGE_LIST.md，A-01~A-111）
- [x] 验收标准（ACCEPTANCE_CRITERIA.md）
- [x] 风险清单（RISK_REGISTER.md）
- [x] 根目录治理文档（AGENTS.md / README.md / PROGRESS / DECISION_LOG / TODO）
- [x] git 仓库初始化并提交阶段 1 基线（`a6fbbc3`、`f7f6d37`）
- [x] 阶段 1 验收报告（`docs/01-product/STAGE1_ACCEPTANCE_REPORT.md`）
- [x] **用户确认阶段 1**（m00209「确认」）

---

## 阶段 2（系统架构）— 文档已完成，待校验与确认

- [x] ARCHITECTURE.md（分层、模块、依赖方向、上下文图、C1–C14、TBD 挂接、表级归属 63/63）430 行
- [x] MODULE_DESIGN.md（模块职责与边界、真实签名、错误码分段、ArchUnit 规则）589 行
- [x] SEQUENCE_DIAGRAMS.md（F-01~F-13 实现级时序 + 后台时序）900 行
- [x] DATA_FLOW.md（记忆流水线、上下文预算、向量与分区、规模估算）442 行
- [x] DEPLOYMENT_ARCHITECTURE.md（单机 Compose、15G 内存配比、备份恢复、监控阈值）381 行
- [x] TECH_STACK_DECISION.md（含被否方案与被否理由）210 行
- [x] NON_FUNCTIONAL_DESIGN.md（延迟预算、缓存、幂等、STRIDE、容量、已知缺口）328 行
- [x] ARCHITECTURE_REVIEW.md（15 项核对 + Q1~Q20 自检 + 10 条自我批评 + 6 个待决项）
- [x] DECISION_LOG 追加 AD-01~AD-15（D-019~D-033）与 D-034 挂起项
- [x] **Mermaid 图渲染校验**：33 图块，`mermaid.parse()` OK 33/33 + jsdom 真渲染 RENDERED 33/33
- [x] 一致性校验：FR 分组 19/19、冲突 14/14、TBD 6/6、PRD 表 63/63、表格列数 0 不一致
- [x] 阶段 2 验收报告 `docs/02-architecture/STAGE2_ACCEPTANCE_REPORT.md`
- [x] git 提交阶段 2 基线（`dd065ed`）
- [x] **用户确认阶段 2**（m00552「确认」）

### 阶段 2 遗留待决（D-034）的当前状态

- [x] ①`agent_draft` 存储介质 → **阶段 3 决定不落库**：草稿只在 App 本地（`user_setting.extra` 不含草稿），服务端不建表。理由：草稿是随输入实时变化的高频小数据，落库成本远高于收益，且跨设备恢复价值低。
- [x] ②`quota_transaction` / `audit_log` 注销后处理 → **已拍板（D-041）**：三张事实表脱敏保留 3 年，其余物理删除；DDL + 注销脚本 + 保留期清理已落地并验证
- [ ] ③记忆提取触发策略：每条消息 or 阈值触发 — 阶段 6 定默认值（建议每条）
- [ ] ④平台模型清单与初始额度数值 — **需用户输入**（阶段 3 已用占位值 `PENDING_CONFIRM`，见 D-040）
- [x] ⑤向量维度与是否用 `halfvec` → **已关闭**：1536 维 + `halfvec` + HNSW（TBD-05 关闭，D-036/D-037）
- [ ] ⑥ASR/TTS 供应商 — TBD-02

---

## 阶段 3（数据库）— 已完成，待用户确认

- [x] ER_DIAGRAM.md（11 张 Mermaid ER 图，脚本生成 + jsdom 真渲染 11/11）1502 行
- [x] DATA_DICTIONARY.md（63 表 / 854 列全量，含类型、可空、默认值、列注释）1454 行
- [x] DDL 脚本 + Flyway 迁移：`V1`~`V6` 共 6 份 2650 行，63 表（含 4 张分区表）
- [x] INDEXES_AND_CONSTRAINTS.md（274 约束 = PK 63 / FK 102 / CHECK 109，135 非约束索引，含完整 `indexdef`）1265 行
- [x] 初始化数据 `V6__initial_data.sql`（6 角色 / 21 权限 / 68 映射 / 3 Provider / 5 模型 / 18 能力 / 2 套餐 / 11 计费 / 4 积分 / 34 配置）375 行
- [x] VECTOR_DESIGN.md（halfvec 体积实测、10 万行召回退化、HNSW 参数、容量推算）447 行
- [x] MIGRATION_PLAN.md（迁移清单 / 生产规程 / 回滚 / 换维度 / 运维）211 行
- [x] **空库执行验证**：V1–V6 一次通过，**4.0 秒**，末尾 `ALL MIGRATIONS APPLIED OK`
- [x] **28 项行为断言**：28/28 PASS（含分区路由、幂等、软删兜底、级联、跨租户）
- [x] **注销与保留期演练（D-041）**：`drill_d041.sh` 7 步全绿 + 19 项负向测试全过 + 未来新增表保护验证
- [x] **验证脚本仓库化**：`database/scripts/` 22 个脚本，一条 `verify_env.sh up` 可重建环境
- [x] 阶段 3 验收报告 `docs/03-database/STAGE3_ACCEPTANCE_REPORT.md`
- [x] DECISION_LOG 追加 D-035~D-041
- [ ] **用户确认阶段 3** ← 唯一门禁

### 阶段 3 遗留待决

- [ ] 初始化数据的价格与额度数值 — **需用户输入**（当前为占位值，D-040）
- [ ] `subject_hash` 的盐存放位置（KMS / 环境变量 / 配置表）— 留阶段 5 决定
- [ ] 注销脚本接入应用层（异步任务 + 7 天冷静期 + 撤销）— 留阶段 6
- [ ] 保留期清理上定时任务 — 留阶段 8

---

## 阶段 4（API）— 已完成，待用户审核

- [x] `API_SPEC.md`（30 类接口逐条 14 项，5588 行）
- [x] `OPENAPI.yaml`（**redocly 严格规则集 0 error 0 warning** + swagger-cli 独立验证 valid，15809 行）
- [x] `ERROR_CODES.md`（111 个业务码 / 11 区段 / 三类豁免，398 行）
- [x] `API_EXAMPLES.md`（155 个接口的 curl 与响应，3960 行）
- [x] `STAGE4_ACCEPTANCE_REPORT.md`（444 行，AC-P4-01~10 自查）
- [x] **单一事实源 + 生成器**：`tools/api/` 三份源数据（4211 行）→ 一次渲染四份产物，`--check` 可机械判定漂移
- [x] **错误码双向校验**：接口声明的码必须已定义、定义的码必须被登记；跨文档核对名字不匹配 0 处
- [x] **84 个写接口幂等语义逐条声明**（4 个 `Idempotency-Key` 必填）
- [x] **28 个分页接口参数齐全**（用户端游标 10 / 后台服务端 18）
- [ ] **用户确认阶段 4** ← 唯一门禁

### 阶段 4 遗留待决

- [ ] WebSocket 推送设计（V1 轮询 + App 本地通知，服务端推留阶段 8）
- [ ] 管理员 TOTP 流程（`2004`/`2005` 已定义，绑定/解绑/备用码留阶段 6）
- [ ] SSE 续传窗口（Redis 1 小时，超时后如何恢复未定义）
- [ ] 分页上限 100 的压测（未在 3 亿量级验证深分页）
- [ ] `/subscription/change` 支付流程（V1 只记意向）
- [ ] 客户端 SDK 生成（Dart/TS，阶段 5 未做，顺延阶段 6）
- [ ] `API_EXAMPLES.md` 的构造值替换为真实响应（阶段 6）

---

## 阶段 5（工程结构）— 已完成，待用户审核

- [x] 后端 Maven 多模块骨架（**9 模块**：common/domain/security/gateway/application/api/admin/worker/boot）+ 可 `mvn clean package`（jar 62 MB / 62 class）
- [x] 后台 Vue3 工程（Vite 6 + TS 5.7 + Pinia + Element Plus）+ `pnpm build` 通过（24 产物 / 1.6 MB / 4.72 s）
- [x] Flutter 工程 + `flutter analyze` **零 issue** + `flutter test` 2/2 通过
- [x] docker-compose（postgres/redis/对象存储/api/worker）+ 健康检查；三基础容器实测 **healthy**
- [x] 工程规范文档（`docs/05-engineering/` 4 份：规范 277 行 / 目录 309 行 / 构建报告 / 验收报告）
- [x] **错误码生成器** `tools/codegen/gen_java_errorcode.py`：112 码从 `api_errors.py` 单向生成 + `--check` 门禁
- [x] **ArchUnit 架构门禁** 8 条规则（AR-01~AR-08），`mvn test` 强制执行
- [x] **六环过滤器链**（RequestId → CORS → Token → TenantContext → RateLimit → Authorization）
- [x] **`ApiClient` 单飞 refresh**：避免并发 401 触发 1107 重放导致设备全部会话被吊销
- [x] **七道门禁一键复现**（`database/scripts/gate_stage5.sh` → `ALL_GATES_PASSED`）
- [x] **Flyway 实跑** 6 个迁移全 `success=t`，`information_schema.tables` = 126
- [x] ~~**`docker build` 打通 api/worker 镜像**（AC-P5-09）~~ → **2026-12-04 已补齐**：`bash database/scripts/gate_ac_p5_09.sh` → `PASS=16 FAIL=0` `AC_P5_09_PASSED`。镜像 `diewei-server:latest` 651MB，api/worker 双容器 healthy，worker 不监听 8080，端到端 XADD→消费→XACK 全通
- [ ] **用户确认阶段 5** ← 唯一门禁

### 阶段 5 遗留待决

- [x] ~~`api`/`admin`/`worker` 三模块无真实纵向切片~~ → **阶段 6 第 1 批已补**：`api` 20 个端点（认证 13 + 资料 4 + 设备 3）、68 个新文件；`admin`/`worker` 仍空
- [ ] ArchUnit AR-01/AR-07 用 `allowEmptyShould(true)`（`knowledge`/`admin` 包为空），域补齐后改回严格
- [x] ~~**`app_user` 无 `email_verified` 列 + `ck_app_user_status` 无 `PENDING` + `1105 EMAIL_NOT_VERIFIED` 三方互斥**~~ → **D-056 已定夺**：新增独立列 `email_verified`（迁移 V7），`status` 只表达生命周期
- [ ] 后台 41 页只做 8 页（清单在 `router/index.ts` 注释）
- [ ] App 只有 3 页（登录/注册/首页空态）
- [x] ~~`.gitattributes` 缺失~~ → **已补**（`* text=auto eol=lf` + 按类型显式指定 + `linguist-generated`）
- [ ] V5 迁移内部有显式 `BEGIN`，与 Flyway 事务叠加产生 `WARN 25001`，无害但应在后续版本清理
- [ ] `UserSetting.extra`(JSONB) 用 `String` 承载 → **已引 `JsonbStringTypeHandler`**，但只有写入路径，尚无读取业务
- [ ] 后台 948 KB 的 element-plus 整包引入（刻意接受，若需瘦身改按需引入）
- [ ] **对象存储用 `pgsty/silo` 替代已下架的 `minio/minio`**（D-054），长期维护性登记 R-EXT-07，阶段 7 须实测分片上传/预签名/桶策略
- [x] ~~**`docker build` 打通 api/worker 镜像**（AC-P5-09）仍缺，阶段 7 前必须补~~ → 已补，见上

---

### 阶段 6 补批：个人自定义 Key（2026-12-09，D-168）

- [x] `user_api_key` 加 `base_url`/`protocol`、`model_definition` 加 `owner_user_id`（迁移 V15）
- [x] `ApiKeyService` 支持自定义服务地址；`ModelRouteResolver` 按 owner 隔离 + baseUrl 覆盖
- [x] `GET/POST /me/models`、`DELETE /me/models/{id}` 用户自建模型
- [x] App「我的 → API Key」页增强 + 「我的模型」卡片
- [x] 端到端 `gate_custom_key_e2e.sh` `PASS=26 FAIL=0`
- [ ] K10 自定义 `base_url` 域名/IP 白名单（R-SEC-14）——生产放开前必须做
- [ ] K11 用量报表区分 BYOK 与平台代付（R-OPS-04）
- [ ] K12 真实第三方服务联调（需用户提供真实 baseUrl + key，目前仅本地 mock）

## 阶段 6（模块开发，11 批）— 第 9 批已完成、第 9.5 批收尾补丁已完成，待用户审核

### 第 1 批：认证纵向切片（20 个端点）

- [x] **V7 迁移**：`app_user.email_verified` 增列 + `mail_send_log` 建表（91 行，空库 V1–V7 一次通过）
- [x] **认证 13 个端点**：register / verify-email / resend-verification / login / refresh / logout / forgot-password / reset-password / PUT password / GET sessions / DELETE sessions/{id} / DELETE sessions
- [x] **资料 4 个端点**：GET /me / PATCH /me/profile / GET /me/settings / PATCH /me/settings
- [x] **设备 3 个端点**：POST /devices / GET /devices / DELETE /devices/{id}
- [x] **`AuthService` + `AuthTx`**：失败计数与吊销走 `REQUIRES_NEW`（D-060），六表同事务建账号
- [x] **`PatchField<T>`**：PATCH 三态（不传 / null / 有值），`getAbsentValue` 必须重写（D-059）
- [x] **`JsonbStringTypeHandler`**：`Types.OTHER` 写 jsonb，挂 `audit_log.detail` 与 `user_setting.extra`
- [x] **注册赠送额度读 `credit_rule`**（D-062），不硬编码 500
- [x] **单测 23 个用例**：`PatchFieldTest` 5 / `PasswordsTest` 12 / `MessageStateMachineTest` 6
- [x] **冒烟 36 条断言全绿**（`database/scripts/smoke_auth.sh`，真跑 PG + Redis）
- [x] **五组门禁全绿**（`database/scripts/gate_stage6_batch1.sh` → `ALL_DONE`）

### 阶段 6 第 1 批遗留待决

- [ ] **`API_SPEC.md:150` 措辞与 D-056 冲突**：契约原文写 verify-email「成功后置 `status='ACTIVE'`」，实现按 D-056 只置 `email_verified`。修订需改 `tools/api/api_endpoints.py` 后重跑生成器
- [ ] **`api`/`admin`/`worker` 中 `admin`/`worker` 仍无纵向切片**
- [ ] `MeService.byokAllowed()` 恒返回 `true`：真判定要读 `system_config.quota.byok_priority` 与套餐 `features.byok`，本批无 ConfigService
- [ ] `SubscriptionView.planName` 用 `planCode` 顶替：未引 `subscription_plan` 实体
- [x] ~~`SessionView.ipAddress` 恒 null~~ → **第 2 批已补**：V8 给 `user_session` 增 `ip_address`/`user_agent`，端到端接通（D-065）
- [ ] `LoginResponse.agent` 恒 null：默认 Agent 在阶段 6 第 3 批才有
- [x] ~~**限流未实现**~~ → **第 2 批已完成**：19 条策略全部生效，429 + `Retry-After` 真跑验证（D-064）
- [x] ~~`GET /api/v1/me/profile` 越出契约~~ → **第 2 批已删除**（契约资料段只有 4 个端点，`OPENAPI.yaml:787` 下只有 `patch:`）
- [ ] **`mail_send_log` 只写不读**：无查询接口（后台 A-110 审计页在阶段 6 后台批）
- [ ] 生产态 `MailSender.isDeliverable()` 返回 false，需在启动时校验并阻断（D-010），尚未接线

### 第 2 批：限流 + 会话安全加固

- [x] **`RATE_LIMITS` 结构化定义**（19 条）+ `render_rate_limit()`，模块 import 期逐字比对原展示串
- [x] **`gen_rate_policies.py`** 生成 `RateLimitPolicies.java`（19 策略 / 155 路由）+ `--check` 门禁
- [x] **Redis Lua 令牌桶**：`TIME` 取时、`%.6f` 精度、时钟不回退、`PEXPIRE` 自动回收
- [x] **本地降级**：Redis 不可用时切进程内桶，10 秒冷却；`local-fallback=false` 可转 fail-closed
- [x] **`RateLimitFilter`**：位于 Token 之后、Authorization 之前；USER/ADMIN/IP 三种主体；429 + `Retry-After`
- [x] **V8 迁移**：`user_session` 增 `ip_address`/`user_agent` + `ix_user_session_user_issued`（30 行）
- [x] **`ClientAddresses` + `ClientInfoHolder` + `ClientInfoFilter`**：IP 解析与 UA 截断的唯一实现，限流与会话共用
- [x] **`InetStringTypeHandler`**：`inet` 列以 `Types.OTHER` 绑定（`AuditLog` 原注释「隐式转换」是错的）
- [x] **单测 28 个**：`RateLimitPoliciesTest` 7 / `RateLimitFilterTest` 12 / `ClientAddressesTest` 9
- [x] **冒烟 48 条断言全绿**：新增 429 + `Retry-After` + 会话 IP/UA 落库
- [x] **五组门禁全绿**（`database/scripts/gate_stage6_batch2.sh` → `ALL_DONE`）
- [x] **审计 `request_id` 补全**：`AuthTx.logAudit`/`logMail` 统一补，实测 0 条缺失

### 阶段 6 第 2 批遗留待决

- [ ] **`chat.stream` 的 3 并发未实现**：需要「占用 + 释放」生命周期，过滤器既拿不到流结束时刻也无法在断连时归还，留对话批次随 SSE 一起做
- [ ] **实例级信号量 150 未实现**：同上；见 `RISK_REGISTER` R-DLV-02
- [ ] **限流主体在令牌解析失败时回落 IP**：NAT 后多用户共用一个桶（可接受，未认证请求本就该按 IP）
- [ ] **本地降级桶无跨实例一致性**：Redis 故障期阈值放大 N 倍，生产需监控 Redis 可用性
- [ ] **存量会话 IP/UA 为 NULL 且无法补**：MG-L08 已登记，契约本就可选

### 演示链路拉通（阶段 6 第 2 批后，非新批次）

- [x] **`start_demo.sh`**：后端 8080 + 杀旧实例等端口释放 + 三重探活（进程/端口/health）+ 登录/`/me`/会话/限流自检
- [x] **`build_web.sh`**：analyze → test → `flutter build web --dart-define=API_BASE_URL` → 核对产物含中文字体
- [x] **`serve_web.sh`**：前端 8081 + 三项探活
- [x] **`shot_login.sh` + `cdp_login_shot.py`**：无头 Edge + CDP 真跑登录并截图到 `docs/05-engineering/assets/`
- [x] **修中文豆腐块**（D-066）：CanvasKit 不读系统字体、`fonts.gstatic.com` 不可达 → 随包 1.0MB 子集字体（12845 字形，GB2312 全集）
- [x] **修 Web 端后端地址**（D-067）：`10.0.2.2` 是 Android 模拟器地址、浏览器里不存在 → 改为按 `Uri.base` 推导
- [x] **README 更新**到阶段 6 现状 + 「跑起来看」三条命令 + 截图 + 两个环境前提
- [x] **风险登记**：R-EXT-06（前端产物差异只能浏览器暴露）、R-EXT-07（Docker 端口转发失效）

### 演示链路遗留

- [ ] **只有 Web 演示，没有 Android APK 演示**：Android SDK 未装；阶段 7 前若需真机证据须先补装
- [ ] **演示账号密码是硬编码的 `demo12345678`**：仅开发态数据，由 `make_demo_user.sh` 造；不得用在任何共享环境
- [ ] **CDP 截图脚本依赖 Windows 侧 Edge 与 9222 端口**：CI 里跑不了，属本地取证工具
- [ ] **字体只有 400 字重**：将来改用中文粗体需补子集，否则粗体中文会回落其他字体导致混排错位

### 第 3 批：Agent 与人格（10 个端点）

- [x] **domain 层**：`agent` 域五表实体（`Agent`/`AgentPersona`/`AgentPersonaVersion`/`AgentGrowthProfile`/`AgentSetting`/`AgentModelConfig`）+ `ModelDefinition` + `SubscriptionPlan`，7 个 Mapper
- [x] **`AgentService`**：列表（可按 status 过滤）/详情/创建（六表同事务）/改名与头像/归档/恢复/软删/成长档案
- [x] **`PersonaService`**：读/改（合并语义 + 乐观锁 1204）/版本列表（游标分页）/回滚（旧内容存成新版本）
- [x] **`AgentTx`**：`createAgent` 六表同事务；设默认前先 `clearDefault`（D-071）
- [x] **`JsonArrays`**：TEXT 列装 JSON 数组，解码禁用 Jackson 宽容转型（D-069 / D-072）
- [x] **`PlanResolver`**：套餐 `agent_limit` 读 `subscription_plan`，查不到回落 FREE
- [x] **api 层**：`AgentController` 11 个映射 + `AgentCreateRequest`/`AgentUpdateRequest`/`PersonaUpdateRequest`
- [x] **`ApiResponse.fail` 三参重载**（D-073）：1201 的 `data.current/limit`、1204 的 expected/actual、1103 的 `lockedUntil` 现在真能返回
- [x] **单测 15 个**：`JsonArraysTest` 12 / `AgentPersonaVersionTest` 3
- [x] **冒烟 62 条断言全绿**：`database/scripts/smoke_agent.sh`（真跑 PG + Redis）
- [x] **五组门禁全绿**：`database/scripts/gate_stage6_batch3.sh` → `ALL_GATES_PASSED`

### 阶段 6 第 3 批遗留待决

- [ ] **`POST /personas/generate` 未实现**（D-070）：依赖 `ModelGateway` 真实上游，其错误码 `1603`/`1606` 无上游时无法真实产生。第 6 批与网关一起做
- [ ] **并发创建可突破 `agent_limit`**：契约 `API_SPEC.md:507` 声称「同一租户 ACTIVE Agent 唯一部分索引」保证幂等，但 DDL **没有这个索引**（只有 `ux_agent_user_name` 与 `ux_agent_user_default`）。先查后插在并发下可建出 2 个。V1 限额 1 时影响可控，第 4 批开放多 Agent 前必须定夺（补迁移或加锁）
- [ ] **同名创建撞 `ux_agent_user_name` 会 500**：V1 限额 1 时实际碰不到（软删后 `deleted_at` 非空不拦），开放多 Agent 前须改成 1205
- [ ] **成长档案只读**：`interaction_count`/`memory_count`/`knowledge_doc_count` 依赖对话、记忆、知识库链路更新，本批只读不写
- [ ] **`avatarMediaId` 未校验媒体存在**：传不存在的 id 也能存进 `agent.avatar_media_id`。媒体域在第 8 批
- [ ] **`familiar_topics` 只取不写**：`decodeTopics` 按 `weight` 倒序取 `topic`，但无写入方（属成长链路）
- [x] ~~**`AgentModelConfig` 只读**~~ → 第 4 批已补写路径

### 第 4 批：Agent 设置与模型配置（4 个端点）

- [x] **domain 层**：`ModelCapability` / `ModelProvider` / `UserApiKey` 三个实体与 Mapper（`ModelProvider.extraHeaders` 挂 `JsonbStringTypeHandler`）
- [x] **`ModelDefinitionMapper` 扩展**：`listUsable`（平台可用，按类型过滤）/`findUsableByCode`/`findEnabledByCode`（BYOK 分支，不限 `is_platform`）/`listEnabledByProviders`（纯 BYOK 模型）/`listByIds`
- [x] **`AgentModelConfigMapper` 扩展**：`listOfAgent` / `upsertSwitch`（`DO UPDATE` 只写 4 个请求字段，D-076）/ `detachApiKey`（置空 Key 时同语句改回 PLATFORM，避免撞 `ck_agent_model_byok`）
- [x] **`ConversationImageProbeMapper`**：`countImageParts(tenantId, agentId)`，供 `1605` 判定（D-077）
- [x] **`ModelService`**（约 460 行）：`listModels` / `listConfigs` / `switchPurpose` / `switchChatModel` + BYOK 四道校验 + 能力判定只读 `model_capability`
- [x] **`AgentTx.upsertModelConfig`**：绑定与审计同事务（与登录失败的 `REQUIRES_NEW` 相反，理由见 D-077 段）
- [x] **api 层**：`ModelController`（`GET /api/v1/models`）+ `ModelSwitchRequest` + `AgentController` 三个新端点
- [x] **能力名出口小写**（D-075）+ `NONE` 行保留
- [x] **单测 8 个**：`ModelServiceRulesTest`（用途映射 / 能力可用性 / 温度 / 凭据模式三态 / 类型过滤）
- [x] **冒烟 57 条断言全绿**：`database/scripts/smoke_model.sh`（含直插库造带图消息验 1605）
- [x] **六组门禁全绿**：`database/scripts/gate_stage6_batch4.sh` → `ALL_GATES_PASSED`
- [x] **`agent_setting` 七个可调项端点**（2026-12-04 补全，见 `PROJECT_PROGRESS.md` §五之七 / D-083、D-084）：契约新增 `GET`/`PATCH /api/v1/agents/{id}/settings`，四份产物重生成（157 接口 / 111 错误码 / 219 schema）；`AgentSettingService` 245 行 + 3 个 record + `AgentSettingRulesTest` 11 用例；冒烟第 33 节 37 条断言
- [x] **门禁扩到七组**：第 7 组跑 `smoke_agent.sh`（118 条），否则 `agent_setting` 只有单测没有端到端

### 阶段 6 第 4 批遗留待决

- [x] ~~**BYOK 只做绑定校验，无法真实调用**~~ → **第 5 批已收口**：`AesGcmSecretCipher`（AES-256-GCM，`[1 版本][12 IV][密文][16 tag]`）接入 `diewei.crypto.aes-master-key`，`ApiKeyService.resolveCredential` 解密后交给网关；`smoke_byok.sh` 第 7 节证明 BYOK 真能对话（正文非空 + 库里 `credential_mode=BYOK`）
- [x] ~~**`user_api_key` 无 CRUD 端点**~~ → **第 5 批已落地**：创建/列表/测试/删除四端点（`ApiKeyController`），`smoke_byok.sh` 48/48；删除时 `detachApiKey` 连带把 Agent 降级回 PLATFORM
- [ ] **`modelType=IMAGE` 与 `VISION` 返回相同结果（都空）**（D-074）：契约写 `IMAGE`、库写 `VISION`，两边都收但不做映射，客户端可能误以为两者等价。需产品侧定夺统一用哪个词
- [ ] **辅助用途的 `maxOutputTokens`/`fallbackModelId` 无写入路径**：`agent_model_config` 有这两列，但契约的 `ModelSwitchRequest` 不含，当前只能保持默认 NULL
- [x] ~~**`agent_setting` 仍无读写端点**~~ → **2026-12-04 已补**（D-083/D-084，见 `PROJECT_PROGRESS.md` §五之七）。遗留一个语义点：`agent_model_config.temperature` / `maxOutputTokens` 会盖过 `agent_setting` 的同名列，前端须在 UI 上说明优先级，否则用户会以为设置没生效
- [ ] **冒烟脚本共用端口 18099 的时序问题**（已修，登记以免回退）：`smoke_model.sh` 与 `smoke_agent.sh` 在门禁里连着跑，前一个 `trap kill` 到套接字真正释放之间有窗口，后一个的 `ss` 探测会误判「端口被占用」。两个脚本现都改为「最多等 30 秒让端口释放」，**不要再改回裸探测**
- [ ] **`1612 BYOK_NOT_ENABLED` 未使用**：V6 种子的 FREE 套餐 `features.byok=true`，判定恒通过。待套餐体系落地后接入
- [x] ~~**R-SEC-02 的新待确认点：`UserApiKey.getEncryptedKey()` 目前无调用方**~~ → **第 5 批已确认无泄露面**：`toView` 只输出 `masked`/`keyLast4`/`status`/`lastVerifiedAt`，`ApiKeyView` 无 `encryptedKey` 字段；`smoke_byok.sh` 第 3/4/10 节分别断言「响应不含明文」「`encrypted_key` 不含明文且长度大于明文」「审计里无明文」
- [ ] **并发创建仍可突破 `agent_limit`**（沿用第 3 批，见 `RISK_REGISTER` R-ARC-08）：本批不涉及创建，未修

### 第 5 批：会话与消息 + SSE 流式 + BYOK + 模型网关（18 个端点）

- [x] **`diewei-gateway` 从骨架变成实现**：`DefaultModelGateway` 249 / `OpenAiCompatibleAdapter` 695 / `GatewayProperties` 148 / `GatewayConfiguration` 56 / `ChatStream` 93 / `ChatChunk` 45 / `ModelRoute` 66 / `ModelUpstreamException` 66。模块 342 → **1686 行**
- [x] **SSE 解析四条硬规则**（每条都有单测钉住）：①`delta.reasoning_content` 只用于兜底正文、绝不当增量下发（否则思维链会漏进对话框）；②`finish_reason` 之后仍有独立 usage 尾帧（官方 OpenAI `stream_options.include_usage`），**收到 finish 不能立即收尾**；③断流必须发 `error` 事件而不是假装 `stop`；④坏帧跳过而不是整条失败
- [x] **错误码映射**：401/403→1601、402→1602、429→1607（可重试）、404→1604（**不重试**）、超时→1603、其余→1606；熔断 50%/10 次/20s 半开
- [x] **`AesGcmSecretCipher`**：AES-256-GCM，密钥支持 base64 与 hex；未配置时 `encrypt`/`decrypt` 抛 `IllegalStateException` 而非静默降级
- [x] **会话 7 端点**：`GET/POST /conversations`、`GET/PATCH/DELETE /conversations/{id}`、`POST .../archive|unarchive`；游标分页 `{毫秒}_{id}`
- [x] **消息 5 端点**：`POST /conversations/{id}/messages`（返回 `streamTicket`）、`GET /conversations/{id}/messages`、`POST /messages/{id}/cancel|regenerate`、`DELETE /messages/{id}`
- [x] **SSE 端点**：`GET /conversations/{id}/messages/stream`，五事件 `meta/delta/usage/done/error` + 15s 心跳 + `Last-Event-ID` 续传（Redis `stream:{id}` 留 1 小时）+ 10 分钟上限 + 单用户并发 3
- [x] **票据鉴权**（真实设计缺陷，写代码时才发现）：浏览器原生 `EventSource` 不能设 Authorization 头，若仍强制 Bearer，前端只能把长期 Token 拼进 URL。故 `AuthorizationFilter.TICKET_AUTH_PATHS` 放行该路径，由 `MessageService.consumeTicket` 一次性核销（**先 `delete` 再解析**，防重放），且票据 4 字段带主体、续传必须带 Bearer
- [x] **额度预扣/结算**：`QuotaService` 乐观锁 + 3 次重试 + 触发器重算 `available_amount`（**禁止手算**）；`reserve→settle/release` 配对，取消与重生成都退还预扣
- [x] **`StaleTurnReaper`**：每 60s 扫 5 分钟以上仍 PENDING 的助手消息，`transitionStatus` 抢占（0 行跳过，多实例安全）→ 置 FAILED → 退预扣
- [x] **BYOK 4 端点**：创建/列表/测试（真打 `/v1/models`）/删除；`MAX_KEYS_PER_PROVIDER=5`；删除连带 `detachApiKey` 降级
- [x] **迁移 V9**（`local-gw` 供应商 + 3 模型 + 15 能力 + 默认 CHAT 切换 + `DO $$` 自检）、**V10**（`cr:signup` 停用，改读套餐月额度，D-089）
- [x] **单测 59 个新增**（总 152）：`OpenAiCompatibleAdapterSseTest` 18 / `ChatServiceRulesTest` 16 / `ConversationCursorRulesTest` 12 / `AesGcmSecretCipherTest` 13
- [x] **冒烟 `smoke_chat.sh` 77/77**（18 节）+ **`smoke_byok.sh` 48/48**（11 节）
- [x] **八组门禁**：`bash database/scripts/gate_stage6_batch5.sh` → `ALL_GATES_PASSED`（第 8 组是上游网关连通性，用于区分「代码错」与「网关没开」）

### 阶段 6 第 5 批遗留待决

- [ ] **`POST`/`GET /messages/{id}/speech` 未实现**（2 个端点）：契约有、TBD-02 无 TTS 供应商。要做得先让 TTS 模型进 `model_definition`（当前种子只有 CHAT/EMBEDDING）
- [ ] **`user_api_key` 的 `DISABLED` 被折叠进 `INVALID`**（D-088）：被管理员禁用的 Key 在前端显示「密钥无效」而不是「已停用」，用户会去重填而不是找客服。`ApiKeyService.contractStatusOf` 三值映射里没有 DISABLED 的出口，需后台管理批次补一个 `DISABLED` 契约值
- [ ] **`partType=CITATION` 无产出路径**（D-086）：契约有 `CITATION`、库 `ck_message_part_type` 没有。当前所有 part 都是 TEXT/IMAGE，前端按契约写了 CITATION 分支也永远走不到
- [ ] **续传窗口只有 1 小时**：超时后只能回落 `GET /messages/{id}` 取终态。要不要延长/落库，取决于阶段 7 的实测断线分布
- [ ] **单用户并发闸是进程内内存计数**（`ChatStreamService.MAX_CONCURRENT_PER_USER=3`）：多实例部署时每实例各限 3 条，用户实际能开 3×N 条。**这是已知的部署约束，不是 bug**，代码注释已写明；换 Redis 计数会引入「实例崩溃后计数不释放」，留到阶段 8 上多实例时再做
- [ ] **`StaleTurnReaper` 的 5 分钟阈值是经验值**：3425 实测 3~10 秒出完，5 分钟对正常对话绰绰有余；但若接上商业 Provider 后出现极慢推理，可能误判。阈值已做成配置项 `diewei.chat.stale-pending-minutes`
- [ ] **熔断器参数未压测**：50% 失败率 / 10 次窗口 / 20s 半开 / 最少 2 次请求，全是经验值。阶段 7 做故障注入时校准
- [x] ~~**`fallback_model_id` 列存在但未使用**：上游失败时不切备用模型。R-EXT-02 因此只能算「部分缓解」。**是否做、做在哪一层，需用户定夺**（影响 `model_usage` 记账主体）~~
  → **已关闭（D-092）**：记账主体由 `ModelRoute.credentialMode` 决定（解析出 BYOK 记用户、解析出平台记平台），备用模型无需单独判定。真实的模型切换逻辑仍留到需要时再做（当前上游可用，无切换需求）。
- [ ] **`platform_secret` 表在任何迁移里都不存在**：平台 Key 只能走环境变量（`.env.example` 已有 `PLATFORM_*_API_KEY` 注释行）。后台管理批次补表
- [ ] **`AES_MASTER_KEY` 换钥流程未实现**：密文头已有版本字节（为将来轮换预留），但轮换逻辑未写。换钥后旧密文全解不开，BYOK 用户需重填
- [ ] **`1612 BYOK_NOT_ENABLED` 仍未真实触发**：FREE 套餐 `features.byok=true`，判定恒通过。套餐体系落地后接入（沿用第 4 批遗留）

### 第 6 批：记忆与用户认知（实际交付 15 个端点）

- [x] **记忆 CRUD 7 端点**：`GET/POST /agents/{id}/memories`、`GET/PATCH/DELETE /memories/{id}`、`POST /agents/{id}/memories/search`、`POST /agents/{id}/memories/lock`（错误码 1401 不存在 / 1404 不可编辑 / 1406 槽位冲突 / 1407 不可删）
- [x] **确认与拒绝 5 端点**：`GET /agents/{id}/memories/pending`、`POST /memories/{id}/confirm`（1405 已确认）、`POST /memories/{id}/reject`、`GET /agents/{id}/memories/conflicts`、`POST /memories/conflicts/{id}/resolve`（1402 冲突不存在 / 1403 已裁决）
- [x] **三种删除粒度 3 端点**：`POST /memory-deletion-tasks` + `GET .../{id}` + `GET /memory-deletion-tasks`；级联到 `memory_source` / `memory_version` / 向量（`SCOPE_FULL_ACCOUNT` 留第 8 批，见 M3）
- [x] **`POST /personas/generate`**（D-070 推迟项，SSE 流式，真实打 3425 出字）
- [x] **异步链路从零建起**：`JobQueue` 端口 + `RedisJobQueue` + `async_job` 状态机 + 3 个 JobHandler（抽取 / 向量化 / 删除）
- [x] **补真实功能缺口**：记忆注入上下文（此前从未注入）、`claimStale` PEL 回收（此前定义了从不调用）、失败重投（此前消息永久滞留 PEL）
- [x] **开工前两条待决问题已定夺**：`fallback_model_id` 记账（D-092）、记忆抽取触发时机（D-093）

### 阶段 6 第 6 批遗留待决

- [ ] **M1 本环境无 embedding 上游**：3425 的 `/v1/embeddings` 对 `text-embedding-3-small` 返 404、对 `group/never-stuck` 返 500（`11351:embedding model not found`）。语义检索走 1509、向量真实落库路径未跑通。**需有 embedding 上游的环境补一次真实检索验证**（R-EXT-09，AGENTS §5 禁令 10）。→ **第 7 批复查：仍未解决，且现在同时挡住知识库检索（见 K2）**；→ **第 9.5 批：`AdminModelService.test` 已改走 embeddings 探活（D-151），但上游本身仍缺，本条不关闭**
- [ ] **M2 `model_usage.amount` 恒 `ZERO`**：有计量记录无金额。第 8 批（订阅/额度/用量）补
- [ ] **M3 `SCOPE_FULL_ACCOUNT` 删除未实现**：`ck_async_job_type` 也没有 `MEMORY_DELETE`（沿用 D-095 的载荷分派）。第 8 批账号域补
- [ ] **M4 记忆抽取只取 8 个候选**（`MAX_CANDIDATES=8`）：超长对话可能漏掉后段事实。观察真实分布再调
- [ ] **M5 额度并发仍无压测**：R-ARC-04 未关闭，与第 8 批一并做
- [ ] **`ck_async_job_type` 已用满 10 个值**：第 7 批若要新 JobType 必须先上迁移（`DOCUMENT_PARSE` / `EMBEDDING` / `MEDIA_CLEANUP` 已有，够用）
- [ ] **`JobType` 语义从「任务种类」退化成「任务通道」**（D-095）：查 `JobType.values()` 不再等于"系统里有多少种任务"。若后续分派复杂度上升，考虑加 `payload.kind` 显式字段

### 第 7 批：知识库与媒体 + 真实 JobHandler + 对象存储（实际交付 27 个端点）

- [x] **知识空间 4 端点**：`GET/POST /knowledge/spaces`、`GET/DELETE /knowledge/spaces/{id}`（1501 不存在；同名撞唯一索引返 1001，D-110）
- [x] **知识文档 6 端点**：`GET /knowledge/spaces/{id}/documents`（游标分页）、`POST /knowledge/documents/presign`（1503/1504/1505/1506 四道校验 + 同哈希复用）、`POST /knowledge/documents/{id}/complete`（HEAD 校验 + 投递解析任务）、`GET/DELETE /knowledge/documents/{id}`、`POST /knowledge/documents/{id}/reindex`（1502/1510）
- [x] **检索 1 端点**：`POST /knowledge/search`，向量 + `ILIKE` 双路召回、`0.7*vector + 0.3*keyword` 融合（D-100）；无 embedding 上游时明确 1509
- [x] **媒体 8 端点**：`POST /media/presign`、`POST /media/{id}/complete`（剥 EXIF + 以存储侧大小为准）、`GET/DELETE /media/{id}`（1809 引用保护）、`POST /media/{id}/analyze`（多模态，D-105）、`GET /media/{id}/analysis`、`POST /media/{id}/transcribe`、`GET /media/{id}/transcription`
- [x] **语音 2 端点**：`POST/GET /messages/{id}/speech`（202 + retryAfter；1807 时文本仍可读）
- [x] **后台 3 端点**（`diewei-admin` 首次有纵向切片）：`GET /admin/knowledge/jobs`（`payloadKeys` 只给键名）、`GET /admin/knowledge/storage`、`GET /admin/cleanup-tasks`（D-104）
- [x] **对象存储从零建起**：`StorageGateway` 端口（common）+ `S3StorageGateway`（security）+ `diewei.storage.*` 配置，预签名直传、服务端零字节中转（D-101）
- [x] **四个真实 JobHandler**：`DocumentParseJobHandler`（PDFBox 2.0.4 + POI，切块 800/重叠 120，D-102）、`DocumentEmbeddingJobHandler` 扩 `target=CHUNK`、`MediaCleanupJobHandler`、`AsrJobHandler`/`TtsJobHandler`（无供应商时明确 1806/1807，不编造）
- [x] **V11 迁移**：`knowledge_document.object_key` + 部分唯一索引（D-106），迁移数 10 → 11
- [x] **补真实功能缺口**：`ref_count` 全仓零调用点（1809 永不触发）→ `MediaRefCounter` 真实链路（D-115）；`mode=hard` 删会话一直 500（17 条外键）→ 三步顺序（D-114）

### 阶段 6 第 7 批遗留待决

- [x] ~~**K1 本环境网关不接受图片输入**~~ → **2026-12-07 复测推翻，已修复**：base64 `data:image/png;base64,...` 形态三个模型**全部 200 且答对**（3 黑点判别：有图答 3、无图对照答 1；最大测到 1600px / 7502KB），公网 URL 也 200；**只有私网 URL 不行**——magpie 把 `image_url` 透传给云端 provider 由云端去拉，`127.0.0.1:9000` 拉不到 → `400/11133`。已把 `analyze` 与带图对话统一改为 base64 内联（`MediaImageEncoder`，D-118/D-120），冒烟第 8 节由「验证 1605 翻译」改为「验证真的识图成功」。**残留**：第三方场景仍不能用预签名 URL；假图/损坏图与「模型不支持」返回同一个 400/400101，错误码不可区分（R-EXT-10 已改写措辞）
- [ ] **K2 本环境仍无 embedding 上游**（第 6 批 M1 未关闭）：`POST /knowledge/search` 稳定 1509，**向量召回 / HNSW / `halfvec` 读写 / 融合排序的真实效果一条都没验证过**（R-EXT-09，现在它同时挡住记忆与知识库两条路）。→ **第 9.5 批：仅修了「embedding 连通性测试发对话」的误导（D-151），上游仍缺，本条不关闭**
- [ ] **K3 ASR / TTS 无供应商**：`transcribe` / `speech` 只返回 1806 / 1807。接真实供应商后再验证（TBD-02）
- [ ] **K4 WEBP 不剥 EXIF**：`ImageSanitizer` 只处理 JPEG/PNG。手机拍的 WEBP 仍会把 GPS 坐标留在对象存储里（R-SEC-07）。删 WEBP 的 EXIF chunk 要重算 RIFF 长度与 chunk 顺序，风险大于收益，先观察真实上传类型分布
- [ ] **K5 无 `pg_trgm` GIN 索引**：`knowledge_chunk.content ILIKE` 目前走顺序扫。千级切片可接受，数据量上来前加索引
- [ ] **K6 未配 `diewei.storage.endpoint` 时整个应用起不来**：`S3StorageGateway` 用 `@ConditionalOnProperty(matchIfMissing=false)`，而 `KnowledgeDocumentService` 构造器注入 `StorageGateway`。本地有 yml 默认值不受影响，**多环境部署与运维文档必须写明**（或改成条件注入 + 启动时告警）
- [ ] **K7 `AgentPersona` 无 `voice_code` 字段**：契约「音色由 agent_persona 决定」无法照做，当前取「请求显式指定 > 平台默认」（D-107）。要真正实现需加列（迁移）+ 人格编辑接口
- [ ] **K8 `ck_async_job_type` 仍已用满 10 个值**：第 8 批的注销复用 `DELETION`（按 `scopeType` 分派，D-126），未新增值。**第 9 批若要新类型必须先上迁移**
- [ ] **K9 知识空间「同名允许」与库上唯一索引冲突**：实现按库走，契约措辞未改（D-110）。若产品坚持允许同名，需改 `tools/api/` 的幂等描述并新建迁移去掉 `ux_knowledge_space_name`

### 阶段 6 第 8 批：订阅 / 额度 / 用量 / 账号注销（2026-12-07）

- [x] **11 个端点全部落地**：`GET /plans`（公开）、`GET /quota`、`GET /quota/transactions`（游标）、`GET /usage/summary`、`GET /usage/by-model`、`GET /subscription`、`POST /subscription/change`、`POST /subscription/cancel`、`POST /account/deletion-request`（202）、`GET /account/deletion-request`、`POST /account/deletion-request/cancel`
- [x] **`GET /plans` 进 `PUBLIC_PATHS`**：全平台唯一公开业务接口，白名单语义不变（有效 Token 仍设租户上下文）（D-130）
- [x] **注销全链路**：提交（校验密码 → `data_deletion_request` → `app_user.status=PENDING_DELETION` → 吊销其余会话）→ 冷静期 7 天可撤销 → `AccountDeletionSweeper` 每 10 分钟扫到期 → `DELETION` 任务 → `AccountPurgeService` 按外键拓扑序清 44 张表 + 三张事实表脱敏 + 删 `app_user`/`tenant`（D-126）
- [x] **四张表状态机与契约对齐**：`COOLING`↔`PENDING/SCHEDULED`、`ADJUST`→`ADMIN_ADJUST`、库 `tier`(int)→契约 `tier`(string)、`data:null` 被 `non_null` 省略（D-127 / D-135）
- [x] **`MeService` 收掉三处将就**：`planName` 取 `subscription_plan.name`、`entitlements` 取套餐 `features`、`byokAllowed()` 读 `features.byok`（D-135）
- [x] **冒烟** `database/scripts/smoke_billing.sh`：**117 条断言 `PASS=117 FAIL=0`**，含「连续两轮注销」「冷静期内重新登录被 1113 拒」「真发一条对话后 `estimatedCost > 0`」「`FREE` 档第二个 Agent 报 1201」
- [x] **单测** `BillingRulesTest` 29 条（映射/脱敏边界/区间半开语义/失败率 null/游标往返），application 合计 161
- [x] **门禁** `bash database/scripts/gate_stage6_batch8.sh`：八组全绿 `ALL_GATES_PASSED`，含**十套既有冒烟回归**（`smoke_auth 48 / smoke_agent 118 / smoke_model 57 / smoke_chat 77 / smoke_byok 48 / smoke_memory 107 / smoke_worker 32 / smoke_quota 22 / smoke_knowledge 86 / smoke_media 91`，全部 0 失败）
- [x] ~~**B1 R-ARC-04 额度并发压测**~~ → **2026-12-07 已做**：`bash database/scripts/stress_quota_concurrency.sh` → `PASS=15 FAIL=0` `R_ARC_04_PASSED`（12 并发真打上游，不变式恒等、`RESERVE`/`SETTLE` 各 12 条一一配对、`reserved` 归零、无重复幂等键、`SETTLE` 累计等于 `used_amount`、`model_usage` 12 行无负 token）
- [x] ~~**B1b 额度并发压测扩面**~~ → **2026-12-08 已做**：`bash database/scripts/stress_quota_multipath.sh` → `PASS=23 FAIL=0` `R_ARC_04_B1B_PASSED`。四路并发同时打同一行 `quota_account`：同步×16 + **SSE 流式×16**（走 `ChatStreamService` 同一 reserve/settle）+ **管理员调额度×10 正 / ×6 负**（`POST /admin/users/{id}/quota/adjust`，行锁 + 乐观锁 + 幂等键）。核对：`available = total - used - reserved` 恒等、`reserved` 归零、管理员正调增量之和 = `total_granted` 净增、落库调整条数 = 响应成功条数、无重复幂等键、`model_usage` 无负 token、并发后账户仍可用。**过程中发现并修复一个真实额度泄漏**（D-145）：SSE 并发上限 1310 被拒时预扣不归还，`reserved` 卡 26624，已在 `StreamController` + `ChatStreamService.abortClaimed` 修复。**残留**：管理员写限流实测 16 并发里 13 条被 1005 挡（保护行为）；`smoke_quota.sh` 第 2 节 SSE-cancel-SETTLE 有上游时序竞态偶发（与本改动无关）
- [x] ~~**B2 数据导出（`EXPORT`）只有 `JobType` 没有 handler**~~ → **2026-12-08 已做**（D-153）：新增 `ExportJobHandler` + `DataExportService`/`AccountExportService` + `POST/GET /api/v1/account/export-request`（202/200）+ App 导出页 P-97；`smoke_export.sh` 29/29。异步导出 JSON 快照（8 段：资料/设置/Agent/记忆/会话/消息/知识文档/媒体清单），产物入对象存储、`presignGet` 短链下载、**不含密码哈希/TOTP 密钥**。**残留**：媒体只导清单不含二进制；导出为快照，不保证与实时一致
- [ ] **B3 冷静期撤销依赖「保留一条会话」**：若用户主动退出那台设备，或换设备，仍无法撤销（`login` 被 1113 拒）→ 需产品决定是否给「凭密码撤销」的独立入口（D-133 的残留）
- [ ] **B4 `subscription` 表从未被写入**：`POST /subscription/change` 到付费档返 1706（D-131），到 FREE 只改 `auto_renew`，**全仓仍没有任何插入 `subscription` 的代码**。接支付后需要：创建订阅 → 首期账单 → `plan_code` 更新 → `entitlement` 同步
- [ ] **B5 `entitlement` 表仍 0 行且全仓零引用**：当前 `entitlements` 取套餐 `features`（D-135）；若要做「单独授予」（促销、补偿），需接 `entitlement` 表
- [ ] **B6 套餐 `PRO.agent_limit=1` 与 FREE 相同**：疑似漏填，用户未表态，按占位走
- [ ] **B7 `billing_rule` 全仓零读取**：11 条规则只用于展示，不参与任何计算；`amount` 仍恒 `BigDecimal.ZERO`（D-119 / D-135）
- [ ] **B8 `subject_hash` 盐只在 `docker/.env`**：丢失则存量哈希作废、泄露则「不可逆」不成立（R-SEC-08，D-129）

### 阶段 6 第 9 批：后台接口 + RBAC 到按钮级（2026-12-08）

- [x] **51 个后台端点全部落地**（后台累计 54，含第 7 批 3 个）：认证 3 / 自身 2 / 管理员 3 / RBAC 目录 2 / 用户 8 / 额度 5 / 用量 1 / 套餐 3 / 订阅 2 / 模型 8 / 系统 7 / 任务 3 / 审计 2 / 注销 2
- [x] **`PermissionAspect` + `AdminPermissionCache`**（`diewei-security/rbac/`）：`@annotation || @within` 双切点、三级回退（方法级→类级→接口方法）、60s TTL + 主动 `evict`、缓存空集合防穿透、拒绝写 `ADMIN_PERMISSION_DENIED` 审计再抛 2002（D-136）
- [x] **管理员会话共表隔离**：`user_session` 写 `audience='ADMIN'`、`tenant_id=NULL`、`device_id=NULL`；refresh 校验 `audience`；有效期取 `min(配置, 8h)`（D-137）
- [x] **超管自举** `AdminBootstrapRunner`：读 `DIEWEI_ADMIN_EMAIL`/`DIEWEI_ADMIN_PASSWORD`/`DIEWEI_ADMIN_USERNAME`，失败只 warn，账号已存在绝不覆盖密码（D-138）
- [x] **TOTP 只建 schema 不假装校验**：`totp_enabled=TRUE` 一律明确失败（2004/2005），绝不因无校验器就降级成一因子（D-139）
- [x] **五处枚举错位集中到映射类**：`provider.status`/`modelType`/`txType`/`plan.status`/`jobStatus`，入参严格、出口允许不对称（D-140）
- [x] **审计明细白名单 + 值截断**：`SAFE_KEYS` 覆盖全部真实写点、`MAX_STRING_LENGTH=200`、`MAX_LIST_SIZE=20`、嵌套静默丢弃（D-141）
- [x] **`groupBy` 缺省返回一行 `key=ALL`**，无数据给空页而非全 0 行（D-142）
- [x] **「立即执行注销」二次确认复用 2006**，不新增错误码（D-143）
- [x] **V13 迁移**（108 行）：`app_user.username` + `totp_secret` + `totp_enabled` + `ux_app_user_username` 部分唯一索引，**不造任何账号**
- [x] **两个 SQL 静态扫描进第 4 组门禁**：`gate_sql_xml.py`（注解 SQL 裸 `<>`）、`gate_sql_concat.py`（文本块拼接丢空格）（D-144）
- [x] **第 7 批 3 个后台端点补权限码**：`@RequirePermission(CONTENT_READ)`，**R-SEC-11 闭环**
- [x] **冒烟** `database/scripts/smoke_admin.sh`（936 行 / 30 节）：**`PASS=305 FAIL=0`** `SMOKE_ADMIN_PASSED`；第 25 节 AUDITOR 调写接口一律 2002 且留审计、第 26 节重放 refresh 返 1107、第 30 节先删 `user_session` 再删 `app_user`
- [x] **单测** `AdminRulesTest` 21 + `PermissionCodeTest` 3，全仓 **278 全绿**（+24）
- [x] **门禁** `bash database/scripts/gate_stage6_batch9.sh`（**第 9.5 批已扩到十组**）：**`ALL_GATES_PASSED`**，含**十一套既有冒烟回归全 0 失败**、新增第 10 组 `gate_r_ops_02.sh`（SMTP 端到端 `PASS=22`）；`smoke_admin.sh` **319/0**
- [ ] **C1 权限缓存 60s TTL 的残留风险**：角色变更后最长 60s 内旧权限仍生效。目前靠 `AdminController` 在服务方法返回（事务已提交）后调 `evict`；**将来新增改角色的写路径若忘记调 `evict`，会退化成纯 TTL**（R-SEC-12）
- [ ] **C2 TOTP 只有 schema 没有校验器**：启用后账号无法登录（明确失败而非静默降级）。接入校验库后只需换 `AdminAuthService.verifyTotp` 的实现（R-SEC-13）
- [ ] **C3 超管自举依赖环境变量**：变量泄露 = 后台完全失守。生产必须走密钥管理，`.env.example` 已写明「建好账号后把密码删掉」（R-OPS-01）
- [x] **C4 本环境 SMTP 未接入（TBD-06）** → **第 9.5 批已关闭**：接真实 SMTP（`org.eclipse.angus:jakarta.mail`，`diewei.mail.*` 开关默认关）+ `create()` 在邮件不可投递且 `sendInvite=true` 时抛 2014 且不落库（不留死账号）+ 新增 `POST /admin/admins/{id}/reset-password`（响应返回一次性明文口令、吊销会话、解锁、写审计），新管理员拿口令不再依赖邮件。`gate_r_ops_02.sh` 用自带 `smtp_sink.py` 端到端 `PASS=22 FAIL=0`（D-148~D-150）。**生产仍需配 `diewei.mail.*`**
- [ ] **C5 后台 39 页只有 8 页**：第 10 批范围。接口面已全部打开，页面按权限域分批

### 阶段 6 第 9.5 批：收尾补丁（B1b + R-OPS-02 + R-EXT-09）（2026-12-08）

- [x] **B1b 并发扩面**：`stress_quota_multipath.sh` 四路并发（同步×16 + SSE×16 + 管理员调额度正/负）`PASS=23 FAIL=0`（D-145，已提交）
- [x] **R-OPS-02 关闭**：见 C4（D-148~D-150）
- [x] **R-EXT-09 诚实化**：`AdminModelService.test` 对 EMBEDDING 模型改走 `embeddings` 探活（D-151），`smoke_admin.sh` 加断言
- [x] **门禁扩到十组**：`gate_stage6_batch9.sh` 新增第 10 组 = `gate_r_ops_02.sh`；`ALL_GATES_PASSED`；`smoke_admin.sh` **319/0**；十一套回归零 FAIL
- [ ] **D1 R-EXT-09 上游仍缺失**：向量召回 / HNSW / `halfvec` / 融合排序真实效果未验证，需有 embedding 上游环境补验
- [ ] **D2 三条数据层「假可用」待用户定夺（D-151 已登记）**：①`model_definition` id=5 `text-embedding-3-small` 标 `ENABLED` 而上游 404；②`KnowledgeMappings.ERROR_PREFIX_INDEX` 全仓零写入点 → 向量化失败永远显示 `PARSE_FAILED`；③`1509` 文案「请稍后重试」在上游不存在时误导。**策略（降级纯关键词 / 硬失败 / 保持）待拍板**

- [x] **修复同一笔预扣被终结两次**：`QuotaService.settle/release` 先 `lockAccount`（`FOR UPDATE`）再查终态流水，已终结则静默返回（D-116）
- [x] **修复取消不等于退款**：`MessageService.cancel` 只在 `PENDING → CANCELLED` 时释放预扣；`STREAMING → CANCELLED` 交给持流方按实际用量结算
- [x] **修复 `failEarly` 不回收预扣**：`releaseReservation` 提升为 public 并复用（此前 `rebuildTurn` 失败后预扣永久泄漏）
- [x] **修复卡在 `STREAMING` 的消息无人回收**：`listStaleStreaming` + 回收器第二路扫描（阈值 15 分钟）
- [x] **对账工具** `database/scripts/reconcile_quota_reservations.sh`（默认只报告，`--apply` 才补齐；默认只处理 30 分钟前的预扣）
- [x] **冒烟** `database/scripts/smoke_quota.sh`：四场景 22 条断言 `PASS=22 FAIL=0`；既有 9 套冒烟 655 条断言全部复跑通过
- [x] **历史脏数据已对账**：12-04 遗留两笔补齐 `:release`，演示账号 `reserved 4096 → 0`
- [ ] **Q1 历史那条「双重终结」流水删不掉**（`trg_quota_transaction_append_only` 禁 UPDATE/DELETE）：保留为历史证据，`smoke_quota.sh` 用流水水位把历史与本次运行分开断言
- [ ] **Q2 对账脚本目前靠人工跑**：若再次泄漏不会自动发现，第 8 批做额度域时接入定时对账 + 监控指标
- [ ] **Q3 单账户粒度 `FOR UPDATE`**：同一用户并发结算会串行（一条 `UPDATE` 的时长），可接受，暂不优化

### 阶段 6 第 10 批：后台 Web 前端 39 页（2026-12-08）

- [x] **26 个新视图 + 8 个 api 模块 + 路由 + 布局**：`diewei-admin-web/src` 38 文件 `+4976/−53`；`pnpm build`（`vue-tsc --noEmit && vite build`）**0 TS 错误**（D-154~D-156）
- [x] **权限码驱动**：`meta.permission` 声明式守卫 + 按钮级 `auth.has()`；菜单从路由表推导（D-154）
- [x] **无空壳**：3 个无后端端点的页面诚实跳过（A-30/A-31 Agent 管理、A-62 续费/退款）
- [x] **验收报告** `docs/05-engineering/STAGE6_BATCH10_ACCEPTANCE_REPORT.md`
- [x] **W1 C-1 契约缺口（已补 D-157）**：新增 `AdminQuotaAccountDto`（含 `accountId`/`userId`），`GET /admin/quota/accounts` 改返回它；额度列表已能显示归属用户
- [x] **W2 C-2 契约缺口（已补 D-157）**：新增 `AdminPlanDto`（含 `id`/`status`/`sortOrder`），套餐编辑直接用 `plan.id`，移除 prompt 手填
- [x] **W3 C-3 契约缺口（已补 D-158）**：新增 `GET /api/v1/admin/models/{id}`，模型详情改用 `getModel(id)`
- [ ] **W4 C-4 缺端点**：A-30/A-31（`/admin/agents`）、A-62（续费/退款记录）无后端端点，页面未做（属新增业务边界，待用户定夺）
- [ ] **W5 视觉/交互待用户审核**：本批只到「构建通过 + 逻辑对齐契约」，未做像素级 UI 走查

### 三缺陷 + 一隐性缺陷修复（2026-12-07，第 7 批后补，非新增批次）

- [x] **缺陷①同步路径丢错误码**：`POST /conversations/{id}/messages`（不带 `stream`）在模型不可用时返 `1007 服务器内部错误`，而流式路径同场景能正确给出 `1601/1604`。根因是 `MessageService.send` 的 `catch` 里 `throw e` 把 `ModelUpstreamException` 原样抛给 api 层，而 `GlobalExceptionHandler` 只特判两个 Spring Security 异常。修法：application 层 `translateFailure` + `userFacingOf` 六档文案，`BizException` 原样 rethrow（D-117）
- [x] **缺陷②`analyze` 误报 1605**：图片以预签名 URL 交给上游，magpie 透传给云端 provider 由它去拉，`127.0.0.1:9000` 拉不到 → `400/11133` → 被翻译成「当前模型不支持视觉」，把用户引向无效方向。修法：改 base64 内联，400 文案不再断言「不支持视觉」（D-118）
- [x] **缺陷③价格单位小 1000 倍**：`V9` 把 magpie 的 per-token 价写进 per-1K 列。新建 `V12__fix_local_gateway_price_unit.sql`（`never-stuck`/`deepseek-v4.1` → `0.000150`/`0.000600`，带三段 `RAISE EXCEPTION` 自检 + 列注释）；**不补 `billing_rule`**——`numeric(14,6)` 存不下 `1.5e-10`，一条「价格为 0」的规则比没有规则更危险（D-119）
- [x] **缺陷④带图对话从未把图发给上游**：`insertParts` 写了 `part_type='IMAGE'`、`ref_count` 也真的加，但 `toRequest` 只发文本（全仓 `new GatewayMessage(...)` 只有 `MediaAnalysisService` 传了 `imageUrls`）。后果是用户发图问颜色、模型收不到图照样回答，而冒烟那条「带图对话成功」**在图片没发出去时也是绿的**。修法：`ChatService.imageUrlsOf` 读回图片分段 → `MediaImageEncoder` 编码 → 作为本轮 USER 的 `imageUrls`；读不到图必须抛（不能静默跳过）；只发本轮不发历史轮（D-120）
- [x] **冒烟全部改成能证伪的断言**：`smoke_media.sh` 91/91（原 82）——新增「回复认得出蓝/紫/靛」「分析返回非空描述」「analyze 走成功路径没有上游失败 WARN」；带图对话从 `$IMG_ID`（假 JPEG，网关必拒）改用真 PNG
- [x] **门禁第 8 组的视觉探针换成真 PNG**：原用 1x1 透明占位图，会被上游按「解码失败」拒成 400，与「不支持视觉」不可区分——**这正是 R-EXT-10 当初误判的来源之一**。现在探针是 96x96 纯色 PNG，且 `VISION_INPUT_HTTP` 从「记录」升级为**参与门禁判定**（`GATE8C`）
- [ ] **V1 `analyze` 的 detail 仍合并了两种成因**：「图片拉不到」与「模型不接受图片」返回同一个 400，只能给合并文案。要分开需上游提供可区分的错误码（当前 `11133` 通用）
- [ ] **V2 历史轮图片不发**：多轮里用户引用上一轮的图（「刚才那张图再描述一遍」）模型看不到。要做需给 `ChatContext.ChatTurn` 加 mediaId 并权衡 token 成本

---

### 后台 UI/UX 走查（2026-12-08）

- [x] 27 个后台页面逐页截图走查（console/异常/HTTP≥400 均为 0）
- [x] 修 12 类展示缺陷（时间/截断/列宽/默认标记/术语/空值）
- [ ] 窄屏（<900px）逐页回归（R-UX-01）
- [ ] 后端失败路径补写 `model_usage.error_code` / `request_id`（R-UX-02）
- [ ] `element-plus` 按需引入（R-UX-03）
- [ ] 表单提交/分页/二次确认的点击级交互回归（R-UX-04）

## 阶段 7（集成测试 + 业务闭环）— 已完成全量真跑（2026-12-08）

- [x] **E2E-01~E2E-13 全量真跑**：`bash database/scripts/e2e/run_e2e.sh` → 13/13 场景 PASS、1058 断言 0 失败（`E2E_ALL_SCRIPTS_PASSED`），结果 `docs/07-testing/E2E_RESULTS.md`（D-167）。
- [x] 编排器 `database/scripts/e2e/run_e2e.sh` + 缺口脚本 `e2e_gap.sh`（切模型一致性 / 多设备同步与吊销）。
- [ ] **外部依赖项复验（LIMITED，上游/商户接入后必须重跑）**：E2E-07 embedding（R-EXT-09，现仅本地哈希非语义）、E2E-08 ASR/TTS（无供应商 1806/1807）、E2E-09 支付（未接真实商户 1706）。
- [ ] 未覆盖：iOS（需 macOS）、真实支付退款、跨区/异地备份、多实例 HA。
- [ ] **安全语义登记**：吊销会话对无状态 access token 的生效窗口 ≤15 分钟（`jwt.user.access-ttl=900s`，refresh 时生效）；若需即时吊销须引入 token denylist（当前未做）。

## 阶段 8（部署上线 + 交付验收）

- [x] 生产编排 `docker/docker-compose.prod.yml`（六服务 api/worker/postgres/redis/minio/nginx，仅 nginx 发布端口，资源/日志/重启策略）+ `docker/.env.prod.example` + `docker/nginx/conf.d/diewei.conf`
- [x] 生产构建：后端 fat-jar 镜像重建（api/worker 共用，含 `db/migration`）；App Web `flutter build web --release` 产物放入 `docker/www/app`、admin `dist` 放入 `docker/www/admin`
- [x] 起栈验证：六容器 healthy、Flyway 应用 13 迁移（v13）、`verify_prod.sh` `PASS=14/0 PROD_STACK_VERIFIED`
- [x] 备份恢复演练：`database/scripts/backup_restore_drill.sh` `PASS=18/0`（pg_dump 1,129,142 bytes、12 表行数一致、对象 62/62）
- [x] `docs/08-deployment/` 四文档（DEPLOYMENT_GUIDE / OPERATIONS / BACKUP_RESTORE / DELIVERY_REPORT）+ 决策 D-159 + 提交 `01854d9`
- [x] **WAL 连续归档**（D-164）：`docker-compose.prod.yml` 的 postgres `archive_mode=on` + `pgwalarchive` 卷，实测 `pg_switch_wal` 后 `archived_count=1/failed_count=0`、归档目录出现 16MB WAL 段（RPO 可压到分钟级，前提见下条）
- [x] **物理基础备份 `basebackup.sh`**（D-164）：`pg_basebackup` 打 tar.gz（实测 4,836,516 bytes 可解包）；**PITR = 物理基础备份 + WAL 归档**，两者已就绪
- [ ] **PITR 一键恢复脚本 + 端到端演练**（解包→`recovery.signal`→WAL 重放→提升）— 未做，仅规程（`BACKUP_RESTORE.md §4.1`）
- [ ] **WAL/基础备份异地/跨区存放 + 备份加密/签名** — 未做（当前同宿主卷，仅防逻辑损坏，不防整机损毁）
- [x] **监控巡检 `monitor.sh`**（D-164）：六容器/API health/磁盘/`async_job` 死信与失败/`pg_stat_archiver`/备份新鲜度，`PASS=13/0`；**告警投递仍缺**（无内置告警通道，需外部 uptime/cron 钩子承接）
- [ ] **多实例 / 高可用**（`ChatStreamService` 并发闸是进程内计数，多实例各限 3×N；需 Redis 分布式计数并处理实例崩溃释放）— 未做
- [ ] **真实前端产物入 CI**：`docker/www/{admin,app}` 现放本地构建产物，需 CI 构建后放入
- [ ] 上线前替换 `.env.prod` 全部 `CHANGE_ME`、换真实证书（自签仅联调）

---

## 环境待办（阻塞后续阶段）

- [x] ~~安装 Flutter SDK~~ → **已解决**：3.50.1 stable（镜像 `storage.flutter-io.cn`，官方源仅 45 KB/s）
- [x] ~~安装 pnpm~~ → **已解决**：12.25.1（`npm install -g`，无 sudo 故 `corepack enable` 不可用）
- [x] ~~安装 pip~~ → **已解决**：26.3（`get-pip.py --user --break-system-packages`，`ensurepip` 不可用）
- [x] ~~安装 psql / 用 docker exec~~ → **已解决**：改用 Docker Desktop 起 `pgvector/pgvector:pg16` 容器（`diewei-pg-verify`，端口 55432）执行全部 DDL 与断言，宿主无需装 psql
- [x] ~~pgvector 扩展可用性~~ → **已实测**：0.8.7，`halfvec` + HNSW 全支持
- [ ] **Android SDK**（仅打包 APK 需要；`flutter analyze`/`flutter test` 不需要，故不阻塞阶段 5/6）
- [ ] 安装 redis-cli（可选，仅排障用）
- [x] ~~确认可用的模型 Provider Key~~ → **第 5 批已用本机 3425 网关验证**（`http://127.0.0.1:3425`，OpenAI 兼容、无需鉴权、3 个模型），真实出字并有 `usage.estimated=false` 证据。**商业 Provider Key 仍未提供**（Anthropic 协议适配器只写了骨架未跑通），阶段 7 前需要
- [ ] 确认 ASR/TTS 供应商（TBD-02）
- [ ] 确认支付与邮件方案（V1 降级，需产品确认）

---

## 产品侧待用户决策

- [ ] 免费额度具体数值（注册赠多少 Token / 每日上限）— 阶段 3 已用占位值 200000/月
- [ ] Pro 订阅价格与权益边界 — 阶段 3 已用占位值 39 元/月、5M tokens
- [ ] 模型清单：V1 首发接入哪几家、哪几个模型 — 阶段 3 已用占位 5 个（deepseek-chat / deepseek-reasoner / gpt-4o-mini / text-embedding-3-small / claude-sonnet-4）
- [x] 注销后 `quota_transaction` / `audit_log` 保留口径 → **D-041：脱敏保留 3 年**（2026-12-03 用户拍板）
- [x] 向量维度锁 1536 是否接受 → **已锁 1536 + halfvec**（D-036/D-037）
- [ ] 记忆待确认阈值是否采用 0.75
- [ ] 媒体保留期默认天数
- [x] ~~是否需要第一阶段就做数据导出（AC-AUTH-16 工作量不小）~~ → **2026-12-08 已做**（D-153，用户 m08416「都做继续」）：异步导出端点 + handler + App 页已落地（见 B2）


### 阶段 6 支付通道补批：微信/支付宝（2026-12-08）

- [x] 迁移 V14 `payment_order`（订单状态机 + 幂等键唯一索引）
- [x] `PaymentGateway` 端口 + 微信 `WechatPayGateway` / 支付宝 `AlipayGateway`（RSA-SHA256 / RSA2 签名、AES-256-GCM 解密）
- [x] `HttpTransport` 端口 + `JdkHttpTransport`（AR-08）
- [x] `PaymentOrderService` 下单 / 查单 / 回调激活订阅（先 expire 旧 ACTIVE 再 insert）
- [x] 用户端点 3 + 回调端点 2 + 后台只读端点 2；错误码 1709/1710
- [x] admin-web「支付订单」页 + `api/payments.ts`
- [x] `payment_mock.py` + `gate_payment_e2e.sh`（PASS=29 FAIL=0）
- [ ] **P1 真实商户参数**：微信 mchId/appId/APIv3Key/商户私钥/平台证书、支付宝 appId/应用私钥/支付宝公钥（需用户提供），否则只有 mock 验证
- [ ] **P2 周期发放额度**：激活订阅后接入额度发放器（本批故意不发，避免月中升级叠加整月）
- [ ] **P2 App 端下单页**：需在 App 会话接线 `POST /subscription/orders` + 扫码/跳转
- [ ] **P3 退款/对账**：无退款端点，对账靠后台只读列表人工核

### 阶段 6 收尾（R-EXT-09 兜底 + 后台 UI/UX，2026-12-08）

- [x] R-EXT-09 本地哈希向量兜底（D-165）：`LocalHashingEmbedder` + `MemoryVectorizer` 降级 + 开关；knowledge 冒烟 87/0
- [x] 演示库默认聊天模型切免费 `workbuddy/hy4flash-free`（仅演示，不进迁移）
- [x] 后台 UI/UX：`global.css` + `AdminLayout` 折叠/面包屑/用户下拉 + 登录双栏（D-166）
- [x] 冒烟双模断言（`smoke_knowledge.sh`/`smoke_memory.sh`）
- [ ] **K2 / R-EXT-09 仍未关闭**：没有任何真实 embedding 上游。需要「本地部署 bge-small/nomic-embed（要模型权重+运行环境）」或「购买 embedding API」。本地哈希兜底只保证链路可跑，语义质量差
- [ ] 演示库 `model_definition` 里 `id=5 text-embedding-3-small` 仍标 ENABLED 但上游 404 —— 建议后台停用或改为真实上游
- [ ] 后台 34 页中仅 7 页做了视觉走查，其余（额度/任务/权限/模型等）未逐页检查空态与列宽

