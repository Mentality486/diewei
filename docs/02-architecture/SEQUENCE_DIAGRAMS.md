# DIEWEI 关键流程时序设计

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-ARCH-003 |
| 版本 | v1.0 |
| 状态 | 阶段 2 交付物 · 待用户审核 |
| 上游 | [USER_FLOWS.md](../01-product/USER_FLOWS.md)（F-01~F-13）、[ARCHITECTURE.md](ARCHITECTURE.md)、[MODULE_DESIGN.md](MODULE_DESIGN.md) |
| 说明 | 本文件是**实现级**时序：精确到类与表。产品级流程见阶段 1 文档。 |

---

## 0. 参与者缩写

| 缩写 | 含义 |
| --- | --- |
| `APP` | Flutter App |
| `WEB` | Vue 管理后台 |
| `NGX` | Nginx |
| `API` | `diewei-api`（Controller + ApplicationService） |
| `CB` | `ContextBuilder` |
| `GW` | `ModelGateway` |
| `WK` | `diewei-worker` |
| `PG` | PostgreSQL |
| `RD` | Redis |
| `S3` | MinIO |
| `LLM` | 外部模型 Provider |

---

## 1. F-01 注册、登录与租户初始化

### 1.1 注册

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant PG
    participant RD

    APP->>API: POST /api/v1/auth/register {email, password, displayName}
    API->>API: @Valid 校验（email 格式、密码 ≥10 位含字母数字）
    API->>PG: SELECT 1 FROM "user" WHERE email = ? （唯一索引）
    alt 邮箱已存在
        API-->>APP: 1006 CONFLICT "邮箱已注册"
    end
    API->>API: Argon2id 哈希密码
    rect rgb(240,248,255)
    note over API,PG: 单事务
    API->>PG: INSERT tenant (type='PERSONAL', name=?, status='ACTIVE')
    API->>PG: INSERT tenant_member (tenant_id, user_id, role='OWNER')
    API->>PG: INSERT "user" (tenant_id, email, password_hash, status='ACTIVE')
    API->>PG: INSERT user_profile (nickname, timezone='Asia/Shanghai', locale='zh-CN')
    API->>PG: INSERT user_setting (默认语音/通知/隐私开关)
    API->>PG: INSERT quota_account (tenant_id, type='MODEL', balance=赠送额度)
    API->>PG: INSERT quota_transaction (type='GRANT', amount=?, idem_key='signup:'+userId)
    end
    API->>RD: SET signup:rate:{ip} 计数（10/小时）
    API-->>APP: 200 {userId, tenantId, needEmailVerify:true}
```

**要点**

- 租户、成员、用户、资料、设置、额度账户 **必须同一事务**，否则出现"有用户无租户"的脏数据。
- 赠送额度写 `quota_transaction`（幂等键 `signup:{userId}`），余额由物化列同步更新，可重算对账。
- 注册接口**不签发 token**（需先登录），降低自动化注册滥用价值。

### 1.2 登录

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant RD
    participant PG

    APP->>API: POST /api/v1/auth/login {email, password, deviceName, platform}
    API->>RD: 检查失败计数 login:fail:{email} 与 login:fail:ip:{ip}
    alt 已锁定（≥5 次）
        API-->>APP: 1005 RATE_LIMITED "尝试过多，请 15 分钟后重试"
    end
    API->>PG: SELECT user + password_hash WHERE email=?
    alt 用户不存在或密码错
        API->>RD: INCR login:fail:* EXPIRE 900
        API->>PG: INSERT audit_log (action='LOGIN_FAIL')
        API-->>APP: 1002 UNAUTHENTICATED（不区分邮箱不存在/密码错）
    end
    API->>RD: DEL login:fail:{email}
    API->>PG: INSERT user_device (user_id, device_id, name, platform, last_seen_at)
    API->>PG: INSERT user_session (device_id, refresh_token_hash, expires_at=+30d, status='ACTIVE')
    API->>API: 签发 access JWT (15m, aud='USER') + refresh (opaque, 30d)
    API->>PG: INSERT audit_log (action='LOGIN_SUCCESS', ip, ua)
    API-->>APP: 200 {accessToken, refreshToken, expiresIn:900, user, agent?}
```

**要点**

- 失败响应**不区分**邮箱不存在与密码错误（防用户枚举）。
- refresh token 存 **哈希**（SHA-256），不存明文；轮换时旧记录置 `ROTATED`。
- 登录成功返回 `agent` 摘要，App 可直达会话页或引导页（省一次请求）。

### 1.3 Token 刷新（轮换）

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant PG

    APP->>API: POST /api/v1/auth/refresh {refreshToken, deviceId}
    API->>PG: SELECT user_session WHERE refresh_token_hash=? AND status='ACTIVE' FOR UPDATE
    alt 不存在 / 已撤销 / 过期
        API-->>APP: 1002 UNAUTHENTICATED
    end
    alt 已 ROTATED（重放检测）
        API->>PG: UPDATE user_session SET status='REVOKED' WHERE device_id=?  ← 全设备下线
        API->>PG: INSERT audit_log (action='REFRESH_REUSE_DETECTED')
        API-->>APP: 1002 UNAUTHENTICATED "会话异常，请重新登录"
    end
    API->>PG: UPDATE user_session SET status='ROTATED', rotated_at=now()
    API->>PG: INSERT user_session (新 refresh 哈希, status='ACTIVE')
    API->>PG: INSERT audit_log (action='TOKEN_REFRESH')
    API-->>APP: 200 {accessToken, refreshToken}
```

**重放即吊销**：旧 refresh 被再次使用说明可能泄露，直接吊销该设备全部会话（安全优先）。

---

## 2. F-02 Agent 引导式创建

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant PG
    participant GW
    participant LLM

    note over APP: 步骤 1/5 基础信息（名称、性别设定、年龄设定）
    APP->>API: POST /api/v1/agents/drafts {step:1, payload}
    API->>PG: INSERT agent_draft（或 Redis 暂存，TTL 24h）
    API-->>APP: {draftId, step:1}

    note over APP: 步骤 2-4 性格 / 背景 / 表达风格
    APP->>API: PATCH /api/v1/agents/drafts/{id} {step, payload}
    API->>PG: UPDATE agent_draft
    API-->>APP: {draftId, filled, missing[]}

    note over APP: 步骤 5 生成预览
    APP->>API: POST /api/v1/agents/drafts/{id}/preview
    API->>PG: SELECT model_definition（能力含 TEXT）WHERE is_default
    API->>CB: 组装"人格生成 Prompt"（非对话 Prompt，走独立模板）
    API->>GW: stream(personaGenerationRequest)
    GW->>LLM: 调用
    LLM-->>GW: 结构化 JSON（name/personality/background/rules/greeting）
    GW-->>API: chunk 流
    API-->>APP: SSE 增量展示预览
    API->>PG: UPDATE agent_draft SET preview_json=?, preview_version=preview_version+1

    note over APP: 用户确认
    APP->>API: POST /api/v1/agents/drafts/{id}/confirm
    rect rgb(240,248,255)
    note over API,PG: 单事务
    API->>PG: SELECT count(*) FROM agent WHERE tenant_id=? AND status='ACTIVE'
    alt 已达配额（V1=1）
        API-->>APP: 1201 AGENT_QUOTA_EXCEEDED（附归档/升级引导）
    end
    API->>PG: INSERT agent (tenant_id, name, status='ACTIVE', ...)
    API->>PG: INSERT agent_persona (agent_id, 全字段)
    API->>PG: INSERT agent_persona_version (version=1, source='GUIDED', diff=null)
    API->>PG: INSERT agent_growth_profile (agent_id, initial_persona_snapshot)
    API->>PG: INSERT agent_setting (默认模型、temperature=0.7、记忆开、语音开)
    API->>PG: DELETE agent_draft
    end
    API->>PG: INSERT audit_log (action='AGENT_CREATE')
    API-->>APP: 201 {agentId, persona, greeting}
```

**要点**

- 草稿与正式 Agent **物理分离**（`agent_draft` 表/Redis），未确认不产生 `agent` 记录（FR-AGENT-04）。
- 人格生成用**独立 Prompt 模板**，不经过 `ContextBuilder` 的对话注入逻辑（否则会把记忆塞进人格生成）。
- 配额检查在事务内 `SELECT ... FOR UPDATE` 或依赖唯一部分索引 `UNIQUE (tenant_id) WHERE status='ACTIVE' AND deleted_at IS NULL`（双保险，见阶段 3）。

---

## 3. F-03 文本消息流式对话（核心链路）

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant PG
    participant RD
    participant CB
    participant GW
    participant LLM
    participant WK

    APP->>API: POST /api/v1/conversations/{cid}/messages<br/>{content, clientMessageId, idempotencyKey}
    API->>API: @Valid + 内容安全检查（长度、敏感词）
    API->>RD: SETNX idem:{tenantId}:{idempotencyKey}（TTL 24h）
    alt 幂等命中
        API-->>APP: 200 原结果（同一 messageId + 原 streamTicket）
    end

    rect rgb(240,248,255)
    note over API,PG: 事务 T1
    API->>PG: SELECT next_seq FROM conversation WHERE id=? AND tenant_id=? FOR UPDATE
    API->>PG: INSERT message (role='USER', status='COMPLETED', seq=?, content=?)
    API->>PG: INSERT message_part (message_id, idx=0, type='TEXT', text=?)
    API->>PG: UPDATE conversation SET next_seq=next_seq+1, last_active_at=now()
    alt 使用平台模型
        API->>PG: UPDATE quota_account SET balance=balance-预估 ... WHERE balance>=预估
        API->>PG: INSERT quota_transaction (type='RESERVE', amount=预估, idem_key=...)
        note right of PG: 余额不足 → 抛 QUOTA_EXHAUSTED，事务回滚，消息不落库
    end
    end
    API->>RD: SET stream:ticket:{ticket} = {conversationId, userMessageId, agentId} EX 300
    API-->>APP: 200 {messageId, seq, streamTicket}

    APP->>API: GET /api/v1/conversations/{cid}/messages/stream?ticket=xxx<br/>Accept: text/event-stream
    API->>RD: GET stream:ticket:{ticket}（校验归属 tenant + user）
    API->>PG: 加载 agent/persona/setting + user_profile/setting + 最近 N 条消息 + 会话摘要
    API->>PG: 加载待注入记忆（结构化 Top-K）
    API->>PG: pgvector 相似检索记忆 + 知识片段（按需）
    API->>CB: build(BuildContextRequest)
    CB->>CB: 分配 Token 预算、按优先级裁剪、生成 PromptPlan
    CB-->>API: PromptPlan{blocks[], estimatedTokens, dropped[]}

    API->>PG: INSERT message (role='ASSISTANT', status='STREAMING', seq=?)
    API->>RD: DEL stream:ticket（一次性）
    API-->>APP: event: meta {messageId, model}

    API->>GW: stream(ChatRequest)
    GW->>LLM: POST /v1/chat/completions (stream=true)
    loop 每个 chunk
        LLM-->>GW: data: {delta}
        GW-->>API: ChatChunk
        API->>RD: RPUSH stream:{messageId} {delta}（TTL 1h）
        API-->>APP: event: delta {text}
    end
    LLM-->>GW: data: [DONE] + usage
    GW-->>API: ChatChunk(last=true, usage)

    rect rgb(240,248,255)
    note over API,PG: 事务 T2
    API->>PG: UPDATE message SET status='COMPLETED', finished_at=now()
    API->>PG: INSERT message_part (type='TEXT', text=完整内容)
    API->>PG: INSERT model_usage (provider, model, in/out tokens, cost, request_id)
    API->>PG: UPDATE quota_account（按实际结算，多退少补）+ INSERT quota_transaction('SETTLE')
    end
    API-->>APP: event: done {finishReason, messageId}
    API->>RD: DEL stream:{messageId}（消费者已取走则跳过）

    API->>PG: INSERT async_job (type='MEMORY_EXTRACT', dedup_key='msg:'+messageId)
    API->>RD: XADD stream:memory:extract
    API->>PG: INSERT async_job (type='CONV_SUMMARY')  ← 达阈值才投
    WK->>RD: XREADGROUP 消费
    WK->>PG: 记忆提取流水线（见 F-04）
```

### 3.1 关键不变量

| # | 不变量 | 违反后果 |
| --- | --- | --- |
| I-1 | 用户消息先落库再调模型 | 上游失败时用户输入丢失（违反 G5） |
| I-2 | SSE 阶段**不持有数据库事务** | 长事务占满连接池，200 并发即雪崩 |
| I-3 | chunk 双写（Redis + SSE） | 断线无法回放，用户看到半截内容 |
| I-4 | 结算在事务 T2 内、usage 优先取上游 | 成本统计失真 |
| I-5 | 额度预扣失败 → 整个 T1 回滚 | 出现"消息已存但没扣额度"的免费额度漏洞 |

### 3.2 断线重连（FR-CONV-07 / FR-SYNC-04）

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant RD
    participant PG

    note over APP: 网络中断，SSE 断开
    APP->>API: GET .../stream?resumeMessageId=123（或 Last-Event-ID）
    API->>PG: SELECT status FROM message WHERE id=123
    alt status='STREAMING'
        API->>RD: LRANGE stream:123 0 -1 → 已产生全部增量
        API-->>APP: 先补发全部 delta（保持 SSE 格式）
        API->>API: 继续订阅上游（或按配置降级为轮询 PG）
    else status IN ('COMPLETED','CANCELLED','FAILED')
        API-->>APP: event: done/error（客户端直接拉完整消息）
    end
```

**降级策略**：若 Redis 中增量已过期（>1h），客户端改为 `GET /messages?since_seq=` 拉完整消息，不追求续传。

### 3.3 停止生成（FR-CONV-05）

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant GW
    participant PG
    participant RD

    APP->>API: POST /api/v1/messages/{id}/cancel
    API->>GW: cancel(streamId) → 关闭上游连接
    API->>PG: UPDATE message SET status='CANCELLED', finished_at=now()
    API->>PG: INSERT message_part (已生成部分内容)
    API->>RD: DEL stream:{id}
    API-->>APP: 200 {status:'CANCELLED'}
    API->>PG: 额度按实际已产生 token 结算
```

**语义**：取消后已生成内容**保留**并标记 `CANCELLED`（不删除），客户端展示"已停止"。

---

## 4. F-04 记忆提取与确认

```mermaid
sequenceDiagram
    autonumber
    participant WK
    participant PG
    participant GW
    participant LLM
    participant RD
    participant APP

    WK->>RD: XREADGROUP stream:memory:extract
    WK->>PG: SELECT async_job WHERE dedup_key='msg:123'
    alt job.status='SUCCESS'
        WK->>RD: XACK（幂等，直接确认）
    end
    WK->>PG: UPDATE async_job SET status='RUNNING', attempt=attempt+1

    WK->>PG: 加载本轮 user + assistant 消息（含 source_message_id 锚点）
    WK->>GW: 记忆提取（结构化输出 Prompt）
    GW->>LLM: 调用（要求 JSON Schema 输出）
    LLM-->>GW: [{type, slot, value, confidence, evidence, isImportantFact}]

    loop 每个候选
        WK->>PG: SELECT agent_memory WHERE tenant_id=? AND agent_id=? AND memory_type=? AND slot=?
        alt 同槽位同值
            WK->>PG: UPDATE agent_memory SET reinforce_count=reinforce_count+1, last_reinforced_at=now()
            note right of PG: 不产生新版本（去重）
        else 同槽位不同值
            alt 用户显式纠正（消息中含否认/修改语义）
                WK->>PG: UPDATE 旧 → fact_status='SUPERSEDED'
                WK->>PG: INSERT agent_memory (confidence=1.0, confirmation='CONFIRMED')
                WK->>PG: INSERT memory_version (change_type='USER_CORRECTION')
            else 重要事实（身份/健康/财务/关系）
                WK->>PG: INSERT agent_memory (confirmation='PENDING_CONFIRMATION')
                WK->>PG: INSERT memory_confirmation (status='PENDING')
            else 低风险偏好 且 confidence≥0.75
                WK->>PG: INSERT agent_memory (confirmation='AUTO_CONFIRMED')
            else 存在冲突
                WK->>PG: UPDATE 双方向 fact_status='CONFLICTED'
                WK->>PG: INSERT memory_conflict (memory_a_id, memory_b_id, status='OPEN')
            end
        end
        WK->>PG: INSERT memory_source (memory_id, source_message_id, evidence_snapshot)
        alt 原记忆 locked=true
            WK->>PG: INSERT memory_version (change_type='PENDING_SUGGESTION')  ← C14
            note right of PG: 不写值，只记录建议
        end
    end

    WK->>PG: UPDATE async_job SET status='SUCCESS', result_json=?
    WK->>RD: XACK

    note over APP: 用户打开 App
    APP->>API: GET /api/v1/memories/pending
    API-->>APP: 待确认列表（含"因为你说过这句话"的来源片段）
    APP->>API: POST /api/v1/memories/{id}/confirm
    API->>PG: UPDATE agent_memory SET confirmation='CONFIRMED', fact_status='ACTIVE'
    API->>PG: 标记向量重建（异步）
    API->>PG: INSERT audit_log
```

**失败隔离**：提取失败不影响聊天；重试 3 次后进死信，后台任务页可见（AC-MEM-14）。

---

## 5. F-05 记忆纠正与冲突裁决

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant PG
    participant RD
    participant WK

    APP->>API: GET /api/v1/memories/conflicts
    API->>PG: SELECT memory_conflict WHERE status='OPEN' + 两侧记忆
    API-->>APP: [{conflictId, slot, candidates:[{memoryId, value, confidence, source}]}]

    APP->>API: POST /api/v1/memories/conflicts/{id}/resolve<br/>{winnerMemoryId, correctedValue?}
    rect rgb(240,248,255)
    note over API,PG: 单事务
    API->>PG: UPDATE 胜出方 → confirmation='CONFIRMED', fact_status='ACTIVE', confidence=1.0
    API->>PG: UPDATE 败方 → fact_status='SUPERSEDED'
    API->>PG: UPDATE memory_conflict SET status='RESOLVED', resolved_by='USER', resolved_at=now()
    API->>PG: INSERT memory_version (双方各一条)
    end
    API->>RD: XADD stream:memory:embed（重建胜出方向量）
    API->>PG: INSERT audit_log (action='MEMORY_CONFLICT_RESOLVE')
    API-->>APP: 200 {resolved:true}
```

**语义**：用户裁决优先于任何自动置信度（FR-MEM-05）；败方**保留**（`SUPERSEDED`）而非删除，保证可追溯。

---

## 6. F-06 模型切换与上下文重建

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant PG
    participant CB

    APP->>API: PATCH /api/v1/agents/{id}/model {modelCode}
    API->>PG: SELECT model_definition + model_capability WHERE code=?
    alt 模型不可用 / 能力不足（如会话含图片但无视觉）
        API-->>APP: 1604 MODEL_NOT_AVAILABLE（明确说明缺哪项能力）
    end
    API->>PG: SELECT user_api_key WHERE user_id=? AND provider=?  （BYOK 校验）
    API->>PG: UPDATE agent_setting SET model_code=?, context_window=?, updated_at=now()
    API->>PG: INSERT audit_log
    API-->>APP: 200 {modelCode, contextWindow, capabilities}

    note over APP: 下一条消息自动生效
    APP->>API: POST .../messages
    API->>CB: build(...) ← 使用新模型的 contextWindow，重新计算预算
    note right of CB: 不复用任何旧 Prompt（FR-CTX-03）
```

**为什么"下一条消息生效"而不是重算历史**：历史消息内容不变；变的只有后续请求的预算与注入策略。重算历史既无意义也浪费额度。

---

## 7. F-07 BYOK 添加与验证

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant PG
    participant GW
    participant LLM

    APP->>API: POST /api/v1/api-keys {provider, apiKey, label}
    API->>API: 格式预校验（长度、前缀、无空格）
    API->>API: AES-GCM 加密（主密钥来自环境变量，不落库）
    API->>PG: INSERT user_api_key (tenant_id, user_id, provider, cipher_text, key_hint=后4位, status='UNVERIFIED')
    API->>PG: INSERT audit_log (action='APIKEY_ADD', 不含明文)
    API-->>APP: 201 {keyId, masked:'sk-***abcd', status:'UNVERIFIED'}

    APP->>API: POST /api/v1/api-keys/{id}/test
    API->>PG: 解密 cipher_text
    API->>GW: probe(ProviderCredential)
    GW->>LLM: 最小请求（1 token，非流式，短超时 10s）
    alt 成功
        GW-->>API: CapabilityProbe{ok:true, models:[...]}
        API->>PG: UPDATE user_api_key SET status='VERIFIED', verified_at=now()
        API-->>APP: 200 {status:'VERIFIED', models}
    else 401/403
        API->>PG: UPDATE user_api_key SET status='INVALID'
        API-->>APP: 1601 APIKEY_INVALID
    else 402/429（欠费/超额）
        API-->>APP: 1602 APIKEY_QUOTA
    else 网络/超时
        API-->>APP: 1603 MODEL_UPSTREAM_TIMEOUT（**不改变 status**，可重试）
    end
```

**安全铁律**：明文只在内存中出现一次；日志与审计只记录 `key_hint`；解密后的值不得进入任何 DTO（DTO 中永远只有 `masked`）。

**删除 key**：`DELETE /api/v1/api-keys/{id}` → 软删 + 把所有引用该 key 的 `agent_model_config` 置为不可用 + 提示用户切换模型（FR-MODEL-07）。

---

## 8. F-08 知识库上传到检索问答

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant S3
    participant PG
    participant RD
    participant WK
    participant CB

    APP->>API: POST /api/v1/knowledge/documents/presign<br/>{spaceId, fileName, size, mime, sha256}
    API->>PG: 检查配额（文档数、总字节）+ 格式白名单
    API->>S3: 生成预签名 PUT（5 分钟有效，限 content-length）
    API->>PG: INSERT knowledge_document (status='UPLOADING', sha256=?)
    API-->>APP: {documentId, uploadUrl, expiresIn:300}

    APP->>S3: PUT 二进制（进度可观测）
    APP->>API: POST /api/v1/knowledge/documents/{id}/complete
    API->>S3: HEAD 校验对象存在与大小一致
    API->>PG: UPDATE knowledge_document SET status='PENDING_PARSE'
    API->>PG: INSERT async_job (type='DOC_PARSE', dedup_key='doc:'+id)
    API->>RD: XADD stream:kb:parse
    API-->>APP: 202 {status:'PENDING_PARSE'}

    WK->>RD: XREADGROUP stream:kb:parse
    WK->>S3: 下载对象流
    WK->>WK: 解析（PDF→文本，保留页码；DOCX→段落；TXT/MD 直读）
    alt 解析失败
        WK->>PG: UPDATE knowledge_document SET status='PARSE_FAILED', fail_reason=?
        WK->>PG: async_job 失败 + 重试计数
    end
    WK->>WK: 切片（可配 chunk_size / overlap，保留 page/段落锚点）
    WK->>PG: INSERT knowledge_chunk (doc_id, idx, text, page_no, token_count)
    WK->>PG: INSERT async_job (type='DOC_EMBED') → XADD stream:kb:embed
    WK->>PG: UPDATE knowledge_document SET status='EMBEDDING'

    note over WK: Embedding 消费
    WK->>PG: 按 batch 调用 embedding 模型（平台额度记账）
    WK->>PG: INSERT knowledge_embedding (chunk_id, tenant_id, embedding vector(1536))
    WK->>PG: CREATE INDEX 前置检查（维度一致性）
    WK->>PG: UPDATE knowledge_document SET status='READY', chunk_count=?, token_count=?

    note over APP: 提问时检索
    APP->>API: POST .../messages {content, useKnowledge:true, spaceId}
    API->>PG: SELECT embedding WHERE tenant_id=? AND space_id=? ORDER BY embedding <=> :qvec LIMIT K
    API->>PG: 关键词兜底（tsvector / ILIKE）混合排序
    API->>CB: 知识片段作为 KB_CHUNKS 块注入（带 source 定位）
    API-->>APP: 回答 + 来源卡片（doc 名 + 页码）
```

**要点**

- 上传走**预签名**，API 不中转大文件（避免占用应用内存与带宽）。
- 解析与向量化是**两段任务**，解析成功即可先展示"可检索"以外的元数据；向量化失败可单独重试。
- 检索**必须带 `tenant_id` + `space_id`**，否则跨租户泄露（AC-SEC-01）。

---

## 9. F-09 图片问答

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant S3
    participant PG
    participant GW
    participant LLM
    participant CB

    APP->>API: POST /api/v1/media/presign {type:'IMAGE', mime, size}
    API->>S3: 预签名 PUT
    API->>PG: INSERT media_asset (status='UPLOADING', media_type='IMAGE')
    API-->>APP: {assetId, uploadUrl}
    APP->>S3: PUT
    APP->>API: POST /api/v1/media/{id}/complete
    API->>S3: HEAD 校验 + 读取尺寸/EXIF（剥离 GPS）
    API->>PG: UPDATE media_asset SET status='READY', width, height, expires_at=+30d

    APP->>API: POST .../messages {content:'这张图是什么', mediaAssetIds:[id]}
    API->>PG: 校验 asset 归属 tenant + 未过期
    API->>PG: SELECT model_capability WHERE model=? AND supports_image=true
    alt 当前模型不支持视觉
        API-->>APP: 1605 MODEL_LACKS_VISION（提示切换模型）
    end
    API->>S3: 生成签名 GET URL（短期，仅本地网络可达）
    API->>CB: 组装（图片以 URL 形式进入 messages，非 base64）
    CB-->>API: PromptPlan
    API->>GW: stream（多模态请求）
    GW->>LLM: 调用（image_url）
    LLM-->>GW: 增量文本
    GW-->>API: chunk
    API-->>APP: SSE delta
    API->>PG: INSERT media_analysis (asset_id, model, result_text, tokens)
    API->>PG: INSERT message_media (message_id, asset_id, role='USER')
```

**要点**

- **不把 base64 塞进 Prompt**：使用签名 URL，减少 token 与内存开销（部分 Provider 支持 URL 输入；不支持的适配器在网关内下载后转 base64）。
- EXIF GPS 必须剥离（隐私）。
- `media_asset.expires_at` 到期由清理任务删除对象（原文保留分析结果）。

---

## 10. F-10 语音问答（ASR + TTS）

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant S3
    participant PG
    participant RD
    participant WK
    participant ASR
    participant TTS
    participant CB

    note over APP: 用户录音
    APP->>APP: 录音（上限 120s，m4a/wav 白名单）
    APP->>API: POST /api/v1/media/presign {type:'AUDIO'}
    API-->>APP: {assetId, uploadUrl}
    APP->>S3: PUT
    APP->>API: POST /api/v1/media/{id}/complete

    APP->>API: POST /api/v1/media/{id}/transcribe
    API->>PG: INSERT audio_processing_job (status='QUEUED')
    API->>PG: INSERT async_job (type='ASR')
    API->>RD: XADD stream:media:asr
    API-->>APP: 202 {jobId}

    WK->>RD: XREADGROUP
    WK->>PG: UPDATE audio_processing_job SET status='RUNNING'
    WK->>S3: 下载音频
    WK->>ASR: 转写请求（带语言、时长）
    alt ASR 未配置（TBD-02 未落地）
        WK->>PG: job FAILED, error='SERVICE_NOT_CONFIGURED'
        note right of PG: 明确失败，不伪造文本
    end
    ASR-->>WK: {text, segments[]}
    WK->>PG: INSERT audio_transcript (asset_id, text, segments_json)
    WK->>PG: UPDATE audio_processing_job SET status='SUCCESS'
    APP->>API: GET /api/v1/media/{id}/transcript（轮询或 App 前台通知）
    API-->>APP: {text}

    note over APP: 用转写文本走正常对话（F-03）
    APP->>API: POST .../messages {content: transcriptText}

    note over API: 回复完成后生成语音
    API->>PG: INSERT speech_generation (message_id, status='QUEUED')
    API->>RD: XADD stream:media:tts
    WK->>TTS: 合成（voice 由 agent_persona 决定）
    TTS-->>WK: 音频流
    WK->>S3: 存对象 + UPDATE speech_generation SET status='READY', object_key=?, expires_at=+30d
    APP->>API: GET /api/v1/messages/{id}/speech
    alt READY
        API-->>APP: 签名 URL
    else 处理中
        API-->>APP: 202 {status:'PROCESSING', retryAfter:2}
    else 失败
        API-->>APP: 200 {status:'FAILED', reason}  ← 文本仍可见（AC-MM-04）
    end
```

**要点**

- 文本链路与语音链路**完全解耦**：ASR 失败用户仍可打字；TTS 失败用户仍可读文本。
- ASR 结果不覆盖用户原始输入语义，只作为 `content` 的来源之一（可编辑后再发送）。
- 音频 `expires_at` 到期清理，`audio_transcript` 长期保留。

---

## 11. F-11 额度耗尽与 BYOK 引导

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant PG
    participant GW
    participant LLM

    APP->>API: POST .../messages（平台模型）
    API->>PG: SELECT balance FROM quota_account WHERE tenant_id=? AND type='MODEL' FOR UPDATE
    alt balance < 预估消耗
        API->>PG: INSERT audit_log (action='QUOTA_EXHAUSTED_BLOCK')
        API-->>APP: 1702 QUOTA_EXHAUSTED<br/>{canUseBYOK:true, resetAt, plans[]}
        note over APP: UI 展示两个动作：①添加自己的 API Key ②查看套餐
        note over PG: 用户消息**不落库**（事务回滚），避免产生无法回答的孤儿消息
    end

    note over APP: 用户配置 BYOK（F-07）
    APP->>API: POST .../messages（BYOK 模型）
    API->>PG: 检查 agent_model_config 使用 BYOK → 不扣模型额度
    API->>PG: 仍记录 model_usage（cost 归用户成本，不扣平台余额）
    API->>GW: stream（使用用户 Key）
    GW->>LLM: 调用
    LLM-->>GW: 增量
    GW-->>API: chunk → SSE → APP
    API->>PG: UPDATE quota_account（仅扣平台资源额度：存储/媒体，按规则）
```

**语义边界（C12）**：额度耗尽只阻断**平台模型**；Agent、记忆、会话、知识库全部保留可读写。

**孤儿消息防护**：预扣失败时整个 T1 回滚，App 侧把本地消息标记为"未发送"，允许用户配好 Key 后重发（`idempotencyKey` 复用）。

---

## 12. F-12 管理员排障与额度调整

```mermaid
sequenceDiagram
    autonumber
    participant WEB
    participant API as diewei-admin
    participant PG

    WEB->>API: POST /api/v1/admin/auth/login
    API->>PG: 校验 admin_account + TOTP（若启用）
    API->>API: 签发 aud='ADMIN' 的 JWT（独立密钥）
    API->>PG: INSERT audit_log (action='ADMIN_LOGIN')
    API-->>WEB: {accessToken}

    note over WEB: 用户排障（不看正文）
    WEB->>API: GET /api/v1/admin/users/{id}
    API->>PG: 用户 + 订阅 + 额度 + 设备数 + Agent 数 + 最近错误码统计
    API-->>WEB: 元数据（**无聊天内容、无记忆内容**，C7/D-011）

    WEB->>API: GET /api/v1/admin/users/{id}/usage?from=&to=
    API->>PG: 按日聚合 model_usage（token、成本、调用次数、失败率）
    API-->>WEB: 图表数据

    WEB->>API: GET /api/v1/admin/jobs?status=FAILED&userId=?
    API->>PG: async_job + job_execution_log（错误摘要）
    API-->>WEB: 任务列表（错误信息已脱敏，无正文）

    note over WEB: 额度调整
    WEB->>API: POST /api/v1/admin/users/{id}/quota-adjust<br/>{amount, reason, expireAt}
    API->>API: 校验权限 finance:quota:adjust + reason 非空
    rect rgb(240,248,255)
    note over API,PG: 单事务
    API->>PG: INSERT quota_transaction (type='ADMIN_ADJUST', amount, reason)
    API->>PG: UPDATE quota_account SET balance=balance+amount
    API->>PG: INSERT audit_log (action='QUOTA_ADJUST', actor, reason, before/after)
    end
    API-->>WEB: 200 {newBalance, transactionId}

    note over WEB: 封禁
    WEB->>API: POST /api/v1/admin/users/{id}/ban {reason}
    API->>PG: UPDATE "user" SET status='BANNED'
    API->>PG: UPDATE user_session SET status='REVOKED' WHERE user_id=?   ← 立即生效
    API->>PG: INSERT audit_log
```

**红线**：后台任何接口都不得返回聊天/记忆/文档正文；`reason` 为必填；封禁必须同时吊销 token（否则最长 15 分钟仍可访问）。

---

## 13. F-13 三种粒度的数据删除

### 13.1 粒度对比

| 粒度 | 入口 | 删除内容 | 不删除 | 触发 |
| --- | --- | --- | --- | --- |
| 单条记忆 | App 记忆详情 | `agent_memory` + version + source + 向量 | 原聊天记录 | 即时 |
| 一段聊天历史 | App 会话删除/清空 | `message` + `part` + `media` 引用 + 会话摘要；**记忆保留**（来源快照保留） | 结构化记忆本身 | 即时 + 异步清理 |
| 账号全量 | 设置→注销 | 全部业务数据 + 对象存储 + 会话 + 账号 | 审计日志（合规保留） | 7 天冷静期后 |

### 13.2 单条记忆删除

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant PG
    participant RD
    participant WK

    APP->>API: DELETE /api/v1/memories/{id}
    rect rgb(240,248,255)
    API->>PG: UPDATE agent_memory SET deleted_at=now()
    API->>PG: UPDATE memory_source SET deleted_at=now()
    API->>PG: INSERT memory_deletion_task (memory_id, scope='SINGLE', status='PENDING')
    API->>PG: INSERT audit_log (action='MEMORY_DELETE')
    end
    API->>RD: XADD stream:memory:embed {op:'DELETE', memoryId}
    WK->>PG: DELETE FROM memory_embedding / 或软删（按阶段 3 设计）
    WK->>PG: UPDATE memory_deletion_task SET status='DONE'
    API-->>APP: 200
    note over API: 下一轮对话检索不到（SQL 带 deleted_at IS NULL）
```

### 13.3 一段聊天历史删除

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant PG
    participant S3
    participant WK

    APP->>API: DELETE /api/v1/conversations/{id}?mode=soft|hard
    rect rgb(240,248,255)
    API->>PG: UPDATE conversation SET deleted_at=now()
    API->>PG: UPDATE message SET deleted_at=now() WHERE conversation_id=?
    API->>PG: UPDATE conversation_summary SET deleted_at=now()
    API->>PG: UPDATE media_asset SET status='PENDING_DELETE' WHERE 仅被该会话引用
    API->>PG: INSERT data_deletion_request (scope='CONVERSATION', target_id, status='PENDING')
    end
    API->>RD: XADD stream:media:cleanup
    WK->>S3: 删除对象
    WK->>PG: UPDATE data_deletion_request SET status='DONE'
    note over PG: agent_memory **不删除**；memory_source.evidence_snapshot 保留（C5）
```

**C5 语义**：记忆的"来源原文快照"在提取时已复制，删除聊天不破坏记忆可读性；快照随记忆本身删除。

### 13.4 账号全量删除

```mermaid
sequenceDiagram
    autonumber
    participant APP
    participant API
    participant PG
    participant RD
    participant WK
    participant S3

    APP->>API: POST /api/v1/account/deletion-request {password, reason}
    API->>API: 校验密码
    API->>PG: INSERT data_deletion_request (scope='ACCOUNT', status='COOLING', execute_at=now()+7d)
    API->>PG: UPDATE "user" SET status='PENDING_DELETION'
    API->>PG: UPDATE user_session SET status='REVOKED'
    API-->>APP: 202 {executeAt}
    note over APP: 冷静期内可撤销
    APP->>API: POST /api/v1/account/deletion-request/cancel
    API->>PG: UPDATE data_deletion_request SET status='CANCELLED'
    API->>PG: UPDATE "user" SET status='ACTIVE'

    note over WK: 每日 DeletionSweepJob
    WK->>PG: SELECT data_deletion_request WHERE status='COOLING' AND execute_at<=now()
    WK->>PG: UPDATE status='RUNNING', 记 progress
    loop 按表分步（每步独立事务）
        WK->>PG: 删 memory → embedding → knowledge chunk → embedding
        WK->>PG: 删 message_part → message → conversation → summary
        WK->>PG: 删 media_analysis/transcript/speech + 收集对象 key
        WK->>S3: 批量删对象
        WK->>PG: 删 agent_persona_version → persona → growth → agent_setting → agent
        WK->>PG: 脱敏 audit_log / model_usage / quota_transaction（D-041）→ 删 quota_account
        WK->>PG: 删 user_profile/setting → device → session → tenant_member
        WK->>PG: 删 app_user，再删 tenant 行（不置 DELETED，直接物理删除）
    end
    WK->>PG: UPDATE data_deletion_request SET status='SUCCEEDED', finished_at=now()
    WK->>PG: UPDATE data_deletion_request SET tenant_id=NULL, user_id=NULL, subject_hash=salt(sha256(user_id)), reason=NULL
    WK->>PG: INSERT audit_log (action='ACCOUNT_DELETED', actor_type='SYSTEM'，不写 PII)
    note over PG: 三张事实表**脱敏保留 3 年**（D-041），到期由 retention_sweep.sql 物理删除
```

**注销的两类动作（D-041）**：业务数据物理删除；`audit_log` / `model_usage` / `quota_transaction` 脱敏保留。可执行脚本见 `database/scripts/anonymize_and_purge_account.sql`（含零残留自检）与 `database/scripts/retention_sweep.sql`（保留期到期清理）。

**删完必须校验**（AC-SEC-06）：① 用原用户 token 请求任意接口 → 401；② 用原关键词做检索 → 0 条；③ 对象存储原前缀 → 0 个对象；④ 数据库按 `tenant_id` 全表计数 → 0（三张事实表按"无明文归属"校验，见脚本第 3 段）。

---

## 14. 补充：后台查看 Agent 列表（只读元数据）

```mermaid
sequenceDiagram
    autonumber
    participant WEB
    participant API as diewei-admin
    participant PG

    WEB->>API: GET /api/v1/admin/agents?status=&userId=&page=
    API->>API: @RequirePermission("agent:read")
    API->>PG: SELECT a.id, a.tenant_id, a.name, a.status, a.created_at,<br/>persona_version, memory_count, last_active_at<br/>FROM agent a LEFT JOIN LATERAL (...)
    API-->>WEB: 列表（无 persona 正文、无记忆正文）
```

**说明**：`persona_version` 只是版本号，不含人格文本。若运营需要看"人格是否为空"，返回 `persona_completeness`（0–100 的完整度百分比，由后端计算），而不是文本。

---

## 15. 时序层面的通用约束

| 编号 | 约束 |
| --- | --- |
| SQ-01 | 所有写接口必须能承受重复投递/重复点击（幂等键或业务唯一键） |
| SQ-02 | 任何一次外部调用（LLM/ASR/TTS/S3）都不得持有数据库事务 |
| SQ-03 | 每个异步消费者必须先查 `async_job` 状态再执行（幂等） |
| SQ-04 | 越权访问统一 404（不泄露资源存在性） |
| SQ-05 | 所有时序中的 `tenant_id` 均来自 `TenantContext`，图中的 `tenant_id=?` 表示拦截器自动注入 |
| SQ-06 | SSE 连接最长 10 分钟；超时后客户端重新建立并携带 `resumeMessageId` |
| SQ-07 | 清理类任务（媒体/删除）必须记录 `before_count` / `after_count` 供校验 |
