# 阶段 6 收尾补丁验收报告：B1b 并发扩面 + R-OPS-02 真实 SMTP + R-EXT-09 向量化诚实化

> 文档性质：阶段 6 第 9 批之后的**收尾补丁轮**（非新增批次）。用户授权原话（消息 m23542）：
> 「先把这三件处理掉 再开始做第10批 第11批我让另一个会话做」。
> 本报告覆盖三件事：① B1b 额度并发四路扩面压测；② R-OPS-02「后台管理员的邮件开通闭环」；③ R-EXT-09「无 embedding 上游时的诚实行为」。
> 相关决策：D-145（B1b）/ D-148~D-151（R-OPS-02 与 R-EXT-09）。

---

## 1. 本轮要解决什么（以及不解决什么）

| # | 事项 | 原始问题 | 本轮目标 | 明确不做 |
| --- | --- | --- | --- | --- |
| 1 | **B1b 并发扩面** | R-ARC-04 只压过「12 并发同步路径」，SSE 异步路径 / 32+ 并发 / 第 9 批新增的「管理员调额度」写入路径从未被同时压过（两条写路径共用 `quota_account` 同一行） | 四路并发真打上游 + 管理员调额度并发，验证不变式 | — |
| 2 | **R-OPS-02 邮件闭环** | SMTP 未接入时 `sendInvite=true` 会**静默建出一个谁也登不进去的管理员账号**；`MailSender.isDeliverable()` 全仓零调用点 | 让「新管理员拿到可用口令」这件事不依赖邮件；配置 SMTP 时真能发信 | 不接第三方邮件服务（本机无 SMTP、无外网，见 §3） |
| 3 | **R-EXT-09 向量化** | 本环境无 embedding 上游；`AdminModelService.test` 对 embedding 模型发**对话**请求，结论误导 | ① 让 embedding 模型的连通性测试走 `embeddings` 探活（诚实）；② 把「无上游时的产品策略」登记待用户定夺 | 不接 embedding 上游（不存在）；不擅自改「检索降级纯关键词」的产品边界 |

---

## 2. B1b 额度并发四路扩面压测（已完成，D-145）

- 脚本：`database/scripts/stress_quota_multipath.sh`，结果 `PASS=23 FAIL=0 R_ARC_04_B1B_PASSED`。
- 覆盖：同步对话扣费 + SSE 异步路径 + 32 并发 + `POST /admin/users/{id}/quota/adjust` 管理员调额度，与用户扣费**同时**打同一 `quota_account` 行。
- 关键新发现（D-145）：SSE 并发上限（`1310`）被拒时，**预扣与占用标记未立即归还**，要等 `StaleTurnReaper` 才回收 → 时间窗内额度被凭空占用。已修复为「被拒即归还」。
- 不变式仍恒等：`available = total - used - reserved`；`RESERVE`/`SETTLE` 一一配对；无重复幂等键；`model_usage` 无负 token。

---

## 3. R-OPS-02：后台管理员邮件开通闭环

### 3.1 环境事实（决定了方案取舍）
- Spring Boot **3.3.13**；BOM 管理 `org.eclipse.angus:jakarta.mail:2.0.3` 与 `jakarta.mail:jakarta.mail-api:2.1.3`，**本地 jar 齐全可离线解析**。
- **没有 3.3.x 的 `spring-boot-starter-mail`**（本地只有 3.5.16），且 `curl repo1.maven.org` **无外网** → 直接引 `angus:jakarta.mail`，不引 starter。
- **本机无任何 SMTP 服务**（无 aiosmtpd、Python 3.12 移除 `smtpd`、无 mailhog/mailpit 容器、无外网拉镜像）→ 自带一个 118 行的 `smtp_sink.py`（socket 实现的只收不发服务端）用于真跑验证。
- 顺带修了 `~/.m2` 的离线可用性：mail jar 的 `_remote.repositories` 仓库 id 与生效仓库不符，`mvn -o` 报 "has not been downloaded from it before"；删除 `org/eclipse/angus`、`jakarta/mail`、`jakarta/activation` 三棵子树的 `_remote.repositories` 与 `*.lastUpdated` 后，`mvn -o` 正常。

### 3.2 实现
| 层 | 文件 | 作用 |
| --- | --- | --- |
| 配置 | `diewei-server/diewei-application/src/main/java/com/diewei/application/mail/SmtpMailProperties.java`（43 行） | `@ConfigurationProperties("diewei.mail")`；`deliverable()` = enabled && host && from |
| 实现 | `.../application/mail/SmtpMailSenderConfig.java`（133 行） | `@ConditionalOnProperty(enabled=true)` 才装配；`jakarta.mail` 真发信，成功 `SENT`、异常 `FAILED` 不抛 |
| 互斥 | `.../application/mail/LoggingMailSenderConfig.java`（改） | 改为 `havingValue=false, matchIfMissing=true`，与 SMTP 实现**属性互斥** |
| 业务 | `.../application/admin/auth/AdminAccountService.java`（+105 行） | ①`create()` 邮件不可投递且 `sendInvite=true` → 2014；②新增 `resetPassword(...)`；③`sendPasswordResetMail(...)`；④`recordMailLog` 增 `mailType` 形参 |
| 域 | `diewei-server/diewei-domain/src/main/java/com/diewei/domain/user/mapper/AppUserMapper.java`（+24 行） | `resetAdminPassword(id,hash,now)`：改密 + 清 `failed_login_count` + 清 `locked_until`，带 `user_type='ADMIN'` 守卫 |
| 接口 | `.../application/admin/auth/AdminAuthViews.java`（+16 行） | `AdminPasswordResetRequest` / `AdminPasswordResetView` |
| 接口 | `diewei-server/diewei-admin/src/main/java/com/diewei/admin/auth/AdminController.java`（+18 行） | `POST /{id}/reset-password`（`admin:write`） |
| 错误码 | `diewei-server/diewei-common/src/main/java/com/diewei/common/api/ErrorCode.java`（生成） | `ADMIN_ONBOARDING_UNAVAILABLE("2014", 503)` |
| 契约 | `tools/api/{api_errors,api_schemas,api_endpoints}.py` + `docs/04-api/*`（生成） | 2014 + reset-password 端点（158 接口 / 221 schema） |
| 运维 | `application.yml` / `docker/.env.example` | `diewei.mail.*` 一组开关（默认 `enabled=false`） |
| 门禁 | `database/scripts/smtp_sink.py`（118 行）+ `database/scripts/gate_r_ops_02.sh`（236 行） | 真起 sink 端到端验证 22 条 |

### 3.3 关键行为
- **建号**：`sendInvite=false` → 正常返回 `AdminAccountDto`（不含明文）；`sendInvite=true`（默认）且**邮件不可投递** → 抛 **2014（HTTP 503）**，**一个字段都不落库**（不留死账号）；`sendInvite=true` 且邮件可投递 → 201，`afterCommit` 发出含初始口令的邀请邮件（mailType `OTHER`）。
- **重置口令**：`POST /admin/admins/{id}/reset-password {reason}` → 生成一次性口令、**响应返回明文**（全平台唯一）、吊销该管理员全部会话、写审计 `ADMIN_PASSWORD_RESET`；邮件可投递时再发一封（mailType `RESET_PASSWORD`）。reason < 5 字符 → 2012；目标非管理员 → 1004。

### 3.4 验证（`gate_r_ops_02.sh` → `PASS=22 FAIL=0 R_OPS_02_PASSED`）
真起 `smtp_sink` + 启用邮件的 api 实例，端到端证明「邮件里的口令不是装饰」：
1. 超管登录拿到 token。
2. `sendInvite` 默认建号 → **201**（邮件可投递，不再 2014），接口**不返回明文**；sink 收到邀请邮件、主题含「账号已创建」、能抽出初始口令。
3. **用邮件里的口令真登录 → code=0**。
4. `reset-password` → 200，响应返回新明文；sink 收到第二封、主题含「初始口令已重置」、**邮件里的新口令与响应一致**。
5. 重置后**旧口令失效（登录报 2001）、新口令可登录（code=0）**。
6. `mail_send_log` 里 `provider='SMTP' AND send_status='SENT' >= 2`，类型含 `OTHER` 与 `RESET_PASSWORD`；api 日志无 ERROR。

---

## 4. R-EXT-09：无 embedding 上游时的诚实行为

### 4.1 上游事实（复测）
- `GET http://127.0.0.1:3425/v1/models` → 200，只有 3 个 CHAT 模型，**无任何 embed 模型**。
- `POST /v1/embeddings`：`text-embedding-3-small` → **404**（`magpie knows no model...`）；`group/never-stuck` → **500**（`11351:embedding model ... not found`）。
- 因此 `MemoryVectorizer` / `KnowledgeSearchService` 在本环境只能稳定抛 `1509`，向量召回 / HNSW / `halfvec` 读写 / 融合排序**一条都没真跑过**（历史风险仍在，需有上游环境补验）。

### 4.2 本轮修复（诚实的实现缺陷）
`diewei-server/diewei-application/src/main/java/com/diewei/application/admin/model/AdminModelService.java`（+58 行）：
- `test(...)` 在构造 `ChatRequest` 前判 `ModelDefinition.TYPE_EMBEDDING.equals(model.getModelType())` → `testEmbedding(...)`。
- `testEmbedding(...)` 走 `modelGateway.embed(route, new ModelProviderAdapter.EmbeddingRequest(upstreamName, List.of(prompt)))`；成功 `replyPreview = "embedding ok：vectors=N dim=D"`；失败把真实上游摘要写进 `normalizedError/rawError`。
- **不改**全局健康检查（不把整体 health 从 UP 拖成 DEGRADED）；**不改**「无向量直接 1509」（D-100 产品决策）。

### 4.3 验证
`smoke_admin.sh` 第 16 节新增断言：对库里第一个 `EMBEDDING` 模型调 `/admin/models/{id}/test` → `code=0`，且满足「ok=true 时 `replyPreview` 以 `embedding` 开头 / ok=false 时有 `normalizedError` 或 `rawError`」——证明走的是 embed 分支而非对话。

### 4.4 登记待用户定夺（未擅自改产品边界）
1. **`model_definition` id=5「text-embedding-3-small」标 `ENABLED` 而上游 404 = 假可用**（数据问题，运维可用 `PATCH /admin/models/{id}` 停用或改指向）。
2. **`KnowledgeMappings.ERROR_PREFIX_INDEX="INDEX:"` 与 `API_STATUS_INDEX_FAILED` 全仓零写入点 = 死枚举** → 文档向量化失败时状态永远显示 `PARSE_FAILED`（把「向量化失败」误报成「解析失败」）。
3. **`EMBEDDING_FAILED(1509)` 文案「请稍后重试」在上游不存在时是误导**（永远不成功）。
> 三者的产品策略（**降级纯关键词 vs 硬失败 vs 保持现状**）属产品边界，按 AGENTS §5 禁令 9/10 待用户拍板。

---

## 5. 门禁与回归（全绿）

`database/scripts/gate_stage6_batch9.sh` 已从 9 组扩到 **10 组**，新增第 10 组 = R-OPS-02 真 SMTP 端到端。本轮实测：
- 1 单测（`mvn -o -B test`，含 ArchUnit AR-01~AR-08）= **0**
- 2 打包（`clean package`）= **0**，jar 约 **96.4 MB**
- 3 契约三生成器 `--check`（错误码 113 / 限流 19 / OpenAPI 158 接口 221 schema）= **0/0/0**
- 4 SQL 静态检查（`gate_sql_xml.py` / `gate_sql_concat.py`）= **0/0**
- 5 管理后台 `pnpm build` = **0**
- 6 App `flutter analyze` + `flutter test` = **0/0**
- 7 `smoke_admin.sh` = **PASS=319 FAIL=0**（较第 9 批 305 增 14 条：重置口令 / 2014 守卫 / embedding 分支）
- 8 既有十一套冒烟回归（auth/agent/model/chat/byok/memory/worker/quota/knowledge/media/billing）= 全 **0 FAIL**
- 9 外部依赖（网关 3 模型 / MinIO 200）= **0**
- 10 `gate_r_ops_02.sh` = **PASS=22 FAIL=0**
- 汇总：**ALL_GATES_PASSED**

---

## 6. 十条质量禁令自检（AGENTS §5）

1. 不建空目录/空类/空文件 —— `SmtpMailProperties`/`SmtpMailSenderConfig` 均有真实逻辑并被门禁覆盖。
2. 不用假数据冒充真实数据 —— `smtp_sink.py` 是测试服务端，`SmtpMailSender` 是真实 `jakarta.mail` 发信；建号/重置都真落库。
3. 不用 Mock 冒充模型调用 —— embedding 测试真打上游（本环境得真实 404/500）。
4. 不构建就声称完成 —— 已 `clean package`。
5. 不测试就声称通过 —— 单测 + 319 冒烟 + 22 条 SMTP 端到端。
6. 不硬编码密钥 —— SMTP 凭据与 JWT 全部环境变量；sink 无认证仅为测试。
7. 不跳过权限校验 —— reset-password 走 `admin:write` 切面。
8. 不吞异常 —— 邮件发送失败记 `mail_send_log` 的 FAILED 行并 `log.error`，不静默。
9. 不擅改产品边界 —— R-EXT-09 的降级策略、两条数据层假可用全部登记待定夺。
10. 不确定能力标注待验证 —— R-EXT-09 仍标注「需有 embedding 上游的环境补验」。

---

## 7. 出口条件
- [x] B1b 四路并发 `PASS=23 FAIL=0`（D-145）
- [x] R-OPS-02 建号/重置/邮件端到端 `PASS=22 FAIL=0`
- [x] 邮件未接入时不再产生「登不进去的死账号」（2014 守卫）
- [x] embedding 连通性测试走 embed 分支（smoke 断言通过）
- [x] 10 组门禁 `ALL_GATES_PASSED`、`smoke_admin.sh` 319/0、十一套回归零回归
- [x] 决策 D-148~D-151 落档；R-OPS-02 风险闭环、R-EXT-09 降级为「仅缺上游」

## 8. 下一步
- 第 10 批：管理后台前端 39 页（由另一会话负责）。
- 第 11 批：App 补页面，已由并行会话完成并提交（`738f17c` / `7070f10`）。
- 待用户定夺：R-EXT-09 降级策略 + 两条数据层「假可用」修法；R-OPS-01（超管密码在 `.env` 明文，生产需走密钥管理）。
