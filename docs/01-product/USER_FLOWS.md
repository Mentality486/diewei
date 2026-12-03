# DIEWEI 用户流程设计

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-UF-001 |
| 版本 | v1.0 |
| 状态 | 阶段 1 交付物 · 待用户审核 |
| 上游 | [PRD.md](PRD.md) §6 流程索引 |
| 说明 | 本文件描述**用户可感知的流程**；系统内部时序（模块调用细节）在阶段 2 `docs/02-architecture/` 展开。Mermaid 图可直接在支持 Mermaid 的 Markdown 渲染器中查看。 |

---

## 1. 流程总览

```mermaid
flowchart LR
    A[F-01 注册登录] --> B[F-02 创建 Agent]
    B --> C[F-03 流式对话]
    C --> D[F-04 记忆提取与确认]
    C --> E[F-06 模型切换]
    C --> F[F-08 知识库问答]
    C --> G[F-09/F-10 多模态]
    D --> H[F-05 记忆纠正与冲突]
    E --> I[F-07 BYOK]
    C --> J[F-11 额度耗尽]
    K[F-12 后台排障] --> J
    L[F-13 数据删除] --> D
```

| 编号 | 流程 | 主角色 |
| --- | --- | --- |
| F-01 | 注册、登录与租户初始化 | 新用户 |
| F-02 | Agent 引导式创建 | 新用户 |
| F-03 | 文本消息流式对话 | 用户 |
| F-04 | 记忆提取与确认 | 用户 |
| F-05 | 记忆纠正与冲突裁决 | 用户 |
| F-06 | 模型切换与上下文重建 | 用户 |
| F-07 | BYOK 添加与验证 | 用户 |
| F-08 | 知识库上传到检索问答 | 用户 |
| F-09 | 图片问答 | 用户 |
| F-10 | 语音问答（ASR + TTS） | 用户 |
| F-11 | 额度耗尽与 BYOK 引导 | 用户 |
| F-12 | 管理员排障与额度调整 | 管理员 |
| F-13 | 三种粒度的数据删除 | 用户 / 管理员 |

---

## 2. F-01 注册、登录与租户初始化

目标：新用户 5 分钟内拿到"可聊天的 Agent"，且服务端完成租户、配置、额度账户初始化。

```mermaid
flowchart TD
    A[启动页] --> B{已登录?}
    B -- 是 --> H[首页]
    B -- 否 --> C[欢迎页]
    C --> D[注册页: 邮箱 + 密码]
    D --> E{校验通过?}
    E -- 否 --> D
    E -- 是 --> F[服务端事务:<br/>创建 user + PERSONAL tenant<br/>+ user_profile/user_setting 默认值<br/>+ free quota_account]
    F --> G[签发 access/refresh token<br/>注册设备]
    G --> I{已有 Agent?}
    I -- 否 --> J[F-02 创建引导]
    I -- 是 --> H
    J --> H
```

用户可见状态：

| 状态 | 表现 |
| --- | --- |
| Loading | 按钮转圈、禁用重复提交（幂等键） |
| Error | 邮箱已存在 / 密码太弱 / 验证码错误，字段级红字 |
| Success | 直接进入引导，不需要"登录成功"的空页面 |

关键约束：

1. `tenant_id` 由服务端生成并写入 token，前端不得提交。
2. 注册成功即发放免费额度（`quota_account` + 首笔 `quota_transaction` 赠送流水），可对账。
3. 邮箱未验证时：允许登录，但平台模型调用被拦截并提示"去验证邮箱"（FR-AUTH-02）。
4. 找回密码重置后，该用户全部 refresh token 失效（FR-AUTH-05）。

---

## 3. F-02 Agent 引导式创建

目标：把"不懂 Prompt 的普通用户"变成"有一个像样人格的 Agent"。

```mermaid
flowchart TD
    A[选择创建方式] --> B[引导式]
    A --> C[自由 Prompt]
    A --> D[模板库]
    B --> B1[分步问答:<br/>名字/性别/年龄/外貌/性格<br/>爱好/背景/表达风格/行为规则/欢迎语]
    C --> C1[一段描述] --> C2[模型结构化为 persona 草稿]
    D --> D1[选模板] --> D2[预填 persona 草稿并进入编辑]
    B1 --> E[人格编辑页]
    C2 --> E
    D2 --> E
    E --> F[Agent 预览: 自我介绍 + 欢迎语]
    F --> G{用户确认?}
    G -- 修改 --> E
    G -- 放弃 --> A
    G -- 确认 --> H[落库: agent + agent_persona v1<br/>+ agent_growth_profile 初始档案<br/>+ agent_setting 默认]
    H --> I[创建完成 → 首页/首条对话]
```

约束：

1. 草稿态与正式 Agent 分离，草稿可丢弃不产生残留。
2. `agent_persona` v1 的 `change_source = USER`（引导式/自由）或 `TEMPLATE`（模板）。
3. 预览是"用该人格生成的一句自我介绍"，不是静态文案，因此需要一次模型调用；额度不足时降级为模板文案并提示（不阻断创建）。
4. V1 硬限 1 个活跃 Agent；已有时再点创建 → 引导到"归档现有 Agent 或了解多 Agent 规划"（C8）。

---

## 4. F-03 文本消息流式对话

目标：消息永不丢、永不重复、可中断、可续传。

```mermaid
sequenceDiagram
    autonumber
    participant U as App
    participant A as Server(API)
    participant Q as Queue
    participant G as Model Gateway
    participant DB as PostgreSQL

    U->>A: POST /conversations/{id}/messages<br/>(client_msg_id, idempotency_key, text)
    A->>DB: 幂等键查重 → 无则写入 message(PENDING)
    A-->>U: 202 {message_id, seq}
    U->>A: GET /messages/stream?after_seq=N (SSE)
    A->>DB: 读取上下文所需的记忆/摘要/最近消息
    A->>G: 流式请求（Context Builder 组装）
    loop 每个增量
        G-->>A: delta
        A->>DB: 追加 message_part（可批量）
        A-->>U: event: delta
    end
    G-->>A: done + usage
    A->>DB: 更新 message(COMPLETED), model_usage, quota 结算
    A-->>U: event: done {message_id, usage}
    A->>Q: 入队 摘要任务 + 记忆提取任务（异步）
```

异常分支：

```mermaid
flowchart TD
    X[生成中异常] --> Y{类型}
    Y -- 上游超时/5xx --> Z[重试≤2 次] --> Z1{成功?}
    Z1 -- 否 --> F1[message=FAILED, 错误码可读]
    Z1 -- 是 --> OK[COMPLETED]
    Y -- 用户取消 --> C1[中止上游, 落库已生成部分<br/>message=CANCELLED]
    Y -- 客户端断线 --> D1[服务端继续生成并落库]
    D1 --> D2[客户端重连: since_seq 补齐]
    Y -- 额度不足 --> Q1[拒绝调用, 返回 QUOTA_EXHAUSTED<br/>引导 F-11]
```

用户可见状态：

| 状态 | 表现 |
| --- | --- |
| PENDING | 气泡右侧"排队中"灰点 |
| STREAMING | 逐字出现 + "停止"按钮 |
| COMPLETED | 完整文本 + 语音播放按钮（若 TTS 完成）+ Token 提示（可关） |
| FAILED | 红色感叹号 + "重试"（幂等，不重复扣额度） |
| CANCELLED | 显示已生成部分 + "继续" |
| Cursor 断线 | 顶部细条"正在重连…"，恢复后无跳变 |

---

## 5. F-04 记忆提取与确认

目标：把一句闲聊变成可治理的结构化记忆，同时不打扰用户。

```mermaid
flowchart TD
    A[消息 COMPLETED] --> B[异步: 记忆提取]
    B --> C{提取到候选记忆?}
    C -- 否 --> Z[结束, 只记录 retrieval/job 日志]
    C -- 是 --> D[分类:<br/>基本资料/偏好/重要事实/关键事件/关系记忆]
    D --> E[去重: 向量 + 槽位比对]
    E --> F[置信度打分]
    F --> G{冲突?}
    G -- 是 --> H[标记 CONFLICTED, 生成冲突记录<br/>提示用户在记忆中心裁决]
    G -- 否 --> I{类别 + 置信度}
    I -- 偏好/资料 且 ≥0.75 --> J[自动 CONFIRMED, 立即可注入]
    I -- 重要事实 --> K[PENDING_CONFIRMATION]
    K --> L[App 记忆中心"待确认"角标 + 会话内轻提示]
    L --> M{用户动作}
    M -- 确认 --> N[CONFIRMED]
    M -- 编辑后确认 --> N2[CONFIRMED + memory_version]
    M -- 忽略/删除 --> O[REJECTED / 删除]
    J --> P[后续对话 Context Builder 检索注入]
    N --> P
```

规则映射：FR-MEM-02/03/04/08/09。硬约束：**待确认记忆不进入 Prompt**（FR-MEM-04），否则"确认"形同虚设。

用户可见状态：

| 状态 | 表现 |
| --- | --- |
| 自动记住 | 无打扰；记忆中心可查，详情显示来源消息 |
| 待确认 | 会话内一条轻量卡片"要不要记住：你有一只叫豆豆的猫？" + 记忆中心角标 |
| 冲突 | 记忆中心"需要你决定"分组，二选一或都保留 |
| 提取失败 | 完全静默（不打扰），后台任务日志可见并可重试 |

---

## 6. F-05 记忆纠正与冲突裁决

```mermaid
flowchart TD
    A[用户: 我不是程序员, 我是设计师] --> B[提取为纠正意图]
    B --> C[定位同槽位旧记忆<br/>occupation=程序员]
    C --> D[旧记忆 → SUPERSEDED<br/>新记忆 → CONFIRMED, confidence=1.0<br/>source=当前消息]
    D --> E[写 memory_version + 冲突记录关闭]
    E --> F[下一轮上下文只注入新值]
    F --> G[Agent 回复中使用新身份]
```

约束：用户显式纠正的优先级高于任何自动推断；被 `locked` 的旧记忆收到纠正时，转为"待用户解锁并替换"的建议，不静默覆盖（C14）。

---

## 7. F-06 模型切换与上下文重建

```mermaid
sequenceDiagram
    autonumber
    participant U as App
    participant A as Server
    participant DB as DB
    participant G as Model Gateway

    U->>A: GET /models (平台模型 + 我的 BYOK 模型)
    U->>A: PUT /agents/{id}/model-config {model_id}
    A->>DB: 校验: 模型启用? 能力满足当前会话需求? 用户有权限?
    A->>DB: 写 agent_model_config, 记录切换审计
    Note over A: 不迁移任何供应商侧会话状态<br/>上下文每次由 Context Builder 重建
    U->>A: 下一条消息
    A->>DB: 读取 persona 最新版本 + 记忆 + 摘要 + 最近消息
    A->>A: 按新模型 Context Window 重新分配预算
    A->>G: 调用新模型
    G-->>U: 流式回复
```

验收关注点：切换前后同一问题的回答中，人格称呼、已确认记忆、最近上下文保持连续（US-MODEL-02）。

---

## 8. F-07 BYOK 添加与验证

```mermaid
flowchart TD
    A[模型中心 → 添加 Key] --> B[选 Provider 或自定义<br/>Base URL + Model ID]
    B --> C[输入 Key]
    C --> D[前端立即脱敏显示]
    D --> E[服务端 AES-GCM 加密存库]
    E --> F[测试连接: 最小请求]
    F --> G{结果}
    G -- 成功 --> H[Key 状态 ACTIVE, 可用于模型切换]
    G -- 无效/欠费/网络/不支持 --> I[状态 INVALID + 可读原因, 不入上下文]
    H --> J[使用中: 计量 Token, 不扣平台模型额度]
    J --> K[删除 Key]
    K --> L[依赖它的 agent_model_config 置为不可用<br/>提示用户切换模型]
```

安全红线：明文 Key 不回传、不落日志、不进审计详情（审计只记 `key_id` 与动作）。

---

## 9. F-08 知识库上传到检索问答

```mermaid
flowchart TD
    A[知识库列表] --> B[选空间: 个人库 / Agent 专属库]
    B --> C[上传文件 PDF/DOCX/TXT/MD]
    C --> D{格式/大小/配额校验}
    D -- 否 --> E[前置拒绝 + 原因]
    D -- 是 --> F[存对象存储 + 建 knowledge_document PENDING]
    F --> G[异步: 解析 → 文本提取]
    G --> H{解析成功?}
    H -- 否 --> I[FAILED + 可读原因 + 重试]
    H -- 是 --> J[切片 chunk + 定位页码/段落]
    J --> K[Embedding → knowledge_embedding]
    K --> L[READY]
    L --> M[用户提问]
    M --> N[Context Builder: 向量检索 Top-K + 阈值]
    N --> O[注入知识片段 → 模型生成]
    O --> P[回复带来源卡片: 文档名 + 页码 + 片段]
```

用户可见状态：`PENDING → PARSING → EMBEDDING → READY / FAILED(可重试)`，列表页逐个显示进度。

---

## 10. F-09 图片问答

```mermaid
flowchart TD
    A[聊天页 → 图片] --> B[选图/拍照, 支持多张]
    B --> C[格式+大小校验 + 上传进度]
    C --> D[media_asset 入库, 消息引用 media_id]
    D --> E{当前模型支持图片输入?}
    E -- 否 --> F[提示: 换支持视觉的模型]
    E -- 是 --> G[Vision 分析 → media_analysis]
    G --> H[Context Builder 注入图片分析结果]
    H --> I[模型回复]
```

媒体保留：原图短期（默认 30 天），分析结果长期（FR-MEDIA-07）。

---

## 11. F-10 语音问答（ASR + TTS）

```mermaid
sequenceDiagram
    autonumber
    participant U as App
    participant A as Server
    participant ASR as ASR Service
    participant M as Model
    participant TTS as TTS Service

    U->>U: 按住录音（时长上限校验）
    U->>A: 上传音频 → audio_processing_job
    A->>ASR: 转写
    ASR-->>A: 文本 → audio_transcript
    A-->>U: 把 ASR 文本回填到输入框/消息（用户可编辑后发送）
    U->>A: 发送文本 → 正常对话流程
    A-->>U: 文本流式回复（立即）
    A->>TTS: 异步合成语音（speech_generation）
    alt TTS 成功
        TTS-->>A: 音频 URL(签名)
        A-->>U: event: audio_ready → 自动播放
    else TTS 失败
        A-->>U: 文本照常可用 + "重试语音"按钮
    end
```

硬约束：TTS 失败不得影响文本回复（FR-MEDIA-05）；音频文件短期保留。

---

## 12. F-11 额度耗尽与 BYOK 引导

```mermaid
flowchart TD
    A[发送消息] --> B{额度模式}
    B -- 平台模型 --> C{额度足够?}
    C -- 是 --> D[预扣 → 调用 → 按实际结算]
    C -- 否 --> E[拒绝: QUOTA_EXHAUSTED]
    E --> F[提示: 绑定自己的 API Key 可继续<br/>你的 Agent/记忆/聊天都在]
    F --> G[跳转模型中心 → F-07]
    B -- BYOK --> H[仅计量平台资源<br/>不扣模型额度]
    H --> I[正常调用]
```

不可接受的行为：删除 Agent、清空记忆、隐藏历史、伪装成"网络错误"。

---

## 13. F-12 管理员排障与额度调整

```mermaid
flowchart TD
    A[管理员登录(独立认证域)] --> B[数据总览]
    B --> C{排障场景}
    C -- 用户投诉扣额度 --> D[用户详情 → 额度流水]
    D --> E[定位异常交易 → 补偿性调整]
    E --> F[填写原因(必填) → 提交]
    F --> G[写 quota_transaction + audit_log]
    C -- 任务失败 --> H[任务管理 → 失败列表 → 日志]
    H --> I[幂等重试 → 观察结果]
    C -- 模型异常 --> J[模型管理 → 失败记录 → 连接测试]
    J --> K[停用/切换默认模型 → 审计]
```

边界：全流程**不出现**用户聊天正文、记忆正文、文档正文；需要正文的场景在 V1 不提供（C7）。

---

## 14. F-13 三种粒度的数据删除

```mermaid
flowchart TD
    subgraph G1[粒度 1: 删除单条结构化记忆]
        A1[删除记忆] --> A2[记忆软删 → 向量删除 → 版本留存审计]
    end
    subgraph G2[粒度 2: 删除一段原始聊天历史]
        B1[删除消息/会话] --> B2[消息软删 → 关联摘要重算或删除<br/>→ 记忆保留来源快照 → 知识引用不受影响]
    end
    subgraph G3[粒度 3: 注销账号与全部数据]
        C1[提交注销] --> C2[7 天冷静期, 期间可撤销]
        C2 --> C3[到期: data_deletion_request → 异步任务]
        C3 --> C4[删: 用户/租户成员/Agent/persona/记忆+向量<br/>会话/消息/摘要/知识库+向量/媒体对象]
        C4 --> C5[保留: 审计与账务流水(脱敏, 法定留存)]
        C5 --> C6[标记备份过期: 按备份周期自然淘汰]
    end
```

删除完成判据（必须实测，不接受"接口返回 200"）：按 ID 查询返回 404、向量检索无命中、对象存储 GET 返回 404、相关异步任务全部成功。

---

## 15. 跨流程约束

| 约束 | 说明 |
| --- | --- |
| 认证 | 除注册/登录/找回密码/健康检查外，全部接口需 Bearer token |
| 租户 | 任何资源访问先校验 `tenant_id`，再校验归属，越权返回 404 |
| 幂等 | 写操作带 `Idempotency-Key`；同 key 24h 内返回首次结果 |
| 分页 | 列表一律游标分页（`cursor` + `limit`） |
| 错误 | 统一 `{code, message, requestId, details}`；前端按 code 而非文案分支 |
| 限流 | 登录、发消息、上传、导出分别限流，超限返回 429 + Retry-After |
