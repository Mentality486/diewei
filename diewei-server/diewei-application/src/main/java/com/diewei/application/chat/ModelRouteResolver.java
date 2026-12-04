package com.diewei.application.chat;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.port.SecretCipher;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.domain.agent.mapper.AgentModelConfigMapper;
import com.diewei.domain.model.entity.ModelDefinition;
import com.diewei.domain.model.entity.ModelProvider;
import com.diewei.domain.model.entity.UserApiKey;
import com.diewei.domain.model.mapper.ModelDefinitionMapper;
import com.diewei.domain.model.mapper.ModelProviderMapper;
import com.diewei.domain.model.mapper.UserApiKeyMapper;
import com.diewei.gateway.provider.ModelProviderAdapter;
import com.diewei.gateway.route.ModelRoute;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 把「Agent 的 CHAT 用途绑定」解析成一条可执行的路由。
 *
 * <p><b>为什么单独一个类</b>：这条链路有四个数据源（{@code agent_model_config}
 * → {@code model_definition} → {@code model_provider} → 可能的
 * {@code user_api_key}），还要处理「没配就回落默认」「BYOK 但 key 失效」
 * 「供应商被停用」这些分支。塞进 {@link ChatService} 会让那个类的主要
 * 职责（对话编排）被稀释，也让「同步回复」和「SSE」两处重复实现这段逻辑。
 *
 * <p><b>为什么每次对话都重新解析而不缓存</b>：用户切模型、改 Key、管理员停用
 * 供应商都要求「下一次对话立刻生效」。缓存需要一个失效广播，而这张表的数据量
 * 是「每用户几个 Agent」，两次索引命中远比维护缓存一致性便宜。
 */
@Component
public class ModelRouteResolver {

    private static final Logger log = LoggerFactory.getLogger(ModelRouteResolver.class);

    /** 库的协议值是 {@code OPENAI_COMPATIBLE}，Java 枚举是 {@code OPENAI}（D-085）。 */
    private static final String DB_OPENAI_COMPATIBLE = "OPENAI_COMPATIBLE";
    private static final String DB_ANTHROPIC = "ANTHROPIC";
    private static final String DB_GEMINI = "GEMINI";

    private final AgentModelConfigMapper modelConfigMapper;
    private final ModelDefinitionMapper modelDefinitionMapper;
    private final ModelProviderMapper modelProviderMapper;
    private final UserApiKeyMapper userApiKeyMapper;
    private final SecretCipher secretCipher;

    public ModelRouteResolver(AgentModelConfigMapper modelConfigMapper,
                              ModelDefinitionMapper modelDefinitionMapper,
                              ModelProviderMapper modelProviderMapper,
                              UserApiKeyMapper userApiKeyMapper,
                              SecretCipher secretCipher) {
        this.modelConfigMapper = modelConfigMapper;
        this.modelDefinitionMapper = modelDefinitionMapper;
        this.modelProviderMapper = modelProviderMapper;
        this.userApiKeyMapper = userApiKeyMapper;
        this.secretCipher = secretCipher;
    }

    /**
     * 解析该 Agent 的 CHAT 路由。
     *
     * @param requestedCode 请求里点名的模型 code，null 表示用 Agent 的绑定
     * @return 可直接交给 {@code ModelGateway} 的路由
     * @throws BizException 1604 模型不可用 / 1609 Key 不存在 / 1601 Key 不可用
     */
    public ModelRoute resolve(Long tenantId, Long userId, Long agentId, String requestedCode) {
        return resolveForPurpose(tenantId, userId, agentId, AgentModelConfig.PURPOSE_CHAT, requestedCode);
    }

    /**
     * 解析某个用途的路由（第 6 批新增：记忆抽取走 {@code MEMORY_EXTRACT}，向量化走
     * {@code EMBEDDING}）。
     *
     * <p><b>为什么不是新加一个方法各自复制一遍</b>：四源链路的顺序、BYOK 的四道闸、
     * 协议映射与额外请求头解析，任何一处复制出来都会在下次改规则时漏改一边。
     * 所以把「用哪个用途的绑定」变成参数，其余逻辑完全共用。
     *
     * <p><b>为什么 {@code purpose} 要映射成 {@code model_type}</b>：{@code agent_model_config}
     * 的用途有 6 种，而 {@code model_definition.model_type} 只有 5 种——{@code SUMMARY}
     * 与 {@code MEMORY_EXTRACT} 本质都是对话模型，库里没有这两个类型。
     * 这个映射与 {@code ModelService.PURPOSE_MODEL_TYPE} 必须一致，两处都写死是为了
     * 不让 application 内部的两个包互相依赖（AR 规则只约束分层，不约束包间，但保持单向更清晰）。
     *
     * @param purpose 用途，见 {@link AgentModelConfig}
     */
    public ModelRoute resolveForPurpose(Long tenantId, Long userId, Long agentId,
                                        String purpose, String requestedCode) {
        AgentModelConfig config =
                modelConfigMapper.findByPurpose(tenantId, agentId, purpose);
        String modelType = modelTypeOfPurpose(purpose);

        Long modelId;
        if (requestedCode != null && !requestedCode.isBlank()) {
            // 用户显式点名：按 code 找「可用」模型。findUsableByCode 只认平台模型，
            // BYOK 场景要另一条路（findEnabledByCode 不限 is_platform）
            ModelDefinition picked = config != null && AgentModelConfig.CREDENTIAL_BYOK.equals(config.getCredentialMode())
                    ? modelDefinitionMapper.findEnabledByCode(requestedCode, modelType)
                    : modelDefinitionMapper.findUsableByCode(requestedCode, modelType);
            if (picked == null) {
                throw new BizException(ErrorCode.MODEL_NOT_AVAILABLE,
                        "模型 " + requestedCode + " 不可用");
            }
            modelId = picked.getId();
        } else if (config != null && config.getModelId() != null) {
            modelId = config.getModelId();
        } else {
            ModelDefinition fallback = modelDefinitionMapper.findDefaultByType(modelType);
            if (fallback == null) {
                throw new BizException(ErrorCode.MODEL_NOT_AVAILABLE,
                        ModelDefinition.TYPE_CHAT.equals(modelType)
                                ? "平台未配置默认对话模型"
                                : "平台未配置默认的 " + modelType + " 模型");
            }
            modelId = fallback.getId();
        }

        ModelDefinition definition = modelDefinitionMapper.findById(modelId);
        if (definition == null) {
            throw new BizException(ErrorCode.MODEL_NOT_AVAILABLE, "模型记录不存在");
        }
        if (!ModelDefinition.STATUS_ENABLED.equals(definition.getStatus())) {
            throw new BizException(ErrorCode.MODEL_NOT_AVAILABLE,
                    "模型 " + definition.getCode() + " 已停用");
        }

        ModelProvider provider = modelProviderMapper
                .listByIds(List.of(definition.getProviderId()))
                .stream().findFirst()
                .orElseThrow(() -> new BizException(ErrorCode.MODEL_NOT_AVAILABLE, "模型供应商不存在"));
        if (!ModelProvider.STATUS_ENABLED.equals(provider.getStatus())) {
            throw new BizException(ErrorCode.MODEL_NOT_AVAILABLE,
                    "供应商 " + provider.getCode() + " 已停用");
        }

        String apiKey = null;
        boolean byok = config != null
                && AgentModelConfig.CREDENTIAL_BYOK.equals(config.getCredentialMode());
        if (byok) {
            apiKey = resolveByokKey(tenantId, userId, config);
        }

        return new ModelRoute(
                definition.getId(),
                definition.getCode(),
                // upstreamName 可能为空（历史数据），回落 code 而不是发一个空 model 给上游
                definition.getUpstreamName() == null || definition.getUpstreamName().isBlank()
                        ? definition.getCode() : definition.getUpstreamName(),
                toProtocol(provider.getProtocol()),
                provider.getBaseUrl(),
                provider.getApiPath(),
                provider.getAuthType(),
                apiKey,
                provider.getTimeoutMs() == null ? 120_000 : provider.getTimeoutMs(),
                provider.getMaxRetries() == null ? 2 : provider.getMaxRetries(),
                Boolean.TRUE.equals(provider.getSupportsStream()),
                extraHeadersOf(provider),
                // D-091：凭据模式随路由走，它决定这次调用花谁的钱。
                // 备用模型不单独判断——备用模型也是按同一个 purpose 的绑定解析出来的，
                // 是 BYOK 就是用户付、是平台模型就是平台付。
                byok ? ModelRoute.MODE_BYOK : ModelRoute.MODE_PLATFORM);
    }

    /**
     * BYOK：取用户钥匙并解密。
     *
     * <p>四种失败都要能区分，因为用户看到的提示不同：
     * 没配主密钥（1612，是部署问题）、key 记录不存在（1609，可能已被删）、
     * key 状态不是 ACTIVE（1601，用户自己去修）、解密失败（1601 + 日志）。
     */
    private String resolveByokKey(Long tenantId, Long userId, AgentModelConfig config) {
        if (!secretCipher.isConfigured()) {
            throw new BizException(ErrorCode.BYOK_NOT_ENABLED,
                    "服务端未配置 AES_MASTER_KEY，自带 Key 功能不可用");
        }
        Long keyId = config.getUserApiKeyId();
        if (keyId == null) {
            // 理论上 ck_agent_model_byok 挡住了，这里是防御：配置被人绕过时不静默降级
            throw new BizException(ErrorCode.APIKEY_NOT_FOUND, "该 Agent 未绑定有效的 API Key");
        }
        UserApiKey key = userApiKeyMapper.findOwned(keyId, tenantId, userId);
        if (key == null) {
            throw new BizException(ErrorCode.APIKEY_NOT_FOUND);
        }
        if (!key.isUsable()) {
            throw new BizException(ErrorCode.APIKEY_INVALID,
                    "该 API Key 状态为 " + key.getStatus() + "，请重新验证");
        }
        try {
            return secretCipher.decrypt(key.getEncryptedKey());
        } catch (RuntimeException e) {
            // 不把异常原文给用户：可能是主密钥轮换过，用户无从处理
            log.error("解密用户 Key 失败 keyId={} tenantId={}：{}",
                    keyId, tenantId, e.getMessage());
            throw new BizException(ErrorCode.APIKEY_INVALID, "API Key 无法解密，请重新添加");
        }
    }

    /**
     * 用途 → 模型类型。
     *
     * <p>6 个用途里只有 4 个能一一对应；{@code SUMMARY} 与 {@code MEMORY_EXTRACT}
     * 在库里<b>没有</b>对应的 {@code model_type}，它们本质都是对话模型
     * （{@code model_definition.ck_model_type} 只有 CHAT/EMBEDDING/ASR/TTS/VISION）。
     * 映射成 CHAT 而不是新造类型：造类型要改 CHECK 约束、要重导 V4、要让运营重新录种子，
     * 而「摘要与记忆抽取用对话模型」这个事实不会变。
     *
     * <p>{@code VISION} 用途不存在——视觉是 CHAT 模型的一种能力（{@code model_capability}），
     * 不是独立用途，见 D-077。
     */
    private static String modelTypeOfPurpose(String purpose) {
        if (purpose == null) {
            return ModelDefinition.TYPE_CHAT;
        }
        return switch (purpose) {
            case AgentModelConfig.PURPOSE_EMBEDDING -> ModelDefinition.TYPE_EMBEDDING;
            case AgentModelConfig.PURPOSE_ASR -> ModelDefinition.TYPE_ASR;
            case AgentModelConfig.PURPOSE_TTS -> ModelDefinition.TYPE_TTS;
            // CHAT / SUMMARY / MEMORY_EXTRACT 都走对话模型
            default -> ModelDefinition.TYPE_CHAT;
        };
    }

    private static ModelProviderAdapter.ProviderProtocol toProtocol(String dbProtocol) {
        if (dbProtocol == null) {
            return ModelProviderAdapter.ProviderProtocol.OPENAI;
        }
        return switch (dbProtocol) {
            case DB_OPENAI_COMPATIBLE -> ModelProviderAdapter.ProviderProtocol.OPENAI;
            case DB_ANTHROPIC -> ModelProviderAdapter.ProviderProtocol.ANTHROPIC;
            case DB_GEMINI -> ModelProviderAdapter.ProviderProtocol.GEMINI;
            // 未知协议不猜：猜成 OpenAI 会把请求发到不兼容的地址上，报出来的错
            // 会指向「模型不存在」而不是「协议没接入」，排查方向被带偏
            default -> throw new BizException(ErrorCode.MODEL_NOT_AVAILABLE,
                    "未接入该供应商协议：" + dbProtocol);
        };
    }

    /** {@code extra_headers} 是 jsonb 的 TEXT；解析失败当作没有额外头，不影响主流程。 */
    private static Map<String, String> extraHeadersOf(ModelProvider provider) {
        String raw = provider.getExtraHeaders();
        if (raw == null || raw.isBlank() || "{}".equals(raw.trim())) {
            return Map.of();
        }
        try {
            com.fasterxml.jackson.databind.JsonNode node =
                    JsonSupport.MAPPER.readTree(raw);
            if (node == null || !node.isObject()) {
                return Map.of();
            }
            Map<String, String> headers = new java.util.LinkedHashMap<>();
            node.fields().forEachRemaining(e -> {
                if (e.getValue() != null && !e.getValue().isNull()) {
                    headers.put(e.getKey(), e.getValue().asText());
                }
            });
            return headers;
        } catch (Exception e) {
            log.warn("供应商 {} 的 extra_headers 不是合法 JSON，已忽略", provider.getCode());
            return Map.of();
        }
    }
}
