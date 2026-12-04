package com.diewei.application.agent;

import java.util.List;

/**
 * 人格视图（契约 {@code PersonaDto}，api_schemas.py:459）。
 *
 * <p>{@code personalityTraits} / {@code behaviorRules} 在库里是 JSON 数组文本，
 * 出口时反序列化成 {@code List<String>}——契约是 {@code string[]}，客户端不该
 * 自己解析 JSON 字符串。
 */
public record PersonaView(
        Long agentId,
        int versionNo,
        String identityText,
        List<String> personalityTraits,
        String backgroundStory,
        String speakingStyle,
        List<String> behaviorRules,
        String greetingText,
        boolean isUserEdited,
        java.time.Instant updatedAt) {
}
