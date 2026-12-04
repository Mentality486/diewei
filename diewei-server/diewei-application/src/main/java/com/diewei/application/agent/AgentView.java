package com.diewei.application.agent;

import java.time.Instant;

/**
 * Agent 视图（对应契约 {@code AgentDto}，api_schemas.py:421）。
 *
 * <p>字段顺序刻意与契约一致：这个 record 直接序列化给客户端，顺序对调试时的
 * JSON diff 有用，也避免「同一个对象两个端点字段顺序不同」这种无意义的差异。
 *
 * <p>{@code avatarUrl} 与 {@code shortIntro} 可为 null（契约标 nullable）；
 * {@code modelCode} 与 {@code personaVersion} 也是可选的——一个刚建好、还没配
 * 模型配置的 Agent 可以没有 {@code modelCode}，但正常路径下它一定有默认模型。
 */
public record AgentView(
        Long id,
        String name,
        String avatarUrl,
        String shortIntro,
        String status,
        boolean isDefault,
        long totalMessages,
        Instant lastActiveAt,
        Instant createdAt,
        String modelCode,
        Integer personaVersion) {
}
