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

## 阶段 6（模块开发，11 批）— 第 4 批已完成，待用户审核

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

- [ ] **BYOK 只做绑定校验，无法真实调用**：`user_api_key.encrypted_key` 的解密链路（`AES_MASTER_KEY`）完全没有接入——`application.yml` 里没有该配置项，`docker/.env` 的 `AES_MASTER_KEY` 没有任何代码读取。第 6 批（模型网关）必须一起做
- [ ] **`user_api_key` 无 CRUD 端点**：契约有 `GET/POST/PATCH/DELETE /api/v1/user/api-keys` 四个端点，属第 5 批。没有创建路径，BYOK 分支实际不可达
- [ ] **`modelType=IMAGE` 与 `VISION` 返回相同结果（都空）**（D-074）：契约写 `IMAGE`、库写 `VISION`，两边都收但不做映射，客户端可能误以为两者等价。需产品侧定夺统一用哪个词
- [ ] **辅助用途的 `maxOutputTokens`/`fallbackModelId` 无写入路径**：`agent_model_config` 有这两列，但契约的 `ModelSwitchRequest` 不含，当前只能保持默认 NULL
- [x] ~~**`agent_setting` 仍无读写端点**~~ → **2026-12-04 已补**（D-083/D-084，见 `PROJECT_PROGRESS.md` §五之七）。遗留一个语义点：`agent_model_config.temperature` / `maxOutputTokens` 会盖过 `agent_setting` 的同名列，前端须在 UI 上说明优先级，否则用户会以为设置没生效
- [ ] **冒烟脚本共用端口 18099 的时序问题**（已修，登记以免回退）：`smoke_model.sh` 与 `smoke_agent.sh` 在门禁里连着跑，前一个 `trap kill` 到套接字真正释放之间有窗口，后一个的 `ss` 探测会误判「端口被占用」。两个脚本现都改为「最多等 30 秒让端口释放」，**不要再改回裸探测**
- [ ] **`1612 BYOK_NOT_ENABLED` 未使用**：V6 种子的 FREE 套餐 `features.byok=true`，判定恒通过。待套餐体系落地后接入
- [ ] **R-SEC-02 的新待确认点：`UserApiKey.getEncryptedKey()` 目前无调用方**：第 5 批接入解密时必须确认它不会出现在任何响应体（`toString`/JSON 序列化/日志）。当前三个查询路径（`findOwned`/`countActive`/`listActiveProviderIds`）都没有泄露面
- [ ] **并发创建仍可突破 `agent_limit`**（沿用第 3 批，见 `RISK_REGISTER` R-ARC-08）：本批不涉及创建，未修

---

## 环境待办（阻塞后续阶段）

- [x] ~~安装 Flutter SDK~~ → **已解决**：3.50.1 stable（镜像 `storage.flutter-io.cn`，官方源仅 45 KB/s）
- [x] ~~安装 pnpm~~ → **已解决**：12.25.1（`npm install -g`，无 sudo 故 `corepack enable` 不可用）
- [x] ~~安装 pip~~ → **已解决**：26.3（`get-pip.py --user --break-system-packages`，`ensurepip` 不可用）
- [x] ~~安装 psql / 用 docker exec~~ → **已解决**：改用 Docker Desktop 起 `pgvector/pgvector:pg16` 容器（`diewei-pg-verify`，端口 55432）执行全部 DDL 与断言，宿主无需装 psql
- [x] ~~pgvector 扩展可用性~~ → **已实测**：0.8.7，`halfvec` + HNSW 全支持
- [ ] **Android SDK**（仅打包 APK 需要；`flutter analyze`/`flutter test` 不需要，故不阻塞阶段 5/6）
- [ ] 安装 redis-cli（可选，仅排障用）
- [ ] 确认可用的模型 Provider Key（至少 1 家真实 Key 供端到端验证）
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
- [ ] 是否需要第一阶段就做数据导出（AC-AUTH-16 工作量不小）
