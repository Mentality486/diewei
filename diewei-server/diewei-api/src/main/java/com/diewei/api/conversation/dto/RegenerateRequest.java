package com.diewei.api.conversation.dto;

import jakarta.validation.constraints.Size;

/**
 * 重新生成（契约 {@code RegenerateRequest}，api_schemas.py:606）。
 *
 * <p>{@code idempotencyKey} 在 body 里是契约允许的，但实际生效的是请求头里的
 * {@code Idempotency-Key}——头优先，body 里的作为兼容兜底（老客户端可能只传 body）。
 */
public record RegenerateRequest(
        String modelCode,

        @Size(max = 64, message = "idempotencyKey 不能超过 64 个字符")
        String idempotencyKey) {
}
