package com.diewei.application.agent;

import java.math.BigDecimal;

/**
 * 切换模型的入参（契约 {@code ModelSwitchRequest}，api_schemas.py:985）。
 *
 * <p>{@code credentialMode} 为 null 时按 {@code PLATFORM} 处理（与库列默认一致）；
 * 显式 {@code BYOK} 时必须同时给 {@code userApiKeyId}，否则应用层直接抛
 * 1001 而<b>不是</b>让它落库撞 {@code ck_agent_model_byok}——后者是 500。
 *
 * <p>{@code temperature} 只在 CHAT 用途有意义，但契约允许它出现在这个请求里，
 * 所以它会被写进 {@code agent_model_config.temperature}。注意这与
 * {@code agent_setting.temperature} 是两个不同的列：前者是「这个模型这次调用
 * 用的温度」，后者是「这个 Agent 的默认温度」。本批把显式传入的值写到前者，
 * 不传则留 NULL 表示「沿用 agent_setting」。
 */
public record ModelSwitchCommand(
        String modelCode,
        String credentialMode,
        Long userApiKeyId,
        BigDecimal temperature) {
}
