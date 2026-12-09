package com.diewei.application.chat;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.RequestIdHolder;
import com.diewei.common.port.SecretCipher;
import com.diewei.domain.agent.mapper.AgentModelConfigMapper;
import com.diewei.domain.model.entity.ModelProvider;
import com.diewei.domain.model.entity.UserApiKey;
import com.diewei.domain.model.mapper.ModelProviderMapper;
import com.diewei.domain.model.mapper.UserApiKeyMapper;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.mapper.AuditLogMapper;
import com.diewei.gateway.ModelGateway;
import com.diewei.gateway.route.ModelRoute;
import com.diewei.gateway.provider.ModelProviderAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 用户自带 Key（BYOK）的增删查与连通性测试。
 *
 * <p><b>明文永远不出这个类</b>：入参的 {@code apiKey} 在 {@link #create} 里
 * 立刻被加密，之后只在 {@link #test} 内部为了「发一次请求验证」而被解开，
 * 解开的字符串不落任何日志、不进任何返回对象。响应里只有 {@code masked}
 * （前缀 + {@code key_last4}）。
 *
 * <p><b>状态词表的差异（D-088）</b>：库的 {@code ck_user_api_key_status} 是
 * {@code ACTIVE/INVALID/DISABLED}，契约 {@code ApiKeyDto.status} 是
 * {@code UNVERIFIED/VERIFIED/INVALID}。两者不在同一维度：库里 ACTIVE 只表示
 * 「没被停用」，不表示「已验证过」。所以出口做映射——有 {@code last_verified_at}
 * 的 ACTIVE 报 {@code VERIFIED}，没有的报 {@code UNVERIFIED}。不改库也不改契约，
 * 因为改任一方都要动已交付的迁移或四份生成产物。
 */
@Service
public class ApiKeyService {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyService.class);

    /** 单用户单供应商最多几个 Key：够切换测试用，也挡得住刷库。 */
    private static final int MAX_KEYS_PER_PROVIDER = 5;
    /** 明文最短长度：短于此几乎不可能是真 Key，多半是手滑。 */
    private static final int MIN_KEY_LENGTH = 8;
    /** 明文最长：防止有人把整段 PEM 或配置文件贴进来。 */
    private static final int MAX_KEY_LENGTH = 512;
    /** label 上限（列是 VARCHAR(64)）。 */
    private static final int MAX_LABEL_LENGTH = 64;

    public static final String CONTRACT_UNVERIFIED = "UNVERIFIED";
    public static final String CONTRACT_VERIFIED = "VERIFIED";
    public static final String CONTRACT_INVALID = "INVALID";

    /** 自定义 OpenAI 兼容服务的供应商 code（V15 种子行）。 */
    public static final String CUSTOM_PROVIDER_CODE = "custom-byok";
    /** 自定义服务当前支持的协议。 */
    public static final String CUSTOM_PROTOCOL = "OPENAI_COMPATIBLE";
    private static final int MAX_BASE_URL_LENGTH = 500;

    private final UserApiKeyMapper userApiKeyMapper;
    private final ModelProviderMapper modelProviderMapper;
    private final AgentModelConfigMapper agentModelConfigMapper;
    private final SecretCipher secretCipher;
    private final ModelGateway modelGateway;
    private final AuditLogMapper auditLogMapper;
    private final Clock clock;

    public ApiKeyService(UserApiKeyMapper userApiKeyMapper,
                         ModelProviderMapper modelProviderMapper,
                         AgentModelConfigMapper agentModelConfigMapper,
                         SecretCipher secretCipher,
                         ModelGateway modelGateway,
                         AuditLogMapper auditLogMapper,
                         Clock clock) {
        this.userApiKeyMapper = userApiKeyMapper;
        this.modelProviderMapper = modelProviderMapper;
        this.agentModelConfigMapper = agentModelConfigMapper;
        this.secretCipher = secretCipher;
        this.modelGateway = modelGateway;
        this.auditLogMapper = auditLogMapper;
        this.clock = clock;
    }

    /** 列表项。{@code masked} 由 {@code key_last4} 拼出，库里没有任何可还原的明文片段。 */
    public record ApiKeyView(Long id, String providerCode, String keyAlias, String masked,
                             String status, Instant lastVerifiedAt, String verifyError,
                             Instant createdAt, String baseUrl, String protocol) {
    }

    public record ApiKeyTestResult(String status, Long latencyMs, List<String> models,
                                   String message) {
    }

    /** 列出当前用户的全部 Key。 */
    public List<ApiKeyView> list(Long tenantId, Long userId) {
        List<UserApiKey> keys = userApiKeyMapper.listOfUser(tenantId, userId);
        if (keys.isEmpty()) {
            return List.of();
        }
        Map<Long, String> providerCodes = providerCodesOf(keys);
        List<ApiKeyView> views = new ArrayList<>(keys.size());
        for (UserApiKey key : keys) {
            views.add(toView(key, providerCodes.get(key.getProviderId())));
        }
        return views;
    }

    /**
     * 新增 Key。
     *
     * <p>校验顺序是有讲究的：先查「加密能力是否就绪」（1612），再查供应商是否存在
     * （1610），再查明文格式（1001），最后查重复（1608）。反过来做的话，
     * 一个没配 {@code AES_MASTER_KEY} 的部署会先告诉用户「你的 Key 格式不对」，
     * 而真正的原因是服务端没配密钥。
     */
    @Transactional
    public ApiKeyView create(Long tenantId, Long userId, String providerCode,
                             String rawApiKey, String label, String rawBaseUrl) {
        if (!secretCipher.isConfigured()) {
            throw new BizException(ErrorCode.BYOK_NOT_ENABLED,
                    "服务端未配置 AES_MASTER_KEY，暂时无法保存自带 Key");
        }
        // 自定义服务：baseUrl 非空即走自定义分支，供应商固定为 custom-byok
        String baseUrl = normalizeBaseUrl(rawBaseUrl);
        ModelProvider modelProvider;
        String provider;
        if (baseUrl != null) {
            modelProvider = modelProviderMapper.findByCode(CUSTOM_PROVIDER_CODE);
            if (modelProvider == null) {
                throw new BizException(ErrorCode.BYOK_NOT_ENABLED,
                        "自定义服务尚未初始化（缺少 " + CUSTOM_PROVIDER_CODE + " 供应商），请联系管理员");
            }
            provider = CUSTOM_PROVIDER_CODE;
        } else {
            provider = requireText(providerCode, "provider");
            modelProvider = modelProviderMapper.findByCode(provider);
            if (modelProvider == null) {
                throw new BizException(ErrorCode.PROVIDER_NOT_FOUND, "供应商不存在：" + provider);
            }
        }
        String plaintext = rawApiKey == null ? "" : rawApiKey.trim();
        if (plaintext.length() < MIN_KEY_LENGTH || plaintext.length() > MAX_KEY_LENGTH) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "API Key 长度应在 " + MIN_KEY_LENGTH + "~" + MAX_KEY_LENGTH + " 之间");
        }
        if (userApiKeyMapper.countActiveByProvider(tenantId, userId, modelProvider.getId())
                >= MAX_KEYS_PER_PROVIDER) {
            throw new BizException(ErrorCode.APIKEY_DUPLICATE,
                    "该供应商下最多保存 " + MAX_KEYS_PER_PROVIDER + " 个 Key");
        }

        String alias = label == null || label.isBlank()
                ? defaultAlias(provider, plaintext)
                : label.trim();
        if (alias.length() > MAX_LABEL_LENGTH) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "别名长度不能超过 " + MAX_LABEL_LENGTH);
        }
        if (userApiKeyMapper.countByAlias(tenantId, userId, modelProvider.getId(), alias) > 0) {
            throw new BizException(ErrorCode.APIKEY_DUPLICATE, "同名 Key 已存在：" + alias);
        }

        UserApiKey entity = new UserApiKey();
        entity.setTenantId(tenantId);
        entity.setUserId(userId);
        entity.setProviderId(modelProvider.getId());
        entity.setKeyAlias(alias);
        entity.setBaseUrl(baseUrl);
        entity.setProtocol(baseUrl == null ? null : CUSTOM_PROTOCOL);
        entity.setEncryptedKey(secretCipher.encrypt(plaintext));
        entity.setKeyLast4(last4(plaintext));
        entity.setKeyVersion(1);
        // 新建即 UNVERIFIED 语义：库里用 ACTIVE 表达「未停用」，是否验证过看 last_verified_at
        entity.setStatus(UserApiKey.STATUS_ACTIVE);
        userApiKeyMapper.insert(entity);

        // 审计只记 hint（别名 + 后四位），绝不记明文
        audit(tenantId, userId, "apikey.create", entity.getId(),
                Map.of("providerCode", provider, "alias", alias, "keyHint", "****" + last4(plaintext)));

        UserApiKey saved = userApiKeyMapper.findOwned(entity.getId(), tenantId, userId);
        return toView(saved == null ? entity : saved, provider);
    }

    /**
     * 删除 Key。
     *
     * <p>软删之后必须把引用它的 {@code agent_model_config} 一并降级回平台凭据，
     * 否则那些 Agent 会带着一个指向已删 Key 的 {@code credential_mode='BYOK'}，
     * 下一次对话就 1609——而用户刚删完 Key，最不该看到的就是「Key 不存在」。
     */
    @Transactional
    public void delete(Long tenantId, Long userId, Long id) {
        UserApiKey key = userApiKeyMapper.findOwned(id, tenantId, userId);
        if (key == null) {
            throw new BizException(ErrorCode.APIKEY_NOT_FOUND);
        }
        Instant now = clock.instant();
        userApiKeyMapper.softDelete(id, tenantId, userId, now);
        int detached = agentModelConfigMapper.detachApiKey(tenantId, id, now);
        audit(tenantId, userId, "apikey.delete", id,
                Map.of("keyHint", "****" + (key.getKeyLast4() == null ? "" : key.getKeyLast4()),
                        "detachedConfigs", detached));
    }

    /**
     * 连通性测试。
     *
     * <p>探活打供应商的 {@code /models} 而不是发一次 1 token 的对话：
     * 后者会真的计费，且对推理模型可能触发长时间思考——用户点一下「测试」
     * 等 30 秒还得付钱，是不可接受的。
     *
     * <p>三种结果的区别很重要（契约 {@code ApiKeyTestResult.status}）：
     * {@code UNREACHABLE} 时<b>不改库里的状态</b>——网络问题不代表 Key 失效，
     * 改错了会让用户在一个好的 Key 上反复排查。
     */
    @Transactional
    public ApiKeyTestResult test(Long tenantId, Long userId, Long id) {
        if (!secretCipher.isConfigured()) {
            throw new BizException(ErrorCode.BYOK_NOT_ENABLED);
        }
        UserApiKey key = userApiKeyMapper.findOwned(id, tenantId, userId);
        if (key == null) {
            throw new BizException(ErrorCode.APIKEY_NOT_FOUND);
        }
        ModelProvider provider = key.getProviderId() != null
                ? modelProviderMapper.findById(key.getProviderId())
                : modelProviderMapper.findByCode(CUSTOM_PROVIDER_CODE);
        if (provider == null) {
            throw new BizException(ErrorCode.PROVIDER_NOT_FOUND);
        }

        String plaintext;
        try {
            plaintext = secretCipher.decrypt(key.getEncryptedKey());
        } catch (RuntimeException e) {
            // 解密失败：可能是主密钥轮换过。明确告诉用户要重新添加，
            // 而不是含糊地报「Key 无效」让他去供应商后台白折腾
            markInvalid(key, tenantId, "无法解密，请重新添加");
            return new ApiKeyTestResult(CONTRACT_INVALID, null, List.of(),
                    "无法解密已保存的 Key（服务端主密钥可能已更换），请重新添加");
        }

        // 探活只需要「地址 + 钥匙」，与具体模型无关：用户此刻还没选模型，
        // 硬造一个 modelId 会让日志与熔断桶里出现一个不存在的模型
        ModelRoute probeRoute = new ModelRoute(null, provider.getCode(), provider.getCode(),
                protocolOf(key.getProtocol() != null ? key.getProtocol() : provider.getProtocol()),
                key.getBaseUrl() != null ? key.getBaseUrl() : provider.getBaseUrl(),
                provider.getApiPath(),
                provider.getAuthType(), plaintext,
                provider.getTimeoutMs() == null ? 10_000 : Math.min(provider.getTimeoutMs(), 10_000),
                0, provider.getSupportsStream() != null && provider.getSupportsStream(),
                parseHeaders(provider.getExtraHeaders()),
                ModelRoute.MODE_BYOK);
        ModelProviderAdapter.CapabilityProbe probe = modelGateway.probe(probeRoute);
        Instant now = clock.instant();

        String contractStatus;
        switch (probe.status()) {
            case VERIFIED -> {
                contractStatus = CONTRACT_VERIFIED;
                userApiKeyMapper.markVerified(id, tenantId, now);
            }
            case INVALID -> {
                contractStatus = CONTRACT_INVALID;
                userApiKeyMapper.markInvalid(id, tenantId, now, abbreviate(probe.message()));
            }
            case UNREACHABLE -> {
                contractStatus = "UNREACHABLE";
                // 不改状态：网络/上游故障不代表 Key 坏了
            }
            default -> contractStatus = CONTRACT_UNVERIFIED;
        }
        audit(tenantId, userId, "apikey.test", id,
                Map.of("result", contractStatus,
                        "latencyMs", probe.latencyMs(),
                        "modelCount", probe.models() == null ? 0 : probe.models().size()));
        return new ApiKeyTestResult(contractStatus, probe.latencyMs(),
                probe.models() == null ? List.of() : probe.models(),
                abbreviate(probe.message()));
    }

    /** 供应商 code 列表，供创建时的下拉提示（契约里没有端点，前端可读 GET /models）。 */
    public List<String> providerCodes() {
        return modelProviderMapper.listEnabled().stream().map(ModelProvider::getCode).toList();
    }

    private void markInvalid(UserApiKey key, Long tenantId, String reason) {
        userApiKeyMapper.markInvalid(key.getId(), tenantId, clock.instant(), reason);
    }

    private Long providerIdOf(UserApiKey key) {
        return key.getProviderId();
    }

    private Map<Long, String> providerCodesOf(List<UserApiKey> keys) {
        List<Long> ids = keys.stream().map(UserApiKey::getProviderId).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> map = new LinkedHashMap<>();
        for (ModelProvider p : modelProviderMapper.listByIds(ids)) {
            map.put(p.getId(), p.getCode());
        }
        return map;
    }

    private static ApiKeyView toView(UserApiKey key, String providerCode) {
        return new ApiKeyView(
                key.getId(),
                providerCode,
                key.getKeyAlias(),
                mask(key.getKeyLast4()),
                contractStatusOf(key),
                key.getLastVerifiedAt(),
                key.getVerifyError(),
                key.getCreatedAt(),
                key.getBaseUrl(),
                key.getProtocol());
    }

    /**
     * 规范化自定义服务地址（D-168）：只接受 http/https、去掉尾部斜杠、限长。
     *
     * <p>不做「必须以 /v1 结尾」这种猜测：有的兼容服务根路径就是 /v1，有的
     * 把前缀放在网关后面；猜错只会把请求发到 404，用户却以为是 Key 无效。
     */
    static String normalizeBaseUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String url = raw.trim();
        if (url.length() > MAX_BASE_URL_LENGTH) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "服务地址不能超过 " + MAX_BASE_URL_LENGTH + " 个字符");
        }
        String lower = url.toLowerCase(java.util.Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "服务地址必须以 http:// 或 https:// 开头");
        }
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        if (url.length() <= "https://".length()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "服务地址不完整");
        }
        return url;
    }

    /**
     * 库状态 → 契约状态（D-088）。
     *
     * <p>{@code DISABLED} 在契约里没有对应值，报 {@code INVALID} 是最接近的：
     * 两者对客户端的效果都是「这个 Key 现在不能用」。
     */
    static String contractStatusOf(UserApiKey key) {
        if (UserApiKey.STATUS_INVALID.equals(key.getStatus())
                || UserApiKey.STATUS_DISABLED.equals(key.getStatus())) {
            return CONTRACT_INVALID;
        }
        return key.getLastVerifiedAt() == null ? CONTRACT_UNVERIFIED : CONTRACT_VERIFIED;
    }

    /** 掩码：库里只有后四位，所以只能给出 {@code ****abcd} 这种形态。 */
    static String mask(String last4) {
        return last4 == null || last4.isEmpty() ? "****" : "****" + last4;
    }

    private static String last4(String plaintext) {
        return plaintext.length() <= 4 ? plaintext : plaintext.substring(plaintext.length() - 4);
    }

    private static String defaultAlias(String provider, String plaintext) {
        String alias = provider + "-" + last4(plaintext);
        return alias.length() > MAX_LABEL_LENGTH ? alias.substring(0, MAX_LABEL_LENGTH) : alias;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new BizException(ErrorCode.INVALID_PARAM, field + " 不能为空");
        }
        return value.trim();
    }

    private static String abbreviate(String raw) {
        if (raw == null) {
            return null;
        }
        String flat = raw.replaceAll("\\s+", " ").trim();
        return flat.length() <= 200 ? flat : flat.substring(0, 200) + "…";
    }

    private void audit(Long tenantId, Long userId, String action, Long resourceId,
                       Map<String, Object> detail) {
        try {
            AuditLog entry = new AuditLog();
            entry.setTenantId(tenantId);
            entry.setActorType(AuditLog.ACTOR_USER);
            entry.setActorId(userId);
            entry.setAction(action);
            entry.setResourceType("user_api_key");
            entry.setResourceId(resourceId);
            entry.setResult(AuditLog.RESULT_SUCCESS);
            entry.setDetail(JsonSupport.toJson(detail));
            entry.setRequestId(RequestIdHolder.current());
            auditLogMapper.insert(entry);
        } catch (RuntimeException e) {
            // 密钥变更属于敏感操作，审计失败必须留痕在应用日志里；
            // 但不能因此让用户的请求失败（否则删 Key 永远做不成）
            log.error("写 Key 审计失败 action={} resourceId={}：{}", action, resourceId, e.getMessage());
        }
    }

    /**
     * 库协议 → 网关枚举。
     *
     * <p>与 {@code ModelRouteResolver} 里的映射是同一份知识，但那边是
     * 「解析真实模型路由」、这里是「只验一把钥匙」。复制十行不值得抽公共类：
     * 抽出去就得放进 common（gateway 枚举在 gateway 模块，common 不能反向依赖）。
     */
    private static ModelProviderAdapter.ProviderProtocol protocolOf(String dbProtocol) {
        if (dbProtocol == null) {
            return ModelProviderAdapter.ProviderProtocol.OPENAI;
        }
        return switch (dbProtocol.trim().toUpperCase()) {
            case "OPENAI_COMPATIBLE", "OPENAI" -> ModelProviderAdapter.ProviderProtocol.OPENAI;
            case "ANTHROPIC" -> ModelProviderAdapter.ProviderProtocol.ANTHROPIC;
            case "GEMINI" -> ModelProviderAdapter.ProviderProtocol.GEMINI;
            default -> ModelProviderAdapter.ProviderProtocol.OPENAI;
        };
    }

    /** 解析 {@code model_provider.extra_headers}（jsonb 以 TEXT 读出）。解析失败返回空表。 */
    private static Map<String, String> parseHeaders(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            var node = JsonSupport.readTree(raw);
            if (node == null || !node.isObject()) {
                return Map.of();
            }
            Map<String, String> headers = new LinkedHashMap<>();
            node.fields().forEachRemaining(e -> {
                if (e.getValue() != null && e.getValue().isTextual()) {
                    headers.put(e.getKey(), e.getValue().asText());
                }
            });
            return headers;
        } catch (RuntimeException e) {
            // 供应商配置里的额外头坏了不该让「测试 Key」整条失败：
            // 钥匙能不能用与额外头无关，缺了头大不了上游 401，那时才是真结论
            return Map.of();
        }
    }
}
