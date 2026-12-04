package com.diewei.application.agent;

import java.math.BigDecimal;
import java.util.List;

/**
 * 可用模型视图（对应契约 {@code ModelDto}，api_schemas.py:902）。
 *
 * <p>字段顺序与契约逐字一致，便于 JSON diff。
 *
 * <p>{@code credentialMode} 的三态是契约 {@code PLATFORM|BYOK|BOTH}
 * （注意<b>库上只有前两个</b>，{@code agent_model_config.ck_agent_model_cred}
 * 限定 {@code PLATFORM}/{@code BYOK}）。这里的 {@code BOTH} 只在
 * {@code GET /models} 这个「能力宣告」语境下出现，意思是
 * 「平台额度可用，且该供应商下有用户自己的 ACTIVE key」；而
 * {@code agent_model_config} 里必须二选一，因为一次真实调用只能花一方的钱。
 */
public record ModelView(
        Long id,
        String code,
        String displayName,
        String providerCode,
        String modelType,
        Integer contextWindow,
        Integer maxOutputTokens,
        List<ModelCapabilityView> capabilities,
        BigDecimal inputPricePer1k,
        BigDecimal outputPricePer1k,
        String currency,
        boolean isDefault,
        String credentialMode) {
}
