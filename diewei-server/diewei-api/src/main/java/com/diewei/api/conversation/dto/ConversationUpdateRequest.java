package com.diewei.api.conversation.dto;

import jakarta.validation.constraints.Size;

/**
 * 更新会话（契约 {@code ConversationUpdateRequest}，api_schemas.py:531）。
 *
 * <p>{@code status} 只允许 {@code ACTIVE}——取消归档走 {@code POST /unarchive}，
 * 归档走 {@code POST /archive}。这样 PATCH 无法把会话改到 {@code DELETED}，
 * 删除只能走 DELETE（那里才有 1901 之类的连带规则）。
 */
public record ConversationUpdateRequest(
        @Size(min = 1, max = 100, message = "标题长度需在 1~100 之间")
        String title,

        String status) {
}
