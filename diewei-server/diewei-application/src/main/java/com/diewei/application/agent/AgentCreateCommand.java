package com.diewei.application.agent;

/**
 * 建 Agent 的入参（来自 {@code AgentCreateRequest}，api_schemas.py:441）。
 *
 * <p>{@code identityText} / {@code personalityTraits} / {@code greetingText}
 * 是「客户端已经生成好的人格草稿」——契约 :498 原文「创建时人格已由客户端生成好
 * 并一并提交（草稿不落服务端，见 D-035）」。所以这里不是「先建空 Agent 再改人格」，
 * 而是一个事务里把人写全。
 *
 * <p>{@code personalityTraits} 用 {@code List<String>}，落库时由应用层序列化成
 * JSON 数组文本写进 TEXT 列。空列表与 null 等价处理（都当「没写」）。
 */
public record AgentCreateCommand(
        String name,
        String identityText,
        java.util.List<String> personalityTraits,
        String greetingText,
        Long avatarMediaId) {
}
