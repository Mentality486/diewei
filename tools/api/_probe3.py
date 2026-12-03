import io, re, sys
sys.path.insert(0, "/home/wangchong/projects/diewei/tools/api")
from api_endpoints import ENDPOINTS

DD = "/home/wangchong/projects/diewei/docs/03-database/DATA_DICTIONARY.md"
txt = io.open(DD, encoding="utf-8").read()
# 表名出现在形如 `### app_user` 或表清单里
tables = set(re.findall(r"^### `?([a-z_][a-z0-9_]{2,})`?\s*$", txt, re.M))
print("字典里的表数：", len(tables))

# 从接口描述里抠出形如 xxx_yyy 的标识符
ident = re.compile(r"\b([a-z][a-z0-9]*(?:_[a-z0-9]+){1,3})\b")
common = {
    "tenant_id", "user_id", "agent_id", "conversation_id", "message_id", "model_id",
    "media_id", "space_id", "document_id", "chunk_id", "account_id", "plan_id",
    "provider_id", "role_id", "job_id", "memory_id", "conflict_id", "request_id",
    "device_id", "token_family_id", "refresh_token_hash", "idempotency_key",
    "dedup_key", "config_key", "config_value", "value_type", "group_name",
    "email_normalized", "display_name", "avatar_media_id", "short_intro",
    "total_messages", "last_active_at", "created_at", "updated_at", "deleted_at",
    "last_message_at", "last_seq", "message_count", "content_format",
    "prompt_tokens", "completion_tokens", "latency_ms", "error_code",
    "part_index", "part_type", "text_content", "usage_type", "summary_text",
    "covered_from_seq", "covered_to_seq", "token_count", "is_active",
    "memory_type", "memory_key", "memory_content", "layer_type", "fact_status",
    "confirmation_status", "source_message_id", "source_type", "is_locked",
    "is_sensitive", "reinforce_count", "last_reinforced_at", "last_accessed_at",
    "version_no", "embedding_model", "expires_at", "source_excerpt", "source_role",
    "extracted_at", "extract_model_id", "extract_job_id", "content_snapshot",
    "change_type", "changed_by", "change_reason", "existing_memory_id",
    "incoming_memory_id", "conflict_type", "existing_content", "incoming_content",
    "resolved_by", "resolved_at", "question_text", "answered_at", "answer_text",
    "event_title", "event_content", "event_date", "importance",
    "query_text", "query_embedding_model", "candidate_count", "selected_count",
    "selected_memory_ids", "top_score", "scope_type", "target_id",
    "range_from_seq", "range_to_seq", "deleted_memory_count",
    "deleted_message_count", "deleted_vector_count", "execute_at",
    "started_at", "finished_at", "error_message", "retry_count", "doc_count",
    "chunk_count", "total_bytes", "file_name", "file_ext", "mime_type",
    "file_size", "content_hash", "parse_error", "indexed_at", "chunk_index",
    "page_from", "page_to", "heading_path", "embedding", "dim", "base_url",
    "api_path", "auth_type", "extra_headers", "timeout_ms", "max_retries",
    "supports_stream", "sort_order", "upstream_name", "context_window",
    "max_output_tokens", "input_price_per_1k", "output_price_per_1k",
    "is_platform", "is_default", "capability", "purpose", "credential_mode",
    "user_api_key_id", "fallback_model_id", "key_alias", "encrypted_key",
    "key_last4", "key_version", "last_verified_at", "verify_error",
    "total_tokens", "usage_estimated", "bucket", "object_key", "checksum",
    "duration_ms", "ref_count", "analysis_type", "result_text", "result_json",
    "audio_transcript", "language", "transcript", "segments", "confidence",
    "job_type", "provider", "attempts", "voice_code", "output_media_id",
    "before_count", "after_count", "reason", "monthly_token_quota",
    "storage_quota_bytes", "knowledge_doc_limit", "agent_limit", "features",
    "rule_type", "plan_code", "unit", "unit_price", "currency",
    "effective_from", "effective_to", "priority", "trigger_event", "amount",
    "max_per_period", "period", "quota_type", "total_granted", "used_amount",
    "reserved_amount", "available_amount", "period_start", "period_end",
    "storage_used_bytes", "tx_type", "balance_after", "ref_type", "ref_id",
    "remark", "operator_id", "subject_hash", "anonymized_at", "entitlement_key",
    "entitlement_value", "source", "status", "billing_cycle",
    "current_period_start", "current_period_end", "auto_renew", "cancelled_at",
    "cancel_reason", "payment_channel", "external_order_id", "is_secret",
    "editable", "old_value", "new_value", "payload", "scheduled_at", "stream_id",
    "result", "attempt_no", "worker_id", "stack_digest", "scope_type",
    "requested_at", "cancelled_at", "step_status", "remind_at", "repeat_rule",
    "fired_at", "planned_at", "notify_channel", "actor_type", "actor_id",
    "actor_name", "action", "resource_type", "resource_id", "detail",
    "ip_address", "user_agent", "email_verified", "failed_login_count",
    "locked_until", "last_login_at", "registered_channel", "password_hash",
    "user_type", "plan_code", "tenant_type", "is_builtin",
    "memory_enabled", "knowledge_enabled", "auto_tts_enabled", "extra_prompt",
    "temperature", "history_message_limit", "identity_text",
    "personality_traits", "background_story", "speaking_style",
    "behavior_rules", "greeting_text", "is_user_edited", "interaction_count",
    "memory_count", "knowledge_doc_count", "familiar_topics", "growth_summary",
    "last_updated_at", "nickname", "preferred_name", "bio", "occupation",
    "timezone", "locale", "theme_mode", "font_scale", "notification_enabled",
    "stream_enabled", "auto_play_tts", "memory_auto_save",
    "memory_confirm_threshold", "context_message_limit", "default_model_id",
    "device_model", "os_version", "app_version", "push_token", "revoked_at",
    "audience", "issued_at", "revoke_reason", "module", "granted_by",
}
suspect = set()
for ep in ENDPOINTS:
    blob = " ".join([ep["summary"], ep["desc"], ep["idem"] or "", ep["perm"] or ""])
    for m in ident.finditer(blob):
        w = m.group(1)
        if w in tables or w in common:
            continue
        if w.startswith(("app_", "user_", "agent_", "memory_", "knowledge_", "media_",
                         "model_", "quota_", "subscription_", "channel_", "system_",
                         "async_", "job_", "data_", "audit_", "reminder", "tenant",
                         "role", "permission", "billing_", "credit_", "entitlement")):
            suspect.add(w)
print()
print("疑似引用了字典里没有的表名：", sorted(suspect))
