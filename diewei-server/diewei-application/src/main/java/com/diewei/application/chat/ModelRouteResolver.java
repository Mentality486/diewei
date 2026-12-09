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
            ModelDefinition picked = modelDefinitionMapper.findEnabledByCodeForUser(requestedCode, modelType, userId);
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
        String byokBaseUrl = null;
        String byokProtocol = null;
        boolean byok = config != null
                && AgentModelConfig.CREDENTIAL_BYOK.equals(config.getCredentialMode());
        if (byok) {
            ByokCredential credential = resolveByokKey(tenantId, userId, config, definition);
            apiKey = credential.apiKey();
            byokBaseUrl = credential.baseUrl();
            byokProtocol = credential.protocol();
        }

        return new ModelRoute(
                definition.getId(),
                definition.getCode(),
                // upstreamName 可能为空（历史数据），回落 code 而不是发一个空 model 给上游
                definition.getUpstreamName() == null || definition.getUpstreamName().isBlank()
                        ? definition.getCode() : definition.getUpstreamName(),
                toProtocol(byokProtocol != null ? byokProtocol : provider.getProtocol()),
                byokBaseUrl != null ? byokBaseUrl : provider.getBaseUrl(),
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
     * BYOK 凭据：Key 明文 + （自定义服务时）地址与协议。
     *
     * <p>地址与协议跟 Key 一起返回，是因为「用户自定义 OpenAI 兼容服务」这一形态下，
     * 平台供应商行（custom-byok）的 base_url 是空的，真正的地址存在 user_api_key 上。
     * 早先只返回 apiKey，模型就会打到空地址上（D-168）。
     */
    private record ByokCredential(String apiKey, String baseUrl, String protocol) {
    }

    /**
     * BYOK：取用户钥匙并解密。
     *
     * <p>四种失败都要能区分，因为用户看到的提示不同：
     * 没配主密钥（1612，是部署问题）、key 记录不存在（1609，可能已被删）、
     * key 状态不是 ACTIVE（1601，用户自己去修）、解密失败（1601 + 日志）。
     *
     * <p>取钥匙有两种来源：绑定里显式写了 {@code user_api_key_id} 就用它；
     * 没写（用户自建模型时常见的宽松绑定）就按供应商取该用户最近一把 ACTIVE 的钥匙。
     */
    private ByokCredential resolveByokKey(Long tenantId, Long userId,
                                          AgentModelConfig config, ModelDefinition definition) {
        if (!secretCipher.isConfigured()) {
            throw new BizException(ErrorCode.BYOK_NOT_ENABLED,
                    "服务端未配置 AES_MASTER_KEY，自带 Key 功能不可用");
        }
        Long keyId = config.getUserApiKeyId();
        UserApiKey key;
        if (keyId != null) {
            key = userApiKeyMapper.findOwned(keyId, tenantId, userId);
            if (key == null) {
                throw new BizException(ErrorCode.APIKEY_NOT_FOUND);
            }
            // 绑定里的 key 与模型供应商必须匹配：拿 A 供应商的钥匙去调 B 的地址，
            // 结果只会是上游 401（或更糟——把钥匙泄露给了 B）
            if (key.getProviderId() != null && definition.getProviderId() != null
                    && !key.getProviderId().equals(definition.getProviderId())) {
                throw new BizException(ErrorCode.APIKEY_INVALID,
                        "该 Agent 绑定的 Key 与模型供应商不匹配，请重新选择 Key");
            }
        } else {
            key = userApiKeyMapper.findLatestUsableByProvider(tenantId, userId, definition.getProviderId());
            if (key == null) {
                throw new BizException(ErrorCode.APIKEY_NOT_FOUND,
                        "该模型需要你自己的 API Key，请先在「我的 → API Key」添加");
            }
        }
        if (!key.isUsable()) {
            throw new BizException(ErrorCode.APIKEY_INVALID,
                    "该 API Key 状态为 " + key.getStatus() + "，请重新验证");
        }
        String plaintext;
        try {
            plaintext = secretCipher.decrypt(key.getEncryptedKey());
        } catch (RuntimeException e) {
            // 不把异常原文给用户：可能是主密钥轮换过，用户无从处理
            log.error("解密用户 Key 失败 keyId={} tenantId={}：{}",
                    key.getId(), tenantId, e.getMessage());
            throw new BizException(ErrorCode.APIKEY_INVALID, "API Key 无法解密，请重新添加");
        }
        return new ByokCredential(plaintext, key.getBaseUrl(), key.getProtocol());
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
