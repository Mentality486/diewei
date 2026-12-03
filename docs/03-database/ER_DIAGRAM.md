# DIEWEI ER 图

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-DB-ER-001 |
| 版本 | v1.0 |
| 状态 | 阶段 3 交付物 · 待用户审核 |
| 图数 | **11 张**（1 张全局主干 + 10 张分域） |
| 生成方式 | 由 `pg_catalog` 导出的真实列定义与外键**脚本生成**，非手绘；11 张图全部经 jsdom + mermaid 真实渲染验证（见 STAGE3 报告 §4） |
| 上游 | [ARCHITECTURE.md](../02-architecture/ARCHITECTURE.md) §6 / §14、[DATA_DICTIONARY.md](DATA_DICTIONARY.md)、[INDEXES_AND_CONSTRAINTS.md](INDEXES_AND_CONSTRAINTS.md) |

---

## 0. 读图约定

| 记号 | 含义 |
| --- | --- |
| `\|\|--o{` | 1 对 0..N |
| 连线标签 | 该外键的列名（同一对表之间可能有多条连线） |
| `PK` / `FK` | 主键 / 外键（`FK` 标注用于快速识别连线来源，不代表该列一定是本域内的外键） |
| 表名 `user` | 逻辑名；**物理表名 `app_user`**（D-035：`user` 是 SQL 保留字） |
| `message` / `quota_transaction` / `model_usage` / `audit_log` | **分区表**，图中按父表绘制；分区子表不单独出现 |
| 可空性 | **图里不编码**。全部连线一律画作 `1 : 0..N`；某外键列是否 `NOT NULL` 见 [DATA_DICTIONARY.md](DATA_DICTIONARY.md)，避免同一事实两处维护 |

外键口径说明（四个数字都对，只是粒度不同）：

| 口径 | 数量 | 说明 |
| --- | --- | --- |
| `pg_constraint` 里的 FK 总数 | **150** | 含分区子表各自继承的一份（`message_p0`…`p15`、`model_usage_202612`… 等） |
| 非分区表口径 | **134** | 排除分区子表继承来的，这是**设计语义上的外键数** |
| 按 `(子表, 子列, 父表)` 去重后 | **102** | 合并分区子表并去掉同一对表之间的重复连线 |
| 本文件实际画出的域内连线 | **62** | 跨域引用（尤其 `tenant_id` → `tenant`、`user_id` → `user`）不在每张域图里重复绘制，改由各节末尾的「跨域引用」表 + §12 入度矩阵汇总 |

---

## 1. 全局主干（10 表）

只画主链「租户 → 用户 → Agent → 会话 → 消息」与记忆、知识、额度、媒体四个挂靠点，用于快速建立整体印象。完整字段见各域图。

```mermaid
erDiagram
    tenant {
        bigint id PK
        varchar code
        varchar name
        varchar type
        varchar status
        varchar plan_code
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    user {
        bigint id PK
        bigint tenant_id FK
        varchar user_type
        varchar email
        varchar email_normalized
        varchar phone
        varchar password_hash
        varchar display_name
        varchar status
        integer failed_login_count
        timestamptz locked_until
        timestamptz last_login_at
        varchar registered_channel
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    agent {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        varchar name
        bigint avatar_media_id
        varchar short_intro
        varchar status
        boolean is_default
        bigint total_messages
        timestamptz last_active_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    conversation {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        bigint agent_id FK
        varchar title
        integer message_count
        bigint last_seq
        timestamptz last_message_at
        varchar status
        timestamptz archived_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    message {
        bigint id PK
        bigint tenant_id FK
        bigint conversation_id FK
        bigint agent_id FK
        bigint seq
        varchar role
        varchar status
        text content
        varchar content_format
        bigint model_id FK
        integer prompt_tokens
        integer completion_tokens
        integer latency_ms
        varchar error_code
        varchar idempotency_key
        varchar request_id
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    agent_memory {
        bigint id PK
        bigint tenant_id FK
        bigint agent_id FK
        varchar memory_type
        varchar memory_key
        text memory_content
        numeric confidence
        varchar layer_type
        varchar fact_status
        varchar confirmation_status
        bigint source_message_id FK
        varchar source_type
        boolean is_locked
        boolean is_sensitive
        integer reinforce_count
        timestamptz last_reinforced_at
        timestamptz last_accessed_at
        integer version_no
        halfvec embedding
        varchar embedding_model
        timestamptz expires_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    knowledge_space {
        bigint id PK
        bigint tenant_id FK
        bigint agent_id FK
        varchar name
        varchar description
        integer doc_count
        integer chunk_count
        bigint total_bytes
        varchar status
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    knowledge_document {
        bigint id PK
        bigint tenant_id FK
        bigint space_id FK
        bigint media_id FK
        varchar file_name
        varchar file_ext
        varchar mime_type
        bigint file_size
        varchar content_hash
        varchar status
        text parse_error
        integer chunk_count
        integer token_count
        timestamptz indexed_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    quota_account {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        varchar quota_type
        bigint total_granted
        bigint used_amount
        bigint reserved_amount
        bigint available_amount
        timestamptz period_start
        timestamptz period_end
        bigint storage_used_bytes
        bigint storage_quota_bytes
        varchar status
        bigint version_no
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    media_asset {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        varchar media_type
        varchar bucket
        varchar object_key
        varchar file_name
        varchar mime_type
        bigint file_size
        varchar checksum
        integer width
        integer height
        integer duration_ms
        varchar source
        varchar status
        integer ref_count
        timestamptz expires_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }

    tenant ||--o{ agent : "tenant_id"
    user ||--o{ agent : "user_id"
    agent ||--o{ agent_memory : "agent_id"
    tenant ||--o{ agent_memory : "tenant_id"
    tenant ||--o{ user : "tenant_id"
    agent ||--o{ conversation : "agent_id"
    tenant ||--o{ conversation : "tenant_id"
    user ||--o{ conversation : "user_id"
    knowledge_space ||--o{ knowledge_document : "space_id"
    tenant ||--o{ knowledge_document : "tenant_id"
    agent ||--o{ knowledge_space : "agent_id"
    tenant ||--o{ knowledge_space : "tenant_id"
    tenant ||--o{ media_asset : "tenant_id"
    user ||--o{ media_asset : "user_id"
    conversation ||--o{ message : "conversation_id"
    tenant ||--o{ quota_account : "tenant_id"
    user ||--o{ quota_account : "user_id"
```

---

## 2. 用户与认证域（10 表）

域内关系 **14** 条，指向域外的外键 **0** 条。

```mermaid
erDiagram
    tenant {
        bigint id PK
        varchar code
        varchar name
        varchar type
        varchar status
        varchar plan_code
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    user {
        bigint id PK
        bigint tenant_id FK
        varchar user_type
        varchar email
        varchar email_normalized
        varchar phone
        varchar password_hash
        varchar display_name
        varchar status
        integer failed_login_count
        timestamptz locked_until
        timestamptz last_login_at
        varchar registered_channel
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    user_profile {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        varchar nickname
        varchar preferred_name
        bigint avatar_media_id
        varchar bio
        varchar occupation
        varchar timezone
        varchar locale
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    user_setting {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        varchar theme_mode
        numeric font_scale
        boolean notification_enabled
        boolean stream_enabled
        boolean auto_play_tts
        boolean memory_auto_save
        numeric memory_confirm_threshold
        integer context_message_limit
        bigint default_model_id
        varchar language
        jsonb extra
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    user_device {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        varchar device_id FK
        varchar platform
        varchar device_model
        varchar os_version
        varchar app_version
        varchar push_token
        timestamptz last_active_at
        timestamptz revoked_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    user_session {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        bigint device_id FK
        varchar token_family_id
        varchar refresh_token_hash
        varchar audience
        timestamptz issued_at
        timestamptz expires_at
        timestamptz revoked_at
        varchar revoke_reason
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    role {
        bigint id PK
        varchar code
        varchar name
        varchar description
        boolean builtin
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    permission {
        bigint id PK
        varchar code
        varchar name
        varchar module
        varchar action
        varchar description
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    role_permission {
        bigint id PK
        bigint role_id FK
        bigint permission_id FK
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    user_role {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        bigint role_id FK
        bigint granted_by
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }

    tenant ||--o{ user : "tenant_id"
    permission ||--o{ role_permission : "permission_id"
    role ||--o{ role_permission : "role_id"
    tenant ||--o{ user_device : "tenant_id"
    user ||--o{ user_device : "user_id"
    tenant ||--o{ user_profile : "tenant_id"
    user ||--o{ user_profile : "user_id"
    role ||--o{ user_role : "role_id"
    user ||--o{ user_role : "user_id"
    user_device ||--o{ user_session : "device_id"
    tenant ||--o{ user_session : "tenant_id"
    user ||--o{ user_session : "user_id"
    tenant ||--o{ user_setting : "tenant_id"
    user ||--o{ user_setting : "user_id"
```

---

## 3. Agent 域（5 表）

域内关系 **4** 条，指向域外的外键 **6** 条。

```mermaid
erDiagram
    agent {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        varchar name
        bigint avatar_media_id
        varchar short_intro
        varchar status
        boolean is_default
        bigint total_messages
        timestamptz last_active_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    agent_persona {
        bigint id PK
        bigint tenant_id FK
        bigint agent_id FK
        integer version_no
        text identity_text
        text personality_traits
        text background_story
        text speaking_style
        text behavior_rules
        varchar greeting_text
        boolean is_user_edited
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    agent_persona_version {
        bigint id PK
        bigint tenant_id FK
        bigint agent_id FK
        integer version_no
        jsonb snapshot
        varchar change_type
        bigint changed_by FK
        timestamptz created_at
    }
    agent_growth_profile {
        bigint id PK
        bigint tenant_id FK
        bigint agent_id FK
        bigint interaction_count
        integer memory_count
        integer knowledge_doc_count
        jsonb familiar_topics
        text growth_summary
        timestamptz last_updated_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    agent_setting {
        bigint id PK
        bigint tenant_id FK
        bigint agent_id FK
        numeric temperature
        integer max_output_tokens
        integer history_message_limit
        boolean memory_enabled
        boolean knowledge_enabled
        boolean auto_tts_enabled
        text extra_prompt
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }

    agent ||--o{ agent_growth_profile : "agent_id"
    agent ||--o{ agent_persona : "agent_id"
    agent ||--o{ agent_persona_version : "agent_id"
    agent ||--o{ agent_setting : "agent_id"
```

**跨域引用（父表不在本域）**

| 从 | 列 | 到 |
| --- | --- | --- |
| `agent` | `tenant_id` | `tenant` |
| `agent` | `user_id` | `user` |
| `agent_growth_profile` | `tenant_id` | `tenant` |
| `agent_persona` | `tenant_id` | `tenant` |
| `agent_persona_version` | `tenant_id` | `tenant` |
| `agent_setting` | `tenant_id` | `tenant` |

---

## 4. 会话语义域（6 表）

域内关系 **5** 条，指向域外的外键 **5** 条。

```mermaid
erDiagram
    conversation {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        bigint agent_id FK
        varchar title
        integer message_count
        bigint last_seq
        timestamptz last_message_at
        varchar status
        timestamptz archived_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    message {
        bigint id PK
        bigint tenant_id FK
        bigint conversation_id FK
        bigint agent_id FK
        bigint seq
        varchar role
        varchar status
        text content
        varchar content_format
        bigint model_id FK
        integer prompt_tokens
        integer completion_tokens
        integer latency_ms
        varchar error_code
        varchar idempotency_key
        varchar request_id
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    message_part {
        bigint id PK
        bigint tenant_id FK
        bigint message_id FK
        integer part_index
        varchar part_type
        text text_content
        bigint media_id FK
        jsonb metadata
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    message_media {
        bigint id PK
        bigint tenant_id FK
        bigint message_id FK
        bigint media_id FK
        varchar usage_type
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    conversation_summary {
        bigint id PK
        bigint tenant_id FK
        bigint conversation_id FK
        integer version_no
        text summary_text
        bigint covered_from_seq
        bigint covered_to_seq
        integer token_count
        boolean is_active
        bigint model_id FK
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    channel_message_mapping {
        bigint id PK
        bigint tenant_id FK
        varchar channel_type
        varchar external_msg_id
        bigint conversation_id FK
        bigint message_id FK
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }

    conversation ||--o{ channel_message_mapping : "conversation_id"
    conversation ||--o{ conversation_summary : "conversation_id"
    conversation ||--o{ message : "conversation_id"
    message ||--o{ message_media : "message_id, tenant_id"
    message ||--o{ message_part : "message_id, tenant_id"
```

**跨域引用（父表不在本域）**

| 从 | 列 | 到 |
| --- | --- | --- |
| `channel_message_mapping` | `tenant_id` | `tenant` |
| `conversation` | `agent_id` | `agent` |
| `conversation` | `tenant_id` | `tenant` |
| `conversation` | `user_id` | `user` |
| `conversation_summary` | `tenant_id` | `tenant` |

---

## 5. 记忆域（8 表）

域内关系 **5** 条，指向域外的外键 **14** 条。

```mermaid
erDiagram
    agent_memory {
        bigint id PK
        bigint tenant_id FK
        bigint agent_id FK
        varchar memory_type
        varchar memory_key
        text memory_content
        numeric confidence
        varchar layer_type
        varchar fact_status
        varchar confirmation_status
        bigint source_message_id FK
        varchar source_type
        boolean is_locked
        boolean is_sensitive
        integer reinforce_count
        timestamptz last_reinforced_at
        timestamptz last_accessed_at
        integer version_no
        halfvec embedding
        varchar embedding_model
        timestamptz expires_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    memory_source {
        bigint id PK
        bigint tenant_id FK
        bigint memory_id FK
        bigint source_message_id FK
        text source_excerpt
        varchar source_role
        timestamptz extracted_at
        bigint extract_model_id
        bigint extract_job_id
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    memory_version {
        bigint id PK
        bigint tenant_id FK
        bigint memory_id FK
        integer version_no
        text content_snapshot
        numeric confidence
        varchar change_type
        bigint changed_by FK
        text change_reason
        timestamptz created_at
    }
    memory_conflict {
        bigint id PK
        bigint tenant_id FK
        bigint agent_id FK
        bigint existing_memory_id
        bigint incoming_memory_id
        varchar conflict_type
        text existing_content
        text incoming_content
        varchar resolution
        bigint resolved_by
        timestamptz resolved_at
        bigint source_message_id FK
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    memory_confirmation {
        bigint id PK
        bigint tenant_id FK
        bigint agent_id FK
        bigint memory_id FK
        bigint conflict_id
        varchar question_text
        jsonb candidate
        varchar status
        timestamptz answered_at
        varchar answer_text
        timestamptz expires_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    key_event {
        bigint id PK
        bigint tenant_id FK
        bigint agent_id FK
        varchar event_title
        text event_content
        date event_date
        integer importance
        bigint source_message_id FK
        boolean is_active
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    memory_retrieval_log {
        bigint id PK
        bigint tenant_id FK
        bigint agent_id FK
        bigint conversation_id FK
        varchar request_id
        text query_text
        varchar query_embedding_model
        integer candidate_count
        integer selected_count
        bigint selected_memory_ids
        numeric top_score
        integer latency_ms
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    memory_deletion_task {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        bigint agent_id FK
        varchar scope_type
        bigint target_id
        bigint range_from_seq
        bigint range_to_seq
        varchar status
        integer deleted_memory_count
        integer deleted_message_count
        integer deleted_vector_count
        timestamptz execute_at
        timestamptz started_at
        timestamptz finished_at
        text error_message
        integer retry_count
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }

    memory_conflict ||--o{ memory_confirmation : "conflict_id"
    agent_memory ||--o{ memory_confirmation : "memory_id"
    agent_memory ||--o{ memory_conflict : "existing_memory_id"
    agent_memory ||--o{ memory_source : "memory_id"
    agent_memory ||--o{ memory_version : "memory_id"
```

**跨域引用（父表不在本域）**

| 从 | 列 | 到 |
| --- | --- | --- |
| `agent_memory` | `agent_id` | `agent` |
| `agent_memory` | `tenant_id` | `tenant` |
| `key_event` | `agent_id` | `agent` |
| `key_event` | `tenant_id` | `tenant` |
| `memory_confirmation` | `agent_id` | `agent` |
| `memory_confirmation` | `tenant_id` | `tenant` |
| `memory_conflict` | `agent_id` | `agent` |
| `memory_conflict` | `tenant_id` | `tenant` |
| `memory_deletion_task` | `tenant_id` | `tenant` |
| `memory_deletion_task` | `user_id` | `user` |
| `memory_retrieval_log` | `agent_id` | `agent` |
| `memory_retrieval_log` | `tenant_id` | `tenant` |
| `memory_source` | `tenant_id` | `tenant` |
| `memory_version` | `tenant_id` | `tenant` |

---

## 6. 知识域（4 表）

域内关系 **6** 条，指向域外的外键 **5** 条。

```mermaid
erDiagram
    knowledge_space {
        bigint id PK
        bigint tenant_id FK
        bigint agent_id FK
        varchar name
        varchar description
        integer doc_count
        integer chunk_count
        bigint total_bytes
        varchar status
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    knowledge_document {
        bigint id PK
        bigint tenant_id FK
        bigint space_id FK
        bigint media_id FK
        varchar file_name
        varchar file_ext
        varchar mime_type
        bigint file_size
        varchar content_hash
        varchar status
        text parse_error
        integer chunk_count
        integer token_count
        timestamptz indexed_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    knowledge_chunk {
        bigint id PK
        bigint tenant_id FK
        bigint space_id FK
        bigint document_id FK
        integer chunk_index
        text content
        integer token_count
        integer page_from
        integer page_to
        varchar heading_path
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    knowledge_embedding {
        bigint id PK
        bigint tenant_id FK
        bigint space_id FK
        bigint document_id FK
        bigint chunk_id FK
        halfvec embedding
        varchar embedding_model
        integer dim
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }

    knowledge_document ||--o{ knowledge_chunk : "document_id"
    knowledge_space ||--o{ knowledge_chunk : "space_id"
    knowledge_space ||--o{ knowledge_document : "space_id"
    knowledge_chunk ||--o{ knowledge_embedding : "chunk_id"
    knowledge_document ||--o{ knowledge_embedding : "document_id"
    knowledge_space ||--o{ knowledge_embedding : "space_id"
```

**跨域引用（父表不在本域）**

| 从 | 列 | 到 |
| --- | --- | --- |
| `knowledge_chunk` | `tenant_id` | `tenant` |
| `knowledge_document` | `tenant_id` | `tenant` |
| `knowledge_embedding` | `tenant_id` | `tenant` |
| `knowledge_space` | `agent_id` | `agent` |
| `knowledge_space` | `tenant_id` | `tenant` |

---

## 7. 模型域（6 表）

域内关系 **4** 条，指向域外的外键 **4** 条。

```mermaid
erDiagram
    model_provider {
        bigint id PK
        varchar code
        varchar name
        varchar protocol
        varchar base_url
        varchar api_path
        varchar auth_type
        jsonb extra_headers
        integer timeout_ms
        integer max_retries
        boolean supports_stream
        varchar status
        integer sort_order
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    model_definition {
        bigint id PK
        bigint provider_id FK
        varchar code
        varchar display_name
        varchar upstream_name
        varchar model_type
        integer context_window
        integer max_output_tokens
        numeric input_price_per_1k
        numeric output_price_per_1k
        varchar currency
        boolean is_platform
        boolean is_default
        varchar status
        integer sort_order
        varchar remark
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    model_capability {
        bigint id PK
        bigint model_id FK
        varchar capability
        varchar level
        varchar remark
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    agent_model_config {
        bigint id PK
        bigint tenant_id FK
        bigint agent_id FK
        varchar purpose
        bigint model_id FK
        varchar credential_mode
        bigint user_api_key_id
        numeric temperature
        integer max_output_tokens
        bigint fallback_model_id
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    user_api_key {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        bigint provider_id FK
        varchar key_alias
        text encrypted_key
        varchar key_last4
        integer key_version
        varchar status
        timestamptz last_verified_at
        varchar verify_error
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    model_usage {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        bigint agent_id FK
        bigint conversation_id FK
        bigint message_id FK
        bigint model_id FK
        varchar purpose
        varchar credential_mode
        integer prompt_tokens
        integer completion_tokens
        integer total_tokens
        boolean usage_estimated
        integer latency_ms
        varchar status
        varchar error_code
        varchar request_id
        numeric amount
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }

    model_definition ||--o{ agent_model_config : "model_id"
    model_definition ||--o{ model_capability : "model_id"
    model_provider ||--o{ model_definition : "provider_id"
    model_provider ||--o{ user_api_key : "provider_id"
```

**跨域引用（父表不在本域）**

| 从 | 列 | 到 |
| --- | --- | --- |
| `agent_model_config` | `agent_id` | `agent` |
| `agent_model_config` | `tenant_id` | `tenant` |
| `user_api_key` | `tenant_id` | `tenant` |
| `user_api_key` | `user_id` | `user` |

---

## 8. 媒体域（6 表）

域内关系 **3** 条，指向域外的外键 **7** 条。

```mermaid
erDiagram
    media_asset {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        varchar media_type
        varchar bucket
        varchar object_key
        varchar file_name
        varchar mime_type
        bigint file_size
        varchar checksum
        integer width
        integer height
        integer duration_ms
        varchar source
        varchar status
        integer ref_count
        timestamptz expires_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    media_analysis {
        bigint id PK
        bigint tenant_id FK
        bigint media_id FK
        varchar analysis_type
        bigint model_id FK
        text result_text
        jsonb result_json
        varchar status
        text error_message
        integer latency_ms
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    audio_transcript {
        bigint id PK
        bigint tenant_id FK
        bigint media_id FK
        bigint model_id FK
        varchar language
        text transcript
        jsonb segments
        integer duration_ms
        numeric confidence
        varchar status
        text error_message
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    audio_processing_job {
        bigint id PK
        bigint tenant_id FK
        bigint media_id FK
        varchar job_type
        varchar status
        varchar provider
        integer attempts
        timestamptz started_at
        timestamptz finished_at
        text error_message
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    speech_generation {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        bigint message_id FK
        bigint model_id FK
        varchar voice_code
        text text_content
        bigint output_media_id
        varchar status
        text error_message
        integer latency_ms
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    media_cleanup_task {
        bigint id PK
        bigint tenant_id FK
        bigint media_id FK
        varchar reason
        varchar status
        integer before_count
        integer after_count
        timestamptz execute_at
        timestamptz started_at
        timestamptz finished_at
        text error_message
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }

    media_asset ||--o{ audio_processing_job : "media_id"
    media_asset ||--o{ audio_transcript : "media_id"
    media_asset ||--o{ media_analysis : "media_id"
```

**跨域引用（父表不在本域）**

| 从 | 列 | 到 |
| --- | --- | --- |
| `audio_processing_job` | `tenant_id` | `tenant` |
| `audio_transcript` | `tenant_id` | `tenant` |
| `media_analysis` | `tenant_id` | `tenant` |
| `media_asset` | `tenant_id` | `tenant` |
| `media_asset` | `user_id` | `user` |
| `speech_generation` | `tenant_id` | `tenant` |
| `speech_generation` | `user_id` | `user` |

---

## 9. 渠道预留域（3 表）

域内关系 **1** 条，指向域外的外键 **4** 条。

```mermaid
erDiagram
    channel_capability {
        bigint id PK
        varchar channel_type
        varchar capability
        varchar level
        varchar remark
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    channel_binding {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        varchar channel_type
        varchar external_uid
        varchar status
        timestamptz bound_at
        timestamptz unbind_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    channel_session {
        bigint id PK
        bigint tenant_id FK
        bigint binding_id
        bigint conversation_id FK
        varchar external_chat_id
        timestamptz last_active_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }

    channel_binding ||--o{ channel_session : "binding_id"
```

**跨域引用（父表不在本域）**

| 从 | 列 | 到 |
| --- | --- | --- |
| `channel_binding` | `tenant_id` | `tenant` |
| `channel_binding` | `user_id` | `user` |
| `channel_session` | `conversation_id` | `conversation` |
| `channel_session` | `tenant_id` | `tenant` |

---

## 10. 商业化域（7 表）

域内关系 **1** 条，指向域外的外键 **6** 条。

```mermaid
erDiagram
    subscription_plan {
        bigint id PK
        varchar code
        varchar name
        integer tier
        numeric price_monthly
        numeric price_yearly
        varchar currency
        bigint monthly_token_quota
        bigint storage_quota_bytes
        integer knowledge_doc_limit
        integer agent_limit
        jsonb features
        varchar status
        integer sort_order
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    billing_rule {
        bigint id PK
        varchar code
        varchar name
        varchar rule_type
        bigint model_id FK
        varchar plan_code
        varchar unit
        numeric unit_price
        varchar currency
        timestamptz effective_from
        timestamptz effective_to
        integer priority
        varchar status
        varchar remark
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    credit_rule {
        bigint id PK
        varchar code
        varchar name
        varchar trigger_event
        bigint amount
        bigint max_per_period
        varchar period
        varchar status
        timestamptz effective_from
        timestamptz effective_to
        varchar remark
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    quota_account {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        varchar quota_type
        bigint total_granted
        bigint used_amount
        bigint reserved_amount
        bigint available_amount
        timestamptz period_start
        timestamptz period_end
        bigint storage_used_bytes
        bigint storage_quota_bytes
        varchar status
        bigint version_no
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    quota_transaction {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        bigint account_id FK
        varchar quota_type
        varchar tx_type
        bigint amount
        bigint balance_after
        varchar idempotency_key
        varchar ref_type
        bigint ref_id
        varchar remark
        bigint operator_id
        timestamptz created_at
    }
    entitlement {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        varchar plan_code
        varchar entitlement_key
        jsonb entitlement_value
        varchar source
        timestamptz effective_from
        timestamptz effective_to
        varchar status
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    subscription {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        bigint plan_id FK
        varchar plan_code
        varchar status
        varchar billing_cycle
        timestamptz current_period_start
        timestamptz current_period_end
        boolean auto_renew
        timestamptz cancelled_at
        varchar cancel_reason
        varchar payment_channel
        varchar external_order_id
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }

    subscription_plan ||--o{ subscription : "plan_id"
```

**跨域引用（父表不在本域）**

| 从 | 列 | 到 |
| --- | --- | --- |
| `entitlement` | `tenant_id` | `tenant` |
| `entitlement` | `user_id` | `user` |
| `quota_account` | `tenant_id` | `tenant` |
| `quota_account` | `user_id` | `user` |
| `subscription` | `tenant_id` | `tenant` |
| `subscription` | `user_id` | `user` |

---

## 11. 系统与运维域（8 表）

域内关系 **2** 条，指向域外的外键 **6** 条。

```mermaid
erDiagram
    system_config {
        bigint id PK
        varchar config_key
        text config_value
        varchar value_type
        varchar group_name
        varchar description
        boolean is_secret
        boolean editable
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    system_config_history {
        bigint id PK
        varchar config_key
        text old_value
        text new_value
        bigint changed_by FK
        varchar change_reason
        varchar request_id
        timestamptz created_at
    }
    async_job {
        bigint id PK
        bigint tenant_id FK
        varchar job_type
        varchar dedup_key
        jsonb payload
        varchar status
        integer priority
        integer attempts
        integer max_attempts
        timestamptz scheduled_at
        timestamptz started_at
        timestamptz finished_at
        text error_message
        varchar stream_id
        jsonb result
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    job_execution_log {
        bigint id PK
        bigint tenant_id FK
        bigint job_id FK
        integer attempt_no
        varchar worker_id
        varchar status
        timestamptz started_at
        timestamptz finished_at
        integer duration_ms
        text error_message
        varchar stack_digest
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    data_deletion_request {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        varchar scope_type
        varchar reason
        varchar status
        timestamptz requested_at
        timestamptz execute_at
        timestamptz started_at
        timestamptz finished_at
        timestamptz cancelled_at
        jsonb step_status
        text error_message
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    reminder {
        bigint id PK
        bigint tenant_id FK
        bigint user_id FK
        bigint agent_id FK
        bigint conversation_id FK
        varchar title
        text content
        timestamptz remind_at
        varchar repeat_rule
        varchar status
        timestamptz fired_at
        bigint source_message_id FK
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    reminder_execution_log {
        bigint id PK
        bigint tenant_id FK
        bigint reminder_id
        timestamptz planned_at
        timestamptz fired_at
        varchar status
        varchar notify_channel
        bigint message_id FK
        text error_message
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    audit_log {
        bigint id PK
        bigint tenant_id FK
        varchar actor_type
        bigint actor_id FK
        varchar actor_name
        varchar action
        varchar resource_type
        bigint resource_id
        varchar result
        varchar reason
        jsonb detail
        inet ip_address
        varchar user_agent
        varchar request_id
        timestamptz created_at
    }

    async_job ||--o{ job_execution_log : "job_id"
    reminder ||--o{ reminder_execution_log : "reminder_id"
```

**跨域引用（父表不在本域）**

| 从 | 列 | 到 |
| --- | --- | --- |
| `data_deletion_request` | `tenant_id` | `tenant` |
| `data_deletion_request` | `user_id` | `user` |
| `reminder` | `agent_id` | `agent` |
| `reminder` | `tenant_id` | `tenant` |
| `reminder` | `user_id` | `user` |
| `reminder_execution_log` | `tenant_id` | `tenant` |

---

## 12. 被引用热点（外键入度）

| 被引用表 | 入度 | 引用它的表（去重） |
| --- | --- | --- |
| `tenant` | 40 | `agent`, `agent_growth_profile`, `agent_memory`, `agent_model_config`, `agent_persona`, `agent_persona_version`, `agent_setting`, `user`, `audio_processing_job`, `audio_transcript`, `channel_binding`, `channel_message_mapping`, `channel_session`, `conversation`, `conversation_summary`, `data_deletion_request`, `entitlement`, `key_event`, `knowledge_chunk`, `knowledge_document`, `knowledge_embedding`, `knowledge_space`, `media_analysis`, `media_asset`, `memory_confirmation`, `memory_conflict`, `memory_deletion_task`, `memory_retrieval_log`, `memory_source`, `memory_version`, `quota_account`, `reminder`, `reminder_execution_log`, `speech_generation`, `subscription`, `user_api_key`, `user_device`, `user_profile`, `user_session`, `user_setting` |
| `user` | 17 | `agent`, `channel_binding`, `conversation`, `data_deletion_request`, `entitlement`, `media_asset`, `memory_deletion_task`, `quota_account`, `reminder`, `speech_generation`, `subscription`, `user_api_key`, `user_device`, `user_profile`, `user_role`, `user_session`, `user_setting` |
| `agent` | 13 | `agent_growth_profile`, `agent_memory`, `agent_model_config`, `agent_persona`, `agent_persona_version`, `agent_setting`, `conversation`, `key_event`, `knowledge_space`, `memory_confirmation`, `memory_conflict`, `memory_retrieval_log`, `reminder` |
| `conversation` | 4 | `channel_message_mapping`, `channel_session`, `conversation_summary`, `message` |
| `agent_memory` | 4 | `memory_confirmation`, `memory_conflict`, `memory_source`, `memory_version` |
| `media_asset` | 3 | `audio_processing_job`, `audio_transcript`, `media_analysis` |
| `knowledge_space` | 3 | `knowledge_chunk`, `knowledge_document`, `knowledge_embedding` |

`tenant` 的入度是租户隔离的物理体现（PRD §7 第 1 条：业务表必含 `tenant_id`）；`app_user` 的入度集中在「用户拥有的资源」（设备、会话、Agent、额度、订阅）；`conversation` 的入度来自消息、摘要、渠道映射。这三张表是**删除用户时级联范围最长**的路径，阶段 6 的删除任务必须按此顺序展开。

---

## 13. 设计要点核对

| 编号 | 要点 | 落地证据 |
| --- | --- | --- |
| ER-01 | 63 张逻辑表全部有域归属，无孤儿表 | §2–§11 合计 10+5+6+8+4+6+6+3+7+8 = 63 |
| ER-02 | 4 张分区表主键均含分区键 | `message(id,tenant_id)`、`quota_transaction(id,tenant_id)`、`model_usage(id,created_at)`、`audit_log(id,created_at)` |
| ER-03 | 记忆派生表全部指向 `agent_memory` | `memory_source`/`memory_version`/`memory_conflict`/`memory_confirmation`/`memory_retrieval_log` |
| ER-04 | chunk 与 embedding 为 1:0..1（允许已切块未嵌入） | `ux_knowledge_embedding_chunk` 唯一 |
| ER-05 | `agent_growth_profile` 无等级/经验/亲密度字段 | 12 列全为计数与摘要，符合 C6 品牌红线 |
| ER-06 | 渠道三表 V1 恒为空，结构预留 | `channel_capability` 初始化 0 行（V6） |
| ER-07 | 平台级 13 表无 `tenant_id` | 见 DATA_DICTIONARY §0.3 |
| ER-08 | 5 张不可变流水表无 `updated_at` 且禁改 | `quota_transaction`/`audit_log`/`memory_version`/`agent_persona_version`/`system_config_history` |

