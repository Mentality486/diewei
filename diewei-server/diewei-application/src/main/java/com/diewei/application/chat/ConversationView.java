package com.diewei.application.chat;

import java.time.Instant;

/**
 * 会话视图（对应契约 {@code ConversationDto}）。
 *
 * <p>{@code lastMessagePreview} 是「列表里那一行小字」。截断放在服务层做，
 * 不放前端：否则首页一次要拉 20 条会话的全文，而用户只看得到两行。
 */
public record ConversationView(
        Long id,
        Long agentId,
        String title,
        int messageCount,
        long lastSeq,
        Instant lastMessageAt,
        String lastMessagePreview,
        String status,
        Instant archivedAt,
        Instant createdAt) {
}
