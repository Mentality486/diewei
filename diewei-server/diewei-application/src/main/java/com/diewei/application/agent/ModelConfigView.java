package com.diewei.application.agent;

import java.math.BigDecimal;

/**
 * 模型绑定视图（对应契约 {@code ModelConfigDto}，api_schemas.py:962）。
 *
 * <p>{@code modelCode} 是冗余字段：客户端拿到 {@code modelId} 还得再查一次
 * 才能显示模型名。绑定列表本来就要回填它，所以一次批量反查把
 * id → code 映射好，比让客户端维护一份 id/code 表可靠。
 */
public record ModelConfigView(
        String purpose,
        Long modelId,
        String modelCode,
        String credentialMode,
        Long userApiKeyId,
        BigDecimal temperature,
        Integer maxOutputTokens,
        Long fallbackModelId) {
}
