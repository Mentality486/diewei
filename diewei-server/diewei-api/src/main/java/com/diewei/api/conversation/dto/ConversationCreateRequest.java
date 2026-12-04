package com.diewei.api.conversation.dto;

import jakarta.validation.constraints.Size;

/**
 * 新建会话（契约 {@code ConversationCreateRequest}，api_schemas.py:527）。
 *
 * <p>{@code title} 不传时由应用层填「新对话」（库里的 DEFAULT 也一致，
 * 但应用层显式填能保证返回值与落库值同一个来源）。
 */
public record ConversationCreateRequest(
        Long agentId,

        @Size(max = 100, message = "标题不能超过 100 个字符")
        String title) {
}
