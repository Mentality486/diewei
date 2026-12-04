package com.diewei.api.agent.dto;

import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 创建 Agent 请求（契约 {@code AgentCreateRequest}，api_schemas.py:441）。
 *
 * <p>{@code identityText} / {@code personalityTraits} / {@code greetingText}
 * 是客户端已生成好的<b>人格草稿</b>——契约 :498 明确草稿不落服务端（D-035）。
 *
 * <p>这里只做「长度 / 数量」这类形态校验；「身份与开场白不能同时为空」（1206）
 * 放在应用层，因为它是业务规则而非形态问题，而且建 Agent 与改人格共用同一条规则。
 */
public record AgentCreateRequest(
        @Size(min = 1, max = 32, message = "Agent 名称长度需在 1~32 之间")
        String name,

        @Size(max = 2000, message = "身份设定不能超过 2000 个字符")
        String identityText,

        @Size(max = 8, message = "人格特质最多 8 项")
        List<@Size(max = 32, message = "单项特质不能超过 32 个字符") String> personalityTraits,

        @Size(max = 500, message = "开场白不能超过 500 个字符")
        String greetingText,

        Long avatarMediaId) {
}
