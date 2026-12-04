package com.diewei.application.chat;

import java.time.Instant;
import java.util.List;

/**
 * 消息视图（对应契约 {@code MessageDto}）。
 *
 * <p>{@code finishedAt} 用 {@code updated_at}：消息从 PENDING 走到 COMPLETED
 * 只写一次 {@code updated_at}，所以它等价于「结束时刻」。库里没有独立的
 * {@code finished_at} 列——不为了一个展示字段加列。
 */
public record MessageView(
        Long id,
        Long conversationId,
        long seq,
        String role,
        String status,
        String content,
        String contentFormat,
        List<MessagePartView> parts,
        String modelCode,
        Integer promptTokens,
        Integer completionTokens,
        Integer latencyMs,
        String errorCode,
        Instant createdAt,
        Instant finishedAt) {
}
