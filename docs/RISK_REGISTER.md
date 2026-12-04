# RISK_REGISTER — DIEWEI 风险索引

> 本文件是**索引与汇总**；明细（概率、影响、应对、负责人、触发信号）在 [`docs/01-product/RISK_REGISTER.md`](01-product/RISK_REGISTER.md)。
> 摘要与本次评审结论写在这里，方便每轮开工时 30 秒扫完。

---

## 一、Top 9 阻断级风险（P0）

| ID | 风险 | 若不处理会怎样 |
| --- | --- | --- |
| R-SCP-01 | 需求体量极大（127 FR / 55 App 页 / 39 后台页 / 126 AC） | 周期不可控、批次堆积、最后集中爆雷 |
| R-ARC-01 | 记忆质量做不出（提取/去重/冲突/注入相关性差） | 产品核心卖点失效，退化为普通聊天壳 |
| R-ARC-04 | 额度并发扣减出现负数或重复扣费 | 资金损失、对账不可信 |
| R-SEC-01 | 越权/越租户访问（IDOR） | 用户数据泄露，平台不可运营 |
| R-SEC-02 | BYOK 密钥泄露（日志/响应/前端） | 用户真实 API Key 被盗刷，最严重的信任崩塌 |
| R-SEC-03 | 管理员越界读取用户隐私 | 违背产品承诺，合规风险 |
| R-SEC-04 | Agent 被诱导执行命令/调用工具 | 主机被控，最严重安全事故 |
| R-DLV-01 | 11 批顺序交付，前批问题累积到集成测试爆发 | 集成期返工，交付延期 |
| R-DLV-04 | 假交付（空目录/静态页/Mock 冒充真实调用） | 验收失效，后期全部重做 |

## 二、当前最紧的三件事（阶段 6 第 6 批开工前）

1. **R-EXT-01 已关闭，但换来一条新的：`fallback_model_id` 存在而未使用（R-EXT-08）**。第 5 批把网关做完并真打了本机 3425（`http://127.0.0.1:3425`，OpenAI 兼容、无需鉴权、3 个模型），`smoke_chat.sh` 77/77 证明真实出字且 `usage.estimated=false`。但上游失败时**不切备用模型**——`model_provider` 与 `model_definition` 都有 `fallback_model_id` 列，代码里零引用。用户看到的是「对话失败」，而不是「已为你切到备用模型」。契约没要求这个，所以不算缺陷；但它是 R-EXT-02 只能算「部分缓解」的直接原因，且**它决定 `model_usage` 的记账主体**（备用模型的用量记给谁、记给用户还是平台）。第 6 批开工前需定夺：做不做、做在网关层还是 `ChatStreamService` 层。
2. **记忆抽取的触发时机与成本归属未定（R-ARC-09，新增）**：第 6 批的主体是记忆，而「何时抽」有三种做法——每轮对话后异步抽、会话结束时抽、定时批量抽。三者的差别不是性能，是**记账与体验**：每轮后抽会让一次对话产生 N 次 `MEMORY_EXTRACT` 调用（成本随轮数线性增长且用户看不见），会话结束时抽延迟高但成本可控，定时批量抽最省但记忆会「迟到」。这直接决定第 6 批的 `job` 表设计与 `model_usage` 的 `purpose` 记账口径，**定不下来就要返工**。
3. **R-ARC-04 额度并发仍未压测**：第 5 批实现了 `reserve → settle/release` 的完整配对（取消、重生成、reaper 三条路径都退预扣，冒烟实测 `reserved=0`），且 `QuotaService` 是乐观锁 + 3 次重试 + 触发器重算 `available_amount`。**但没有任何并发压测**——`smoke_chat.sh` 是串行的。乐观锁在真并发下表现为「大量 0 行更新 → 重试 → 仍失败 → 抛错」，而不是静默算错；这比错账好，但用户会看到偶发失败。第 7 批前应做一次 50 并发的压测，确认 `ck_quota_nonneg` 从未被触发。

> **已关闭 2 条**：①R-EXT-01「模型网关无实现」——`DefaultModelGateway` + `OpenAiCompatibleAdapter` 共 944 行，真实上游调用成功；②R-SEC-02「BYOK 密钥泄露」——加密落库、明文不出接口（`ApiKeyView` 无该字段）、审计只记 hint、`ProviderCredential.toString` 脱敏，三条断言钉住。
> **已缓解 1 条**：R-EXT-02「上游不可达无降级」——错误映射完整（401/403→1601、402→1602、429→1607、404→1604 不重试、超时→1603、其余→1606）+ 熔断（50%/10 次/20s 半开）+ 指数退避重试，**但无备用模型切换**，故只算部分。
> **本批已处理**：`contentFormat` 词表漂移（库 `TEXT/MARKDOWN` vs 契约 `MARKDOWN/PLAIN`，只有 MARKDOWN 相交）→ D-090 出口映射 `TEXT→PLAIN`；`user_api_key` 状态语义（库 `ACTIVE/INVALID/DISABLED` vs 契约 `UNVERIFIED/VERIFIED/INVALID`）→ D-088 映射，避免「没测过就显示绿色对勾」；注册赠送额度 500 与实际消耗（一条普通对话 197 token）不匹配 → D-089 改读套餐月额度。

## 三、按类别的分布

| 类别 | 数量 | 代表 |
| --- | --- | --- |
| 环境与工具链 | 4 | Flutter/pnpm/psql 缺失、无 macOS |
| 产品范围与需求 | 4 | 体量过大、范围蔓延、单 Agent 限制、价格未定 |
| 技术架构 | 10 | 记忆质量、上下文裁剪、流式状态机、并发扣费、pgvector 性能、异步任务、媒体误删、Agent 限额并发（R-ARC-08）、**记忆抽取触发时机（R-ARC-09）**、**备用模型切换缺位（R-EXT-08）** |
| 第三方依赖 | 6 | Provider 差异、ASR/TTS 未定、支付未接、推送无凭据、邮件未接、**对象存储镜像下架（R-EXT-07）** |
| 安全与合规 | 8 | IDOR、密钥泄露、管理员越权、工具执行、删除不彻底、上传滥用、境内合规、**令牌重放与限流缺位（R-SEC-05）** |
| 工程与交付 | 6 | 批次累积、文档漂移、串行进度、假交付、DDL 不一致、**生成器单点与契约措辞漂移（R-BLD-03）** |
| 产品体验 | 3 | 记忆被监视感、待确认阈值、额度耗尽文案 |

**合计 40 条风险**（P0 = 9，P1 = 21，P2 = 10 左右，明细表为准）。

## 四、复审节奏

| 时点 | 动作 |
| --- | --- |
| 每轮开工 | 扫一遍第二节"最紧的三件事" |
| 每阶段结束 | 全表复审，关闭已消除项，新增本阶段暴露项 |
| 出现触发信号 | 立即按明细表"应对"列处置，并记入 `DECISION_LOG` |

## 五、复审记录

| 阶段 | 结论 |
| --- | --- |
| 阶段 1 | 建立索引；35 条风险入库，9 条 P0 均有应对措施与负责人 |
| 阶段 4 | 无新增 P0。**已缓解 2 条**：①「文档漂移」→ D-042 单一事实源 + `--check` 机械判定，CI 可拦；②「错误码体系失控」→ D-043 双向校验 + 跨文档核对（实测名字不匹配 0 处）。**仍高 1 条**：SSE 在弱网真机的断线续传行为未经验证，阶段 7 必须专测。**新增 1 条 P2**：`tools/api/` 生成器成为单点，若源数据结构腐化则四份产物同时失真——缓解手段是 `--check` 与每次生成后的双工具 lint，非阻断 |
| 阶段 6 第 1 批 | **关闭 2 条**：①「`app_user`/`PENDING`/`1105` 三方互斥」（R-DB-01）→ D-056 用独立 `email_verified` 列定夺，V7 迁移 + 登录判定 + 冒烟三方对齐；②「DDL 不一致」的部分表现 → `V7` 只增不改 + `DATA_DICTIONARY` 从 `pg_catalog` 重导（64 表/867 字段/310 约束/138 索引全部有实测出处）。**已缓解 1 条**：R-EXT-05「邮件通道未接入」→ D-057 `mail_send_log` 让发送与跳过都可审计，风险从「不可观测」降为「可观测未解决」。**仍高 2 条**：①R-SEC-05 限流未实现（`RateLimitFilter` 是空占位），认证端点当前无语义限流；②R-ARC-04 额度并发只在注册赠送路径真跑过。**新增 2 条 P2**：①`PatchField.Deserializer` 依赖 Jackson 的 `getAbsentValue` 钩子（版本升级需回归 PATCH 三态，已有单测兜底）；②`AuthService` 单类 727 行，含 12 个公开方法与 10 个私有方法，后续把消息/媒体批的鉴权请求也塞进来会失控——缓解是每批结束复核行数 |
| 阶段 6 第 1 批（缺陷复盘） | 冒烟首轮 `PASS=4 FAIL=32` 暴露 3 个**只有真跑 PG 才会出现**的缺陷，均已修并回填本表：①Lombok `getEmailVerified()` 与手写 `isEmailVerified()` 造成 MyBatis `Illegal overloaded getter method`——实体**全部映射**失效；②`audit_log.detail` 与 `user_setting.extra` 是 jsonb，绑 `String` 报 `column is of type jsonb but expression is of type character varying`；③`PatchField` 只重写 `getNullValue` 导致「不传」被当成「清空」。**教训：编译通过 + 单测通过 ≠ 可跑，涉及 ORM 映射与字段类型的地方必须真打一次库。** |
| 阶段 6 第 2 批 | **关闭 2 条**：①R-SEC-05「限流缺位」→ D-064 从契约源数据生成策略表 + Lua 令牌桶，19 条策略全部生效，冒烟第 6 次请求实测 `429 + 1005 + Retry-After: 720s`；②R-SEC-05 的「会话来源不可追溯」→ D-065 V8 两列 + 端到端接通，会话列表实测返回真实 IP 与 UA。**已缓解 1 条**：R-BLD-03「生成器单点」→ 新增的 `gen_rate_policies.py` 也带 `--check`，且 `RATE_LIMITS` 与展示串在 import 期逐字自检，漂移在启动前就失败。**新增 1 条 P2**：`X-Forwarded-For` 误配为 `trust-forwarded-for=true` 会让 IP 维度策略失效——已默认 false 并在 javadoc/D-064 写明前提，缓解是可观测（`RateLimitFilter` 拒绝日志里带主体）。**仍高 2 条**：R-ARC-04（额度并发只在注册路径跑过）、R-EXT-01（模型网关无实现，第 3 批会撞上）。 |
| 阶段 6 第 2 批（缺陷复盘） | 冒烟从 36→48 条后暴露 4 个缺陷：①`audit_log.request_id` **39/39 全为 NULL**，违反 `AGENTS.md §6.5`；②`inet` 列绑 `String` 报 `column "ip_address" is of type inet but expression is of type character varying`，且 `AuditLog` 原注释「写字符串即可由 PG 隐式转换」**本身就是错的**；③迁移没跑——jar 打于 09:51、V8 建于 09:58，测的是上一版 schema；④限流计数跨运行累积导致第二轮必败。**教训：①`jsonb` 与 `inet` 是同一类问题的两个受害者，凡非文本列都要显式 TypeHandler；②改完迁移必须重新打包再冒烟。** |
| 阶段 6 演示拉通（非新批次） | 用户问「能跑起来演示吗」，真跑了端到端并修掉 2 个**只在 Web 端出现**的缺陷：①CanvasKit 不读系统字体、缺字形时联网抓 `fonts.gstatic.com`（实测不可达）→ 零星汉字变方框，D-066 随包发布 1.0MB 子集字体解决；②Web 产物默认后端地址是 Android 模拟器的 `10.0.2.2`，浏览器里不存在 → 请求压根没发出、服务端无日志，D-067 改为按页面推导。**已缓解 1 条**：R-EXT-06「Web 端渲染/字体/地址推导缺乏验证手段」→ 现有一套 CDP 驱动脚本可随时截图取证。**新增 1 条 P2**：Docker Desktop 的端口转发可能失效（容器 `healthy` 但宿主端口 SSL 协商即被断开，后端报 `EOFException` 而非「连接被拒绝」），非代码问题、无法从仓库内根治，只能登记现象与 `--force-recreate` 的处置方式——影响面是所有本地演示与阶段 7 E2E。**教训：编译通过 + 单测通过 + 接口 200 ≠ 用户能看见，前端产物必须真用浏览器走一遍。** |
| 阶段 6 第 3 批 | **已缓解 1 条**：R-EXT-01「模型网关无实现」对第 3 批的阻塞 → D-070 明确把 `POST /personas/generate` 推迟到第 6 批，理由是其错误码 `1603`/`1606` 是上游失败、无上游时无法真实产生，硬做只能是编造（禁令 3 + 禁令 10）。**新增 1 条 P1**：`agent_limit` 并发可突破——契约声称的「ACTIVE 唯一部分索引」在 DDL 中不存在，先查后插在并发下失效；V1 限额 1 时表现为限额失效，开放多 Agent 前必须定夺（补 V9 部分唯一索引或应用层加锁）。**新增 1 条 P2**：`ApiResponse.fail` 长期只有两参版，导致 `BizException.payload` 被静默丢弃（1103 `lockedUntil`、1201 `current/limit`、1204 expected/actual 全部不生效）——D-073 已修，教训是「断言只验 code 不验 data 等于没验结构化契约」。**仍高 2 条**：R-ARC-04（额度并发）、R-EXT-01（网关，第 5 批会撞）。 |
| 阶段 6 第 3 批（缺陷复盘） | 冒烟首轮 `PASS=39 FAIL=23` + 单测首轮 1 红，共暴露 4 个缺陷，均已修并回填：①人格版本表把**旧值的版本号**写进快照，与创建时的 v1 撞 `ux_persona_version_no`——版本表的语义是「vN 长什么样」而非「vN 被谁改成了什么」；②`[1,2,3]` 被 Jackson 宽容转型读成 `["1","2","3"]` 并存回人格列（会注入 System Prompt）——容错的正确定义是「跳过不认识的，而不是猜它想表达什么」；③归档不改 `deleted_at`，归档的默认 Agent 仍占用 `ux_agent_user_default`，新建默认时 500；④`buildWithStatus` 调两参 `fail`，`payload` 丢弃。**教训：部分唯一索引的 `WHERE` 条件要看全，别只看 `status`。** |
| 阶段 6 第 4 批 | **无新增风险条目**（本批是纯增量读接口 + 一次 upsert，未引入新外部依赖、未改 DDL、未触碰上游）。**已消解 2 处契约漂移**：①`ModelType` 契约 `IMAGE` vs 库 `VISION` → D-074 两个都收、原样透传、不臆造映射，代价是两种过滤返回相同空列表（登记为遗留 G3）；②能力名库上大写 vs 契约小写 → D-075 出口统一小写，否则客户端 `caps.includes('vision')` 永远 false 且服务端日志无异常。**已预防 1 条资金口径问题**：`ModelSwitchRequest` 只有 4 个字段，若沿用实体整体 update 会静默清空 `maxOutputTokens`/`fallbackModelId` → D-076 的 `DO UPDATE` 只写请求字段。**仍高 3 条**：R-EXT-01（网关，第 5 批必撞且已升级为「最紧」第 1 条）、R-ARC-04（额度并发）、R-ARC-08（`agent_limit` 并发，本批未恶化）。**另在 R-SEC-02 上新增一个待确认点**：`UserApiKey.getEncryptedKey()` 现已存在但无调用方，第 5 批接入解密链路时必须确认它不出现在响应/日志。 |
| 阶段 6 第 4 批（缺陷复盘） | `smoke_model.sh` 首轮 `PASS=51 FAIL=6`、单测首轮 1 红，共暴露 4 个问题，**全部在测试自身而非产品代码**：①`psql -t -A -c "... RETURNING id"` 除返回值还会打印命令标签 `INSERT 0 1`，`$( )` 吃两行导致后续 SQL 全语法错，且被 `2>/dev/null` 吞掉——表现是「断言通过」而不是「断言失败」；②`default-property-inclusion: non_null` 下 null 字段不出现在 JSON 里，`d["data"]["x"]` 抛 `KeyError` 被吞成空行，「字段不存在」与「字段为空」在断言里长得一样；③`temperature` 按字符串比 0.30 vs 0.3 永远假；④单测里 lambda 调 `throws Exception` 的方法编译期才发现。**教训：`2>/dev/null` 会把「断言写错」变成「断言通过」——凡是吞掉 stderr 的脚本，必须先证明它在「该失败时」会失败。按字符串比数值则是在测序列化位数，而位数是实现细节，不该被断言钉住。** |
| 阶段 6 第 5 批 | **关闭 2 条、缓解 1 条、新增 2 条**。**关闭**：①R-EXT-01「模型网关无实现」——`DefaultModelGateway` 249 + `OpenAiCompatibleAdapter` 695（模块 342 → 1686 行），真实打 3425 出字，`usage.estimated=false`；②R-SEC-02「BYOK 密钥泄露」——AES-256-GCM 加密落库、`ApiKeyView` 无 `encryptedKey` 字段、审计只记 hint、`ProviderCredential.toString` 脱敏。**缓解**：R-EXT-02「上游不可达无降级」→ 六类错误码映射 + 熔断 + 指数退避，**但无备用模型切换**故只算部分。**新增**：①R-EXT-08「`fallback_model_id` 存在而未使用」——决定 `model_usage` 记账主体，需用户定夺；②R-ARC-09「记忆抽取触发时机未定」——直接决定第 6 批 `job` 表设计。**仍高 1 条**：R-ARC-04 额度并发（`reserve/settle/release` 三条路径都实现了，但只有串行冒烟，无并发压测）。**另清理 3 处契约漂移**：`contentFormat`（D-090）、`user_api_key` 状态语义（D-088）、注册赠送额度（D-089）。 |
| 阶段 6 第 5 批（缺陷复盘） | 单测 59 个新增过程中抓出 **3 个真缺陷**（不是测试错）：①**SSE usage 静默丢失**——`parseSseFrame` 收到 `finish_reason` 立即收尾，而官方 OpenAI 的 `stream_options.include_usage` 把 usage 放在 finish 之后的**独立尾帧**（`choices: []`）；本机 3425 恰好塞在终止帧里，所以只有单测造官方格式帧才能暴露，失败用例原文 `usageOnlyFrameIsAttachedToTerminalChunk:152 终止帧必须带 usage ==> expected: not <null>`。**若漏到生产，表现是「计费比实际少一点」——一个没人会主动去查的现象。**②反射辅助方法 `catch (ReflectiveOperationException)` 把 `BizException` 包装成 `IllegalStateException`，导致「游标非法应 1001」「缺幂等键应 1013」永远断言不到真实错误码——须先 `catch (InvocationTargetException)` 再 `cause instanceof RuntimeException re → throw re`。③`contentFormat` 直接透传库值。**冒烟脚本自身另有 3 处假断言**：漏 `-X POST` 致 405→1001（**看到 1001 先确认 HTTP 方法**）、regenerate 契约无 `stream` 字段故必须消费返回票据否则助手永远 PENDING、重复取消按契约是幂等 `code=0` 而非 1303。**工程坑 3 个**：服务运行中 `mvn clean package` 会让 fat jar 懒加载类抛 `ClassNotFoundException` 且 curl 拿 `HTTP=000`（`/proc/PID/fd` 指向 `...jar.original (deleted)`）；改未提交迁移的注释触发 `Migration checksum mismatch for migration version 9`；决策编号第三次冲突（D-080~D-084 已被占用，顺延 D-085~D-089）。**教训：①「测试通过」和「断言指向真实原因」是两件事，反射包装异常会让断言永远为真；②同一份 SSE 协议有两种合法帧序，只按眼前这一种写解析器等于给未来埋雷；③先登记决策编号再写代码注释，否则编号冲突会污染迁移文件的 checksum。** |
