# DIEWEI 数据流与上下文构建设计

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-ARCH-004 |
| 版本 | v1.0 |
| 状态 | 阶段 2 交付物 · 待用户审核 |
| 上游 | [PRD.md](../01-product/PRD.md) §5.4 / §5.7、[ARCHITECTURE.md](ARCHITECTURE.md) §6、[MODULE_DESIGN.md](MODULE_DESIGN.md) §6.3 |
| 本文解决 | 数据在哪里产生、如何流转、在哪里被消费、如何被删除；上下文如何被构建与裁剪 |

---

## 1. 数据全景

```mermaid
graph TB
    subgraph Input["数据入口"]
        I1["用户文本"]
        I2["图片"]
        I3["语音"]
        I4["文档上传"]
        I5["用户手动编辑<br/>（记忆/人格/资料）"]
        I6["管理员操作<br/>（配置/额度/封禁）"]
    end

    subgraph Raw["原始层（可删除）"]
        R1["message / message_part"]
        R2["media_asset<br/>（30 天 TTL）"]
        R3["knowledge_document 原件"]
    end

    subgraph Derived["派生层（结构化，长期）"]
        D1["agent_memory"]
        D2["conversation_summary"]
        D3["knowledge_chunk"]
        D4["media_analysis / audio_transcript"]
        D5["key_event / agent_growth_profile"]
    end

    subgraph Vector["向量层"]
        V1["memory_embedding"]
        V2["knowledge_embedding"]
    end

    subgraph Consume["消费端"]
        C1["ContextBuilder"]
        C2["App 展示"]
        C3["后台统计（仅元数据）"]
    end

    I1 --> R1
    I2 --> R2 --> D4
    I3 --> R2
    I4 --> R3 --> D3 --> V2
    R1 --> D1 --> V1
    R1 --> D2
    R1 --> D5
    I5 --> D1
    I5 --> D5
    D1 --> C1
    D2 --> C1
    D3 --> C1
    D4 --> C1
    D5 --> C1
    V1 --> C1
    V2 --> C1
    D1 --> C2
    R1 --> C2
    D1 --> C3
    R1 --> C3
```

**核心原则**：**原始层可删，派生层承载长期价值**。删除聊天记录不影响已结构化的记忆（C5 / D-015），但删除记忆必须连带清理其向量与来源快照。

---

## 2. 数据分类与生命周期

| 数据类 | 代表表 | 敏感性 | 保留策略 | 删除触发 |
| --- | --- | --- | --- | --- |
| 身份数据 | `user`、`user_profile`、`user_device` | 高（PII） | 账号存续期 | 注销 |
| 认证凭据 | `user_session`、`user_api_key` | 极高 | 会话 30 天；Key 至删除 | 注销/手动删 |
| 聊天原文 | `message`、`message_part` | 高（私密） | 默认永久，用户可删 | 用户删会话/注销 |
| 会话摘要 | `conversation_summary` | 中（含摘要） | 随会话 | 随会话删除 |
| 结构化记忆 | `agent_memory`、`memory_version`、`memory_source` | 高（私密推断） | 永久（可过期） | 用户删记忆/注销 |
| 记忆向量 | `memory_embedding` | 高（可还原语义） | 随记忆 | 随记忆删除 |
| 知识原件 | 对象存储 `kb/{tenant}/...` | 高 | 空间存续期 | 删文档/注销 |
| 知识切片/向量 | `knowledge_chunk`、`knowledge_embedding` | 高 | 随文档 | 随文档删除 |
| 媒体原件 | 对象存储 `media/{tenant}/...` | 高（含 EXIF/声纹） | **30 天**（配置化） | 定时清理 |
| 媒体派生 | `media_analysis`、`audio_transcript` | 中 | 长期 | 随会话/注销 |
| 语音合成 | `speech_generation` + 对象 | 中 | 30 天 | 定时清理 |
| 用量与账本 | `model_usage`、`quota_transaction` | 中 | 脱敏后 3 年 | **脱敏保留**（D-041），到期物理删除 |
| 审计 | `audit_log` | 高 | 脱敏后 3 年 | **脱敏保留**（D-041），到期物理删除 |
| 配置 | `system_config` + history | 低 | 永久 | 不删除 |
| 后台账号 | `admin_account`、角色权限 | 高 | 永久 | 停用不删除 |

**注销处理规则（D-041，用户 2026-12-03 拍板）**：账号注销时，
- **物理删除**：租户内全部业务数据（Agent、会话、消息、记忆、知识库、媒体、提醒、订阅、API Key、设备、会话令牌、额度账户、异步任务），以及 `app_user` / `tenant` 主体行；
- **脱敏保留 3 年**：`audit_log` / `model_usage` / `quota_transaction` 三张"事实表"保留行，但清空一切可识别字段，并写入 `subject_hash = salt(SHA-256(user_id))` 与 `anonymized_at`；
- **到期删除**：满 3 年后由 `database/scripts/retention_sweep.sql` 物理删除，保留天数读 `system_config.data.retention_*_days`。

脱敏的具体列口径（三表不同，因为可空性不同）：

| 表 | 归属键处理 | 清空的自由文本/关联键 | 保留的事实 |
| --- | --- | --- | --- |
| `audit_log` | `tenant_id`、`actor_id` 置 NULL（本就可空、无外键） | `actor_name`、`reason`、`detail`→`{}`、`ip_address`、`user_agent` | `action`、`resource_type`、`result`、`request_id`、`created_at` |
| `model_usage` | `tenant_id`、`user_id` 置 0（哨兵，列 NOT NULL）；`agent_id`/`conversation_id`/`message_id` 置 NULL | 无自由文本列 | `model_id`、tokens、`amount`、`created_at` |
| `quota_transaction` | `tenant_id`、`user_id`、`account_id` 置 0；`ref_id`、`operator_id` 置 NULL；`idempotency_key` 改写为 `anon:{id}` | `remark` | `tx_type`、`amount`、`balance_after`、`created_at` |

为什么 `model_usage` / `quota_transaction` 用哨兵 0 而不是 NULL：两者归属列均为 `NOT NULL`，且 `quota_transaction` 的 `tenant_id` 参与主键 `(id, tenant_id)` 与唯一索引 `(tenant_id, idempotency_key)`，放开可空会让主键语义含 NULL。哨兵 0 安全，因为 `IDENTITY` 从 1 起、永不产出 0。三张表都加了 CHECK 约束强制"要么完全未脱敏、要么彻底脱敏"，防止半脱敏泄漏（`ck_audit_anonymized` / `ck_model_usage_anonymized` / `ck_quota_tx_anonymized`）。

---

## 3. 聊天数据流

```mermaid
flowchart LR
    A["App 输入"] -->|POST messages| B["message (USER, COMPLETED)"]
    B --> C["message_part (idx=0)"]
    B --> D["seq 分配"]
    D --> E["conversation.next_seq+1"]
    B --> F["ContextBuilder 输入"]
    F --> G["PromptPlan"]
    G --> H["ModelGateway"]
    H -->|chunk| I["Redis stream:{id}"]
    H -->|chunk| J["SSE → App"]
    I -->|结束时| K["message_part (ASSISTANT TEXT)"]
    K --> L["message (ASSISTANT, COMPLETED)"]
    L --> M["model_usage"]
    L --> N["MessageCompletedEvent"]
    N --> O["记忆提取任务"]
    N --> P["摘要任务（达阈值）"]
    N --> Q["成长档案任务"]
```

### 3.1 消息体结构

一条消息 = 1 行 `message` + N 行 `message_part`：

| part type | 内容 | 说明 |
| --- | --- | --- |
| `TEXT` | 文本正文 | 流式结束后整段落库；流式期间在 Redis |
| `IMAGE_REF` | `media_asset_id` | 只存 ID，不存 URL |
| `AUDIO_REF` | `media_asset_id` | 同上 |
| `KNOWLEDGE_REF` | `chunk_id` 列表 | 回答引用的知识片段 |
| `TOOL_REQUEST` | **V1 恒为空** | 预留字段，Agent 无工具权限 |

**为什么拆 part**：一条消息可能同时含文本 + 图片 + 语音 + 引用，拆表避免消息表宽而稀疏；也便于单独删除某类 part。

### 3.2 序号 `seq` 与同步

- `conversation.next_seq` 单调递增，分配在事务内 `FOR UPDATE`。
- 增量同步：`GET /conversations/{id}/messages?since_seq=100&limit=50`。
- 多设备：设备 A 发消息 → 设备 B 轮询 `since_seq` 拿到（无推送时靠前台同步，D-009）。

---

## 4. 记忆流水线（核心竞争力）

### 4.1 完整流水线

```mermaid
flowchart TD
    A["消息完成事件"] --> B["async_job: MEMORY_EXTRACT"]
    B --> C["加载本轮 user+assistant 消息"]
    C --> D["LLM 结构化提取<br/>JSON Schema 强约束"]
    D --> E{"候选是否为空"}
    E -->|是| Z["结束（记 SUCCESS）"]
    E -->|否| F["遍历候选"]
    F --> G["分类：7 类枚举"]
    G --> H["槽位归一（slot）"]
    H --> I{"同槽位已有记忆?"}
    I -->|否| J["新增"]
    I -->|是，同值| K["强化 reinforce_count+1<br/>不产生新版本"]
    I -->|是，异值| L{"是否用户显式纠正?"}
    L -->|是| M["旧 SUPERSEDED / 新 CONFIRMED<br/>confidence=1.0"]
    L -->|否| N{"目标记忆 locked?"}
    N -->|是| O["生成 PENDING_SUGGESTION<br/>不写值（C14）"]
    N -->|否| P{"风险等级"}
    P -->|"重要事实"| Q["PENDING_CONFIRMATION"]
    P -->|"低风险偏好 + conf≥0.75"| R["AUTO_CONFIRMED"]
    P -->|"否则"| S["CONFLICTED（双保留）"]
    J --> T["写 memory_source<br/>含证据快照"]
    M --> T
    Q --> T
    R --> T
    S --> T
    O --> T
    T --> U["异步生成向量"]
    U --> V["memory_embedding"]
    V --> W["async_job SUCCESS"]
```

### 4.2 提取 Prompt 的约束（关键设计）

提取使用**独立的结构化 Prompt**，要求模型输出严格 JSON：

```json
{
  "candidates": [
    {
      "memoryType": "PREFERENCE | BASIC_PROFILE | IMPORTANT_FACT | KEY_EVENT | RELATIONSHIP",
      "slot": "drink_preference",
      "value": "喜欢冰美式，不加糖",
      "confidence": 0.92,
      "evidenceMessageId": 12345,
      "evidenceQuote": "我只喝冰美式，不加糖",
      "isExplicitCorrection": false,
      "riskLevel": "LOW | HIGH"
    }
  ]
}
```

**强约束**：
- `memoryType` 枚举固定（对应 `MemoryType`），模型不得自创（AC-MEM-03）。
- `evidenceQuote` 必须是原文**子串**，服务端校验；不匹配则丢弃该候选（防幻觉，R-ARC-02）。
- `confidence` 由模型给出，但服务端对"是否有明确表述词"做二次校正（如含"可能/好像"降权）。

> **这是记忆系统可靠性的关键**：没有证据回链的记忆一律不落库。宁可少记，不可错记。

### 4.3 记忆评分与检索

```
score = 0.55 * cosine_similarity
      + 0.20 * recency_decay(updated_at)      // half-life 30 天
      + 0.15 * confidence
      + 0.10 * reinforce_boost(reinforce_count)  // log 归一化，上限 1.0
```

- `fact_status='SUPERSEDED' | 'DELETED'` 不参与检索。
- `confirmation_status='PENDING_CONFIRMATION'` **不注入上下文**（FR-MEM-04），只在 App 待确认列表出现。
- `expires_at < now()` 的记忆降权 50% 并标记 `EXPIRING`。
- `locked=true` 的记忆优先注入（用户显式锁定代表重视）。

### 4.4 双通道召回

| 通道 | 实现 | 用途 |
| --- | --- | --- |
| 向量 | pgvector `<=>` 余弦距离，Top 20 | 语义相关（"我不喜欢吵闹" 关联到 场所推荐） |
| 结构化 | `memory_type` + `slot` 精确匹配 | 必须注入的硬事实（姓名、称呼、时区） |

两路合并去重后按 score 排序，取 Top-K（默认 K=8，按预算调整）。

**检索日志**：每次注入写 `memory_retrieval_log`（哪些记忆被注入、score、被裁剪与否），用于调试与效果评估（FR-MEM-11）。

---

## 5. Context Builder 详细设计

### 5.1 输入

```java
record BuildContextRequest(
    Long tenantId,            // 来自 TenantContext，非参数
    Long agentId,
    Long conversationId,
    Long currentMessageId,
    String currentInput,
    List<Long> mediaAssetIds,
    String modelCode,
    int contextWindow,
    boolean knowledgeEnabled,
    Long knowledgeSpaceId
) {}
```

### 5.2 组装顺序（FR-CTX-02，固化不可变）

| 序 | 区块 `BlockType` | 来源 | 优先级 | 可裁剪 | 预算上限 |
| --- | --- | --- | --- | --- | --- |
| 1 | `SYSTEM_IDENTITY` | 平台固定文案（"你是 {{agent.name}}…"） | P0 | 否 | 固定 |
| 2 | `PERSONA` | `agent_persona`（当前版本） | P0 | 否 | 固定 |
| 3 | `BEHAVIOR_RULES` | `agent_persona.behavior_rules` | P0 | 否 | 固定 |
| 4 | `USER_PROFILE` | `user_profile`（昵称/时区/语言） | P1 | 是 | 10% |
| 5 | `USER_PREFERENCE` | `agent_memory`（type=PREFERENCE, confirmed） | P1 | 是 | 并入 3 |
| 6 | `IMPORTANT_FACTS` | `agent_memory`（type=IMPORTANT_FACT, confirmed） | P1 | 是 | 20% 合并 4-7 |
| 7 | `RELATIONSHIP` | `agent_memory`（type=RELATIONSHIP） | P1 | 是 | ↑ |
| 8 | `KEY_EVENTS` | `key_event`（近 6 个月 Top 5） | P2 | 是 | 10% |
| 9 | `MEMORY_RETRIEVED` | 向量+结构化召回 Top-K | P1 | 是 | 15% |
| 10 | `CONVERSATION_SUMMARY` | `conversation_summary`（最新累积摘要） | P2 | 是 | 15% |
| 11 | `RECENT_MESSAGES` | 最近 N 条原文（N 由剩余预算决定） | P1 | 是（从最旧丢） | 剩余 |
| 12 | `CURRENT_INPUT` | 当前用户消息 | P0 | 否 | 固定 |
| 13 | `MEDIA_ANALYSIS` | `media_analysis` / `audio_transcript` | P2 | 是 | 10% |
| 14 | `KNOWLEDGE` | pgvector 检索 Top-K 片段 | P2 | 是 | 剩余 |

### 5.3 预算算法

```
available = contextWindow - reservedOutput - safetyMargin(200)
reservedOutput = min(model.maxOutput, 2048)

# 阶段一：必保区块
必保 = SYSTEM_IDENTITY + PERSONA + BEHAVIOR_RULES + CURRENT_INPUT
if sum(必保) > available * 0.6:
    抛 CONTEXT_TOO_LARGE（提示换大窗口模型或缩短人格设定）

# 阶段二：按优先级与上限分配
剩余 = available - sum(必保)
按 priority 分配（P1 先于 P2），每个区块不超过其百分比上限；
若某区块实际用量小于上限，剩余额度顺延给后序区块。
RECENT_MESSAGES 用全部剩余额度，从最新消息往回累加，直到塞满。

# 阶段三：裁剪（仅在超限时触发）
裁剪顺序（先裁先丢）：KNOWLEDGE → MEDIA_ANALYSIS → MEMORY_RETRIEVED
                     → RECENT_MESSAGES（从最旧）→ KEY_EVENTS → SUMMARY
禁止裁剪：SYSTEM_IDENTITY / PERSONA / BEHAVIOR_RULES / CURRENT_INPUT
每次裁剪记入 PromptPlan.droppedForBudget
```

### 5.4 输出与可解释性

```java
record PromptPlan(
    List<PromptBlock> blocks,          // 按序，已裁剪
    int estimatedTokens,
    int availableBudget,
    List<String> droppedForBudget,     // 被裁掉的内容标识
    String traceId                     // 关联 request_id
) {}
```

**调试视图（FR-CTX-04，P1，仅内部）**：后台可查 `traceId` 对应的区块构成（类型、token 数、是否被裁），**不展示原文**（避免后台读私密内容，C7）。前端用户侧只显示"本次参考了 3 条记忆、2 段知识"，不显示内容。

### 5.5 不变量与单测断言

| 编号 | 不变量 |
| --- | --- |
| CB-01 | `sum(blocks.tokens) <= available` 恒成立 |
| CB-02 | `SYSTEM_IDENTITY` / `PERSONA` / `BEHAVIOR_RULES` / `CURRENT_INPUT` 必在输出中 |
| CB-03 | 区块顺序严格等于 §5.2 的顺序 |
| CB-04 | `PENDING_CONFIRMATION` 记忆永不出现在 `IMPORTANT_FACTS` / `USER_PREFERENCE` |
| CB-05 | 同输入同模型 → 输出确定性一致（不依赖 `HashMap` 遍历顺序） |
| CB-06 | 换模型必须重新 `build()`，禁止复用 `PromptPlan` |
| CB-07 | 所有注入的记忆带 `memory_id`，便于写 `memory_retrieval_log` |

---

## 6. 知识库数据流

```mermaid
flowchart LR
    A["上传 → 对象存储"] --> B["knowledge_document (PENDING_PARSE)"]
    B --> C["解析任务"]
    C --> D["纯文本 + 页码映射"]
    D --> E["切片 (chunk_size=800, overlap=100)"]
    E --> F["knowledge_chunk"]
    F --> G["Embedding 任务"]
    G --> H["knowledge_embedding (vector 1536)"]
    H --> I["文档 READY"]
    I --> J["检索：cosine Top-K + 关键词混合"]
    J --> K["注入 ContextBuilder KNOWLEDGE 区块"]
```

**维度一致性**：`knowledge_embedding.embedding` 的 `vector(N)` 中 N 由 `model_definition.embedding_dim` 决定；不同维度的模型**必须分列/分表**（阶段 3 决策），否则索引不可建（TBD-05）。

---

## 7. 媒体数据流

```mermaid
flowchart TD
    A["预签名上传"] --> B["media_asset (READY, expires_at=+30d)"]
    B --> C{"media_type"}
    C -->|IMAGE| D["图片分析 → media_analysis（长期）"]
    C -->|AUDIO| E["ASR → audio_transcript（长期）"]
    B --> F["message_media 引用"]
    B --> G["到期 → media_cleanup_task"]
    G --> H["删除对象存储原件"]
    G --> I["media_asset.status='DELETED'，保留元数据行"]
    D --> J["消息 part 引用结果"]
    E --> J
```

**关键**：原件 30 天清理后，`media_analysis.text` 与 `audio_transcript.text` 仍保留 —— 用户翻看历史会话时文字仍在，只是不能再看原图/重听原音（MVP_SCOPE 降级项）。

---

## 8. 数据一致性策略

| 场景 | 策略 |
| --- | --- |
| 消息与 seq | 单事务 + `FOR UPDATE` |
| 额度余额与流水 | 单事务；每日对账任务校验 `balance == sum(transactions)` |
| 记忆与向量 | **最终一致**：记忆先落库，向量异步重建；检索时按 `memory.deleted_at IS NULL` 过滤，容忍短暂残留 |
| 文档与切片 | 最终一致：解析成功即写 chunk；向量异步；`status` 驱动前端展示 |
| 对象存储与数据库 | 先写库占位（UPLOADING），上传完成再置 READY；孤儿对象由清理任务按"库里无记录且创建 >24h"删除 |
| 跨服务（无微服务） | 不涉及 |

**孤儿清理任务**：每日扫描 `media_asset.status='UPLOADING' AND created_at < now()-1d` 与对象存储实际对象比对，双向清理。

---

## 9. 备份与恢复视角

| 数据 | 备份策略 | RPO | RTO |
| --- | --- | --- | --- |
| PostgreSQL 全库 | 每日 `pg_dump` + WAL 归档（可选） | 24h（PITR 时 < 5min） | 2h |
| 对象存储 | `mc mirror` 到备份桶/目录，每日 | 24h | 1h |
| Redis | **不备份**（缓存与队列可重建） | — | — |
| 配置 | 随 git 版本管理 | 0 | 0 |

**恢复演练**（阶段 8）：空环境导入 dump + 恢复对象 → 抽查 5 个用户的数据完整性（会话数、记忆数、可检索、可登录）。

---

## 10. 数据流向后台的边界（C7 / D-011）

```mermaid
flowchart LR
    A["message / message_part"] -->|禁止| X["管理后台"]
    B["agent_memory"] -->|禁止| X
    C["knowledge_document 文本"] -->|禁止| X
    D["model_usage"] -->|允许（聚合）| X
    E["async_job / job_execution_log"] -->|允许（错误摘要脱敏）| X
    F["audit_log"] -->|允许（操作元数据）| X
    G["agent / user / subscription"] -->|允许（元数据）| X
```

**可机械检查**：ArchUnit 规则 AR-07 禁止 `com.diewei.admin..` 的 DTO 含 `content`/`text`/`memoryContent`/`documentText`/`prompt` 字段名；代码评审时 `grep -rn "content" diewei-admin/src/main/java/com/diewei/admin/dto/` 必须无正文类命中。

---

## 11. 数据规模预估（用于阶段 3 索引设计）

| 数据 | 单用户/年 | 1 万用户/年 | 说明 |
| --- | --- | --- | --- |
| 消息 | ~30,000 条 | 3 亿条 | 按日均 80 条估算 |
| message_part | ~40,000 行 | 4 亿行 | 含引用 |
| agent_memory | ~2,000 条 | 2,000 万 | 去重后 |
| memory_embedding | ~2,000 行 | 2,000 万 | 1536 维 ≈ 6KB/行 → **120GB** |
| knowledge_chunk | ~5,000 | 5,000 万 | 取决于上传量 |
| media_asset | ~3,000 | 3,000 万行（对象 30 天滚动） | 对象存储为主要成本 |
| model_usage | ~30,000 | 3 亿行 | 需按月分区 |

**结论（阶段 3 必须处理）**：
1. `message`、`model_usage`、`audit_log` **按月分区**或按 `tenant_id` 哈希分区。
2. `memory_embedding` / `knowledge_embedding` 用 `halfvec`（pgvector ≥0.7）可省 50% 空间，或降维到 1024。
3. 向量索引 HNSW 的 `m=16, ef_construction=64`（默认），数据量大后调 `ef_search`。
4. 单库容量规划：1 万用户首年 ≈ 向量 120GB + 文本 80GB + 索引 60GB ≈ **260GB**，超出单机舒适区时按 `tenant_id` 水平拆分（V2 议题，V1 不做）。

---

## 12. 与阶段 3 的交接清单

阶段 3 建表时，本文档约束以下事项：

| # | 事项 |
| --- | --- |
| 1 | 每个数据域的表必须能回答"谁创建、何时创建、如何删除" |
| 2 | 记忆派生表（version/source/conflict/retrieval_log）必须与主表同步删除（外键 + 级联或任务） |
| 3 | 向量表必须有 `tenant_id` 列（即使可通过关联表推导），否则无法建复合索引过滤 |
| 4 | `model_usage`、`audit_log`、`message` 需分区设计 |
| 5 | 保存策略字段：`media_asset.expires_at`、`agent_memory.expires_at`、`data_deletion_request.execute_at` 必须有索引（清理任务扫描） |
| 6 | 脱敏保留（§2）要求 `model_usage` / `audit_log` 的 PII 字段可空且可被清除 —— 已在 V4/V5 落实：`audit_log.tenant_id`/`actor_id` 可空，`model_usage`/`quota_transaction` 用哨兵 0 绕开 NOT NULL，三表均加脱敏一致性 CHECK |
