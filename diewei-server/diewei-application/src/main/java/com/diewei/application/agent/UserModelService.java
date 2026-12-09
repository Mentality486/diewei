package com.diewei.application.agent;

import com.diewei.application.chat.ApiKeyService;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.agent.mapper.AgentModelConfigMapper;
import com.diewei.domain.model.entity.ModelDefinition;
import com.diewei.domain.model.entity.ModelProvider;
import com.diewei.domain.model.entity.UserApiKey;
import com.diewei.domain.model.mapper.ModelDefinitionMapper;
import com.diewei.domain.model.mapper.ModelProviderMapper;
import com.diewei.domain.model.mapper.UserApiKeyMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 用户的「自定义模型」（D-168）。
 *
 * <p><b>为什么需要这一层</b>：{@code agent_model_config.model_id} 是
 * {@code NOT NULL} 外键，指向 {@code model_definition}。要让用户用自己的 Key 调
 * 自己的模型，就必须在 {@code model_definition} 里有一行——于是给它加
 * {@code owner_user_id}：非空即「这个用户私有」，价格一律 0（不走平台计费），
 * 只有本人能看见、能绑定、能删。
 *
 * <p><b>门禁</b>：创建前必须已经有一个「自定义服务」的 Key（{@code base_url} 非空、
 * 供应商 {@code custom-byok}、{@code ACTIVE}）——否则建出来的模型没有可用的
 * 地址与钥匙，用户下一步只会撞 1601，不如这里就说清楚。
 */
@Service
public class UserModelService {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{1,63}$");
    private static final Set<String> ALLOWED_TYPES = Set.of(
            ModelDefinition.TYPE_CHAT, ModelDefinition.TYPE_EMBEDDING,
            ModelDefinition.TYPE_ASR, ModelDefinition.TYPE_TTS, ModelDefinition.TYPE_VISION);
    private static final int DEFAULT_CONTEXT_WINDOW = 8192;
    private static final int DEFAULT_MAX_OUTPUT = 2048;
    private static final int MAX_NAME_LENGTH = 100;

    private final ModelDefinitionMapper modelDefinitionMapper;
    private final ModelProviderMapper modelProviderMapper;
    private final UserApiKeyMapper userApiKeyMapper;
    private final AgentModelConfigMapper agentModelConfigMapper;
    private final Clock clock;

    public UserModelService(ModelDefinitionMapper modelDefinitionMapper,
                            ModelProviderMapper modelProviderMapper,
                            UserApiKeyMapper userApiKeyMapper,
                            AgentModelConfigMapper agentModelConfigMapper,
                            Clock clock) {
        this.modelDefinitionMapper = modelDefinitionMapper;
        this.modelProviderMapper = modelProviderMapper;
        this.userApiKeyMapper = userApiKeyMapper;
        this.agentModelConfigMapper = agentModelConfigMapper;
        this.clock = clock;
    }

    /** 列表项。{@code custom=true} 表示这是用户自建模型（可删）。 */
    public record UserModelView(Long id, String code, String displayName, String modelType,
                                String upstreamName, boolean custom, boolean isDefault,
                                String status, Integer contextWindow, Integer maxOutputTokens) {
        static UserModelView of(ModelDefinition d) {
            return new UserModelView(d.getId(), d.getCode(), d.getDisplayName(), d.getModelType(),
                    d.getUpstreamName(), d.getOwnerUserId() != null, Boolean.TRUE.equals(d.getIsDefault()),
                    d.getStatus(), d.getContextWindow(), d.getMaxOutputTokens());
        }
    }

    /** 该用户可见的全部模型：平台模型 + 自己建的自定义模型。 */
    public List<UserModelView> list(Long userId) {
        List<ModelDefinition> rows = modelDefinitionMapper.listForUser(userId);
        List<UserModelView> views = new ArrayList<>(rows.size());
        for (ModelDefinition d : rows) {
            views.add(UserModelView.of(d));
        }
        return views;
    }

    /**
     * 新建一个用户自定义模型。
     *
     * <p>{@code upstreamName} 是发给上游的真实模型名（如 {@code gpt-4o-mini}）；
     * 留空则用 {@code code}。{@code code} 是客户端看到的标识，只在该用户内唯一。
     */
    @Transactional
    public UserModelView create(Long tenantId, Long userId, String code, String displayName,
                                String modelType, String upstreamName) {
        String normalizedCode = code == null ? "" : code.trim();
        if (!CODE_PATTERN.matcher(normalizedCode).matches()) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "模型标识只能包含字母、数字、点、下划线、连字符，长度 2~64，且不能以符号开头");
        }
        String type = modelType == null ? "" : modelType.trim().toUpperCase(java.util.Locale.ROOT);
        if (!ALLOWED_TYPES.contains(type)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "模型类型只能是 CHAT / EMBEDDING / ASR / TTS / VISION");
        }
        String name = displayName == null ? "" : displayName.trim();
        if (name.isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "显示名称不能为空");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new BizException(ErrorCode.INVALID_PARAM, "显示名称不能超过 " + MAX_NAME_LENGTH + " 个字符");
        }

        ModelProvider custom = modelProviderMapper.findByCode(ApiKeyService.CUSTOM_PROVIDER_CODE);
        if (custom == null) {
            throw new BizException(ErrorCode.BYOK_NOT_ENABLED,
                    "自定义服务尚未初始化（缺少 custom-byok 供应商），请联系管理员");
        }
        // 必须已有自定义服务的 Key：否则这行模型没有地址也没有钥匙
        if (userApiKeyMapper.countActiveByProvider(tenantId, userId, custom.getId()) == 0) {
            throw new BizException(ErrorCode.APIKEY_NOT_FOUND,
                    "请先在「我的 → API Key」添加自定义服务（服务地址 + Key），再创建模型");
        }
        // 该用户可见范围内 code 已存在 → 拒绝（含平台模型，避免同名歧义）
        if (modelDefinitionMapper.findEnabledByCodeForUser(normalizedCode, type, userId) != null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "模型标识已存在：" + normalizedCode);
        }

        ModelDefinition entity = new ModelDefinition();
        entity.setProviderId(custom.getId());
        entity.setCode(normalizedCode);
        entity.setDisplayName(name);
        String upstream = upstreamName == null || upstreamName.isBlank() ? normalizedCode : upstreamName.trim();
        entity.setUpstreamName(upstream);
        entity.setModelType(type);
        entity.setContextWindow(DEFAULT_CONTEXT_WINDOW);
        entity.setMaxOutputTokens(DEFAULT_MAX_OUTPUT);
        entity.setInputPricePer1k(BigDecimal.ZERO);
        entity.setOutputPricePer1k(BigDecimal.ZERO);
        entity.setCurrency("CNY");
        entity.setIsPlatform(Boolean.FALSE);
        entity.setIsDefault(Boolean.FALSE);
        entity.setStatus(ModelDefinition.STATUS_ENABLED);
        entity.setSortOrder(900);
        entity.setOwnerUserId(userId);
        entity.setRemark("用户自定义模型");
        modelDefinitionMapper.insert(entity);

        ModelDefinition saved = modelDefinitionMapper.findById(entity.getId());
        return UserModelView.of(saved == null ? entity : saved);
    }

    /**
     * 删除用户自建模型。
     *
     * <p>被 Agent 绑定时拒绝删除并说明原因：直接删会让那些 Agent 的
     * {@code model_id} 指向一条已删的行，下一次对话才报「模型不可用」，
     * 用户已经找不到原因了。先改绑再删，是唯一不留悬空引用的顺序。
     */
    @Transactional
    public void delete(Long tenantId, Long userId, Long id) {
        ModelDefinition model = modelDefinitionMapper.findById(id);
        if (model == null || model.getOwnerUserId() == null || !model.getOwnerUserId().equals(userId)) {
            // 不存在 / 平台模型 / 别人的模型，一律 1604，不泄露存在性
            throw new BizException(ErrorCode.MODEL_NOT_AVAILABLE, "模型不存在或不可删除");
        }
        long bound = agentModelConfigMapper.countByModelId(id);
        if (bound > 0) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "该模型已被 " + bound + " 个 Agent 用途绑定，请先在 Agent 设置里改绑其他模型");
        }
        Instant now = clock.instant();
        modelDefinitionMapper.softDeleteOwn(id, userId, now);
    }

    /** 当前用户是否已配置自定义服务 Key（前端用来决定是否引导先去添加 Key）。 */
    public boolean hasCustomKey(Long tenantId, Long userId) {
        ModelProvider custom = modelProviderMapper.findByCode(ApiKeyService.CUSTOM_PROVIDER_CODE);
        if (custom == null) {
            return false;
        }
        List<UserApiKey> keys = userApiKeyMapper.listOfUser(tenantId, userId);
        return keys.stream().anyMatch(k -> custom.getId().equals(k.getProviderId()) && k.isUsable());
    }
}
