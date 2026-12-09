# 上线差距分析（GO-LIVE GAP ANALYSIS）

- 日期：2026-12-09
- 方法：以 `docs/01-product/`（PRD / ACCEPTANCE_CRITERIA / APP_PAGE_LIST / ADMIN_PAGE_LIST / MVP_SCOPE）与 `docs/02-architecture/` 为基准，逐条比对**当前代码实际实现**，**不参考**既有风险登记里已发现的问题。
- 判定口径：**阻断上线**＝用户走不通主流程或明确违反 P0 验收项；**需产品决策**＝文档要求但产品边界未定；**可延后**＝不阻塞首发但验收项未满足。

---

## 0. 结论摘要

| 维度 | 文档要求 | 实际 | 缺口 |
| --- | --- | --- | --- |
| API 端点 | 171 | 172（含 1 个未登记的回调兜底） | **0**（覆盖率 100%） |
| App 页面 | 56（P-01~P-98，`APP_PAGE_LIST.md` 去重计） | 44 | **12 个页面缺失**，其中 3 处**阻断主流程** |
| 后台页面 | 39（A-01~A-111） | 35 视图 / 38 路由 | **3 个缺失**（均因后端无端点） |
| 验收项 AC | 126 条（12 类 / 表内 134 行） | — | **约 20 条未满足** |
| 非功能 NFR | 16 条 | — | **6 条未落地**（观测/CI/覆盖率/i18n/依赖扫描/APK） |

**最严重的三条**（阻断真实用户走通主流程）：
1. **注册后无法完成邮箱验证** → 新用户永远登不进去（P-08 缺页，且 App 无调用 `POST /auth/verify-email` 的任何入口）。
2. **App 内无法创建 Agent** → 首页只弹「创建向导将在下一次更新开放」，用户拿不到自己的 Agent，除"我的"以外的四个页签全是空的。
3. **知识库没有接入对话** → 文档要求「知识片段」参与上下文注入（FR-CTX-02 末位），实际只有独立检索接口，聊天不会用知识库回答（E2E-07 的「检索 → 回答 → 来源」闭环断裂）。

**另外还有一条与代码质量无关、但会直接让产品在上线第一天失效的**：
4. **平台模型没有密钥通道**（G-32）——`model_provider` 表无密钥列、`PLATFORM_*_API_KEY` 无任何代码读取，现在只有本机免鉴权网关能通；一旦指向真实 Provider，所有平台模型调用一律 401。

---

## 1. 阻断上线（P0，必须做）

### G-01 注册后无法验证邮箱，等于无法登录

| 项 | 内容 |
| --- | --- |
| 文档依据 | APP_PAGE_LIST **P-08 邮箱验证 `/auth/verify-email`**；AC-AUTH-01/AC-AUTH-09；PRD FR-AUTH |
| 后端 | **已实现**：`POST /api/v1/auth/verify-email`（`AuthService.verifyEmail(rawEmail, code)`，`AuthService.java:237`）、`POST /api/v1/auth/resend-verification`（`:281`）；注册写 `user.setEmailVerified(Boolean.FALSE)`（`AuthService.java:151`）；登录未验证抛 `EMAIL_NOT_VERIFIED`(1105)（`AuthService.java:377`）；验证码 10 分钟有效、60s 冷却 + 24h 5 次限流 |
| 前端 | **完全没有**：`diewei-app/lib/features/auth/` 只有 `login_page.dart`、`register_page.dart`；`auth_repository.dart` 只有 `login/fetchMe/logout/register/requestPasswordReset/changePassword`，**无 `verifyEmail` / `resendVerification` 方法**；注册成功后只弹一句「我们已向你的邮箱发送验证邮件」然后退回登录页（`register_page.dart:65-80`） |
| 后果 | 真实用户注册 → 收到 6 位验证码 → **App 里没有任何地方能输入它** → 登录被 1105 拒绝 → 账号永久不可用。演示账号能登录只是因为 `make_demo_user.sh` 直接把 `email_verified` 置真 |
| 工作量 | 小（1 个页面 + 2 个仓库方法 + 登录页 1105 分支跳转） |

### G-02 App 内无法创建 Agent（P-20~P-26 六页全缺）

| 项 | 内容 |
| --- | --- |
| 文档依据 | APP_PAGE_LIST **P-20 创建方式选择 / P-21 引导式 / P-22 Prompt / P-23 模板 / P-24 人格编辑器 / P-25 预览 / P-26 创建完成**；AC-AGENT-01（三种创建方式各跑一遍）、AC-AGENT-03（预览） |
| 后端 | **已实现**：`POST /api/v1/agents`、`POST /api/v1/agents/{id}/persona`、`POST /api/v1/personas/generate`（SSE）、`GET /api/v1/agents/{id}/growth` 等 17 个 Agent 端点全部可用 |
| 前端 | **完全没有**：`agent_repository.dart:31` 有 `create(...)` 方法但**无任何 UI 调用点**；`home_shell.dart:97-131` 的 `_showCreateAgentHint` 只是一个说明弹层，明确写「创建向导将在下一次更新开放」「这里**不放假表单**」 |
| 后果 | 新用户注册后进 App：首页提示"你还没有 Agent"，点创建只得到一句"下次开放"；对话/记忆/成长/知识四个页签永远无内容。**产品核心价值（拥有一个 Agent）在 App 端不可达** |
| 工作量 | 大（6 个页面，含人格编辑器 10 字段表单 + SSE 预览） |

### G-03 知识库未接入对话上下文（RAG 闭环断裂）

| 项 | 内容 |
| --- | --- |
| 文档依据 | FR-CTX-02 注入顺序末位「**知识片段**」；E2E-07「上传 → 解析 → 切片 → Embedding → 存储 → 检索 → **回答** → 来源」；AC-KB-06「回答携带 doc_id + chunk_id + 页码」 |
| 后端 | `KnowledgeSearchService.search(...)` **只被 `KnowledgeDocumentController` 调用**（`grep` 全仓仅此一处 + 测试）；`ChatService.buildContext`（`ChatService.java:547-567`）只拼 systemPrompt（人格 + 附加要求 + 记忆）+ 最近 N 条历史，**完全没有知识检索调用** |
| 后果 | 用户上传文档后，聊天时 Agent **不会引用文档内容**；「专属知识库」这个核心卖点在对话里不成立。检索接口能单独调通，但没有"回答 + 来源卡"的闭环 |
| 工作量 | 中（Context Builder 加知识注入 + 预算配额 + 来源回传 + App 来源卡） |

### G-04 Context Builder 无 Token 预算裁剪（AC-CTX-03 P0）

| 项 | 内容 |
| --- | --- |
| 文档依据 | FR-CTX-03「按模型 Context Window 动态分配 Token 预算（分区块配额 + 超限裁剪顺序）」；AC-CTX-03「给定小 Context Window 模型，总 Token ≤ 限制，裁剪按既定优先级（先裁历史原文，再裁知识，最后裁低置信记忆）」；AC-CTX-04「换模型重建」 |
| 实际 | `ChatService.buildContext` 只按 `agent_setting.history_message_limit` 取最近 N 条（`messageMapper.recentForContext(tenantId, conversationId, historyLimit)`），**全仓无 `contextWindow` / `tokenBudget` / 裁剪相关代码**（grep 0 命中）；`model_definition.context_window` 列存在但**没有任何读取点** |
| 后果 | 长对话 + 长记忆会直接撞上游 context 上限报错；切到小窗口模型不重建，必然失败 |
| 工作量 | 中（估算 token + 分区配额 + 三级裁剪 + 单测断言顺序） |

### G-05 无会话摘要（AC-CONV-11）

| 项 | 内容 |
| --- | --- |
| 文档依据 | AC-CONV-11「超过阈值后生成 `conversation_summary`，含消息区间；长对话上下文不超预算」；FR-CTX-02 的「对话摘要」区块 |
| 实际 | `conversation_summary` 表在 `V2__agent_and_conversation.sql:302` 建了，但**全仓唯一引用是注销清理 SQL**（`AccountPurgeMapper.java:88` `DELETE FROM conversation_summary`）——**没有任何写入/读取代码**；`SUMMARY` 用途只在 `ModelRouteResolver` 的注释与映射里出现，无实际调用方 |
| 后果 | 与 G-04 叠加：长对话只能靠丢历史，没有摘要兜底，用户体验断崖 |
| 工作量 | 中（异步摘要任务 + 版本化写入 + 上下文注入） |

### G-32 平台自有模型没有任何密钥通道（**生产必炸**）

| 项 | 内容 |
| --- | --- |
| 文档依据 | AC-MODEL-01「至少 2 家真实 Provider 成功返回」；FR-MODEL 平台模型选择 |
| 实际 | `grep -rn "PLATFORM_.*API_KEY" --include=*.java --include=*.yml` **0 命中**；`model_provider` 表**没有密钥列**（列只有 `code/name/protocol/base_url/api_path/auth_type/extra_headers/timeout_ms/max_retries/supports_stream/status/sort_order`）；`ModelRouteResolver`（`ModelRouteResolver.java:138-145`）只在 `byok` 分支里给 `apiKey` 赋值，**平台模式恒为 `null`**；`OpenAiCompatibleAdapter.baseRequest` 在 `hasCredential()==false` 时**不发 `Authorization` 头** |
| 后果 | 当前只有 `local-gw`（`http://127.0.0.1:3425`，**无需鉴权**，D-087）能通。换成 `api.deepseek.com` / `api.openai.com` / `api.anthropic.com` 任何一个都会 401 → 平台模型（也就是所有非 BYOK 用户）**全部不可用**。`docker/.env.example:46-47` 的 `# PLATFORM_OPENAI_API_KEY=` 是**注释掉的空想**，没有任何代码读它 |
| 旁证 | `docs/TODO.md:301` 已自认：「**`platform_secret` 表在任何迁移里都不存在**：平台 Key 只能走环境变量…后台管理批次补表」——但后台批次做完了，**这条没做** |
| 工作量 | 中（迁移建 `platform_secret` 或给 `model_provider` 加密列 + 后台写入 + 路由解密注入 + 审计脱敏） |

---

## 2. 需产品决策（文档要求但边界未定）

| 编号 | 缺口 | 说明 |
| --- | --- | --- |
| G-06 | **A-30 Agent 列表 / A-31 Agent 详情**（后台） | 后端无 `/api/v1/admin/agents` 端点。AC-ADM-03 要求后台不泄露内容，但运营确实需要看"哪些 Agent 存在"。是否开放、开放哪些字段（名称/状态/数量，绝不含人格正文）需产品定 |
| G-07 | **A-62 续费/退款记录**（后台） | 后端无端点；退款属资金流，涉及支付渠道对账。MVP 是否做退款需定 |
| G-08 | **P-06 用户协议 / P-07 隐私政策** | 无页面、无文档源。**上架应用商店与合规备案的前置条件**，内容需法务提供 |
| G-09 | **P-02 欢迎页（onboarding）** | 无引导页。影响首次转化，不影响功能 |
| G-10 | 免费额度 / Pro 价格 / 首发模型清单 | 库里有数值（FREE 0 元 / PRO 39 月 399 年、默认模型 `hy4flash-free`），但无产品确认文档 |
| G-11 | 记忆置信度阈值 0.75、媒体保留天数 | 代码里有常量，未与产品确认 |

---

## 3. 可延后（不阻塞首发，但 AC 未满足）

### 3.1 App 缺失页面（其余 6 个）

| 页面 | 状态 | 影响 |
| --- | --- | --- |
| P-41 记忆分类列表 `/memory/:category` | 缺（只有概览 Tab） | 记忆多了不好找 |
| P-53 成长记录详情 | 缺（只有时间线卡片） | 单条记录不可展开 |
| P-71 模型详情 / 能力 | 缺（只有 `models_page.dart` 列表） | 看不到上下文窗口/能力 |
| P-72 模型切换 | 缺独立页（`models_page` 只读展示） | 换模型需去 Agent 设置 |
| P-92 App 设置页 | 缺（零散 ListTile） | 无统一设置入口 |
| P-95 隐私设置 | 缺 | 与 G-08 一并做 |

### 3.2 工程与质量（AC-ENG / NFR）

| 编号 | 缺口 | 证据 | AC 依据 |
| --- | --- | --- | --- |
| G-12 | **无任何业务指标埋点** | 全仓 `MeterRegistry`/`Counter`/`Timer` **0 命中**；pom 无 `micrometer-registry-prometheus`；`/actuator/prometheus` 实测 **401** | NFR-OBS-01（QPS/错误率/模型延迟/Token/任务积压） |
| G-13 | **无结构化 JSON 日志** | 无 `logback-spring.xml`；`application.yml:260-266` 是纯文本 pattern | AC-ENG-11 |
| G-14 | **无 CI** | 仓库无 `.github/workflows`、无 `.gitlab-ci.yml`、无 Jenkinsfile | NFR-MAINT / ARCHITECTURE「ArchUnit 8 条规则 CI 阻断」 |
| G-15 | **无覆盖率统计** | pom 无 jacoco | AC-ENG-03（核心模块行覆盖率 ≥60%） |
| G-16 | **无依赖漏洞扫描** | 无 OWASP dependency-check / snyk 配置 | AC-SEC-07 |
| G-17 | **后台无前端测试** | `find diewei-admin-web/src -name "*.spec.ts"` = **0** | AC-ENG-05 |
| G-18 | **无 APK** | 缺 Android SDK；`diewei-app/android` 目录存在但从未构建 | AC-ENG-07 |
| G-19 | **无 i18n 结构** | 无 `.arb` 文件，中文硬编码在 widget 内（违反 AGENTS.md §6「文本不可硬编码」） | NFR-I18N-01 |
| G-20 | **无 iOS 构建声明文档** | 有 `ios/` 目录，无签名/构建说明 | AC-ENG-08 |

### 3.3 其他 AC 未满足

| 编号 | 缺口 | 说明 |
| --- | --- | --- |
| G-21 | AC-CONV-05 断线续传 | SSE 有 `Last-Event-ID` 续传实现，但 App 端 `sse_client.dart` 未做断线自动重连（`chat_controller` 收尾只回拉一次） |
| G-22 | AC-CONV-08 分页性能 | 1000 条消息、第 50 页 <300ms 未压测 |
| G-23 | AC-MEM-12 记忆过期 | `expires_at` 有列，但**无定时任务扫描过期记忆**（全仓 `@Scheduled` 只有 `StaleTurnReaper.java:79` 与 `AccountDeletionSweeper.java:55`） |
| G-24 | AC-MODEL-02 能力开关 | `model_definition` 无「图片输入能力」列，视觉能力靠 `model_type=VISION` 粗判 |
| G-25 | AC-BILL-09 使用中心口径一致 | App 使用中心与后台聚合未做对账测试 |
| G-26 | NFR-PERF-02 200 并发 SSE | 只压过 16 并发（B1b） |
| G-27 | NFR-COMPAT-01 Android 8.0+ | 无真机/模拟器验证 |
| G-28 | NFR-A11Y-01 可访问性 | App 只修过按钮可访问名，无对比度审计 |
| G-33 | **AC-ADM-06 配置不可回滚** | 只有 `GET /admin/system-config/history`（查历史），**没有回滚端点**；AC 要求「修改配置 → 新版本 + 历史可查 + **可回滚**」 |
| G-34 | **AC-MM-01 图片分析结果不进上下文** | `ChatService` 里 `MediaAnalysis`/`media_analysis` **0 命中**；`POST /media/{id}/analyze` 的结果落在 `media_analysis` 表（库中已有 19 行），但对话时**从不读取**。带图对话是把原图 base64 发给模型（D-120），不是把分析文本注入上下文——AC 原文要求「分析结果全部进入上下文」 |
| G-35 | **NFR-COST-01 无月度成本报表** | `model_usage` 有 `estimated_cost`，后台有 `GET /admin/model-usage` 聚合，但**无按月的成本报表端点/页面**；AC 要求「支持月度成本报表」 |
| G-36 | **AC-BILL-10 订阅权益只落实一半** | 已生效：`agent_limit`（`AgentService.java:380-382`）、`knowledge_doc_limit` + `storage_quota_bytes`（`KnowledgeDocumentService.java:426-427`）。**未生效：记忆上限**——`subscription_plan` 表**没有 `memory_limit` 列**（列只有 `agent_limit/knowledge_doc_limit/storage_quota_bytes/monthly_token_quota`），`MemoryService.create`（:153）无任何数量校验。AC 原文写的是「**记忆上限**/存储上限实际生效」 |
| G-37 | **FR-SYNC-02/04 增量同步 App 未用** | `conversation_repository.dart:68,76` 有 `afterSeq` 参数，但**全 App 无调用点**（`grep afterSeq` 仅这两行）；断线后不补拉缺失区间，只靠重进会话全量拉 |
| G-38 | **E2E 只在接口层验证过，产品层未验证** | `docs/07-testing/E2E_RESULTS.md` 的 1058 条断言全部来自 `smoke_*.sh`（curl），**没有任何一条经过 App 或后台 Web**。见 §4.0。上线前必须在真 UI 上重跑 E2E-01/02/03/07/12 |

### 3.4 App 内交互能力缺失（P-32/P-33 相关）

| 编号 | 缺口 | 证据 |
| --- | --- | --- |
| G-29 | **语音输入（ASR）未接入** | `media_repository.dart` 只有 `presign/complete/upload/get/delete`，**无 `transcribe`**；`chat_tab.dart` 无麦克风按钮（`grep "Icons.mic"` 0 命中）。后端 `POST /media/{id}/transcribe` 存在但无供应商（已登记 TBD-02） |
| G-30 | **朗读（TTS）未接入** | 同上，无 `speech` 调用；`speech_page.dart` 只是"未接入"说明页 |
| G-31 | **图片分析（analyze）未接入** | `media_repository.dart` 无 `analyze` 方法；带图对话走 `imageUrls`（D-120 已修），但独立"分析这张图"能力 App 端不可用 |

> 说明：G-29/30 的根因是**上游无 ASR/TTS 供应商**（外部依赖），代码侧可先补入口并在无供应商时给明确提示；G-31 后端已实现，仅 App 未接。

---

## 4. 已确认无缺口的部分（避免重复排查）

### 4.0 一个必须先说清的口径：阶段 7 的「E2E 全绿」是**接口级**，不是**产品级**

`docs/07-testing/E2E_RESULTS.md` 记录 E2E-01~E2E-13 **全部 PASS、1058 条断言 0 失败**，这是真实的，但它跑的是 `smoke_*.sh`（curl 直打 HTTP），**不经过 App 与后台 Web**。所以会出现这种看起来矛盾、其实两边都对的情况：

| E2E 项 | 文档结论 | 真实产品状态 |
| --- | --- | --- |
| E2E-01 注册→登录→**创建 Agent**→首页 | PASS（`smoke_agent.sh` 直调 `POST /agents`） | **App 里点不出来**（G-02） |
| E2E-02 三种创建方式→人格→生成→预览 | PASS（接口全通） | App 无创建入口，预览页在向导内不可达 |
| E2E-07 上传→…→检索→**来源** | PASS（检索接口返回命中） | **聊天不会用知识库**（G-03），也没有来源卡 |
| E2E-12 多设备同步与**断线恢复** | PASS（refresh/会话语义） | App 不补拉缺失区间（G-37），断线即断流 |

**结论：接口覆盖率不能替代产品可用性。** 上线验收必须在 App 与后台 Web 上重跑一遍 E2E-01/02/03/07/12，脚本绿了不算。

### 4.1 无缺口清单

- **API 端点**：契约 171 个全部有实现（唯一差异是 `DELETE /admin/users/{id}/devices/{deviceId}` 路径变量名与契约 `{did}` 不同，语义一致）；实现侧多出 2 个（同上 + `POST /payments/notify/{channel}` 兜底返回 404）。
- **后台页面**：39 个中 36 个有对应视图；A-22/A-23 并入 `UserDetailView`，A-72/A-92 复用 `CleanupTasksView`（均为合理合并）。
- **记忆检索日志**：`MemoryService.logRetrieval`（`MemoryService.java:687-700`）真实写入 `memory_retrieval_log`，含命中数、Top 分数、延迟（AC-MEM-13 满足）。
- **熔断**：`diewei-gateway/.../impl/DefaultModelGateway.java` 有实现（AC-MODEL-04 有基础）。
- **HTTPS**：`docker/nginx/conf.d/*.conf` 有 `listen 80 → 301 https`、TLSv1.2/1.3、证书挂载（AC-SEC-08 配置层满足，证书为自签）。
- **备份恢复**：阶段 8 已演练 18/0（AC-SEC-09 满足）。
- **邮箱/密码/Key 脱敏与审计**：AC-AUTH-08、AC-ADM-05、AC-MODEL-05/06 在既有冒烟中有断言。
- **越权隔离**：AC-AUTH-12/13、AC-SEC-01 有专项冒烟。

---

## 5. 建议的上线前最小清单（按投入产出排序）

| 序 | 事项 | 阻塞级别 | 估时 |
| --- | --- | --- | --- |
| 1 | G-01 邮箱验证页（App） | 阻断 | 0.5 天 |
| 2 | G-02 Agent 创建流程（P-20~P-26） | 阻断 | 3~4 天 |
| 3 | G-03 知识注入对话 + 来源卡 | 阻断（核心卖点） | 2 天 |
| 4 | G-04 + G-05 预算裁剪 + 会话摘要 | 阻断（长对话必炸） | 2 天 |
| 5 | G-32 平台模型密钥通道（迁移 + 后台写入 + 路由注入） | 阻断（换真 Provider 就全 401） | 1.5 天 |
| 6 | G-12/13 指标埋点 + JSON 日志 | 高（线上排障） | 1 天 |
| 7 | G-14 CI（跑 test + analyze + build + ArchUnit） | 高 | 0.5 天 |
| 8 | G-08 协议与隐私页 | 高（合规/上架） | 需法务文本 |
| 9 | G-18 APK（需装 Android SDK） | 高（真机可用） | 0.5 天 |
| 10 | G-15/16/17 覆盖率 + 依赖扫描 + 前端测试 | 中 | 1 天 |
| 11 | G-38 在 App/后台真 UI 上重跑 E2E-01/02/03/07/12 | 高（否则前面全白做） | 1 天 |
| 12 | 其余（P-41/P-53/P-71/72/P-92/P-95、A-30/31/62） | 低 | 按产品优先级 |
