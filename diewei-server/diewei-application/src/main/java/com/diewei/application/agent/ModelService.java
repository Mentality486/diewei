package com.diewei.application.agent;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.agent.entity.Agent;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.domain.agent.mapper.AgentMapper;
import com.diewei.domain.agent.mapper.AgentModelConfigMapper;
import com.diewei.domain.conversation.mapper.ConversationImageProbeMapper;
import com.diewei.domain.model.entity.ModelCapability;
import com.diewei.domain.model.entity.ModelDefinition;
import com.diewei.domain.model.entity.ModelProvider;
import com.diewei.domain.model.entity.UserApiKey;
import com.diewei.domain.model.mapper.ModelCapabilityMapper;
import com.diewei.domain.model.mapper.ModelDefinitionMapper;
import com.diewei.domain.model.mapper.ModelProviderMapper;
import com.diewei.domain.model.mapper.UserApiKeyMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 模型目录与 Agent 模型绑定的用例编排
 * （契约 {@code API_SPEC.md:786-850} 的 4 个端点）。
 *
 * <p><b>为什么和 {@link AgentService} 分开</b>：这四个端点里 {@code GET /models}
 * 与 Agent 无关（是平台级目录），另外三个虽然挂在 {@code /agents/{id}} 下，
 * 但它们的校验链路独立（要查供应商、能力矩阵、用户 Key 归属）。塞进
 * AgentService 会让那个类同时管「Agent 增删改查」与「模型供给」，是两种变化原因。
 *
 * <p><b>能力判断只读 {@code model_capability}</b>（表注释原文「禁止依据模型名称推断」，
 * FR-MODEL-02）。本类里任何「这个模型行不行」的判断都必须来自能力行，
 * 查不到行等价于 {@code NONE}（fail-closed），不存在「名字看着像」的捷径。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ModelService {

    /** 契约 {@code ModelPurpose} 的六个值（api_schemas.py:183）。 */
    private static final String PURPOSE_CHAT = AgentModelConfig.PURPOSE_CHAT;

    private static final String PURPOSE_EMBEDDING = "EMBEDDING";

    private static final String PURPOSE_SUMMARY = "SUMMARY";

    private static final String PURPOSE_MEMORY_EXTRACT = "MEMORY_EXTRACT";

    private static final String PURPOSE_ASR = "ASR";

    private static final String PURPOSE_TTS = "TTS";

    /**
     * 辅助用途集合：{@code PATCH /agents/{id}/model-configs/{purpose}} 只收这五个。
     *
     * <p>{@code CHAT} 不在内——契约原文「CHAT 用途请用 PATCH /agents/{id}/model
     * （会做能力校验）」。两个入口分开写进契约是有原因的：换对话模型要判
     * 「历史会话里有图但新模型看不见」（1605），而辅助用途不涉及历史内容。
     * 如果允许这里改 CHAT，就绕过了 1605 这道闸。
     */
    private static final Set<String> AUX_PURPOSES = Set.of(
            PURPOSE_EMBEDDING, PURPOSE_SUMMARY, PURPOSE_MEMORY_EXTRACT, PURPOSE_ASR, PURPOSE_TTS);

    /**
     * 用途 → 模型类型。
     *
     * <p>{@code SUMMARY}（会话摘要）与 {@code MEMORY_EXTRACT}（记忆抽取）都落在
     * {@code CHAT} 类型上：这两件事本质是「让语言模型读一段文字再输出一段文字」，
     * 库上也没有专门的 SUMMARY 模型类型。{@code EMBEDDING/ASR/TTS} 各自对号。
     *
     * <p>这个映射写死在代码里而没有配置表，是因为它是「用途」与「模型类型」
     * 这两个枚举之间的语义关系，不是运营可调的参数——调它等于改业务定义。
     */
    private static final Map<String, String> PURPOSE_MODEL_TYPE = Map.of(
            PURPOSE_CHAT, ModelDefinition.TYPE_CHAT,
            PURPOSE_EMBEDDING, ModelDefinition.TYPE_EMBEDDING,
            PURPOSE_SUMMARY, ModelDefinition.TYPE_CHAT,
            PURPOSE_MEMORY_EXTRACT, ModelDefinition.TYPE_CHAT,
            PURPOSE_ASR, ModelDefinition.TYPE_ASR,
            PURPOSE_TTS, ModelDefinition.TYPE_TTS);

    /**
     * {@code GET /models} 允许的 {@code modelType} 过滤值。
     *
     * <p>同时收契约的 {@code IMAGE} 与库上的 {@code VISION}：两者是同一件事的
     * 两种写法（契约 {@code ModelApiSchemas.ModelType} 用 IMAGE，库
     * {@code ck_model_type} 用 VISION，见 D-074）。接受两个词，查库时原样透传——
     * 库里没有该类型的行就返回空列表，而不是替用户猜一个近义类型。
     */
    private static final Set<String> ACCEPTED_MODEL_TYPES = Set.of(
            ModelDefinition.TYPE_CHAT, ModelDefinition.TYPE_EMBEDDING,
            ModelDefinition.TYPE_ASR, ModelDefinition.TYPE_TTS,
            ModelDefinition.TYPE_VISION, "IMAGE");

    /** 契约 {@code ModelSwitchRequest.temperature} 的取值区间 0~2（api_schemas.py:985）。 */
    private static final BigDecimal TEMPERATURE_MIN = new BigDecimal("0");

    private static final BigDecimal TEMPERATURE_MAX = new BigDecimal("2");

    private final AgentMapper agentMapper;

    private final AgentModelConfigMapper modelConfigMapper;

    private final ModelDefinitionMapper modelDefinitionMapper;

    private final ModelProviderMapper modelProviderMapper;

    private final ModelCapabilityMapper modelCapabilityMapper;

    private final UserApiKeyMapper userApiKeyMapper;

    private final ConversationImageProbeMapper imageProbeMapper;

    private final AgentTx tx;

    // ------------------------------------------------------------------
    // 模型目录
    // ------------------------------------------------------------------

    /**
     * 可用模型列表（契约 {@code GET /api/v1/models}）。
     *
     * <p>返回两类：
     * <ol>
     *   <li>平台模型：{@code is_platform=TRUE AND status='ENABLED'}</li>
     *   <li>纯 BYOK 模型：{@code is_platform=FALSE}，但当前用户在其供应商下
     *       有 {@code ACTIVE} 的 Key</li>
     * </ol>
     *
     * <p><b>为什么要带第二类</b>：平台没买某个模型不代表用户用不了——
     * 用户自己配了 Key 就能跑。只列平台模型会让「我明明配了 Key 为什么列表里没有」
     * 变成支持工单。
     *
     * <p><b>为什么还要滤供应商状态</b>：{@code model_definition.status} 与
     * {@code model_provider.status} 是两个独立的开关。模型行是 ENABLED 但供应商
     * 被整体禁用（例如协议要改版）时，把它列出来等于让客户端选中一个必然失败的模型。
     */
    public ModelListView listModels(Long tenantId, Long userId, String modelType) {
        String type = normalizeModelType(modelType);

        List<ModelDefinition> platformModels = modelDefinitionMapper.listUsable(type);

        List<Long> byokProviderIds = userApiKeyMapper.listActiveProviderIds(tenantId, userId);
        List<ModelDefinition> byokModels = List.of();
        if (!byokProviderIds.isEmpty()) {
            byokModels = modelDefinitionMapper.listEnabledByProviders(byokProviderIds).stream()
                    .filter(m -> type == null || type.equals(m.getModelType()))
                    .toList();
        }

        // 合并去重：is_platform 为真的模型不会出现在 byokModels 里（那条查询不排除平台模型，
        // 见 listEnabledByProviders 的实现），所以这里必须按 id 去重，否则同一个模型出现两次。
        Map<Long, ModelDefinition> merged = new LinkedHashMap<>();
        for (ModelDefinition m : platformModels) {
            merged.put(m.getId(), m);
        }
        for (ModelDefinition m : byokModels) {
            merged.putIfAbsent(m.getId(), m);
        }
        if (merged.isEmpty()) {
            return ModelListView.of(List.of());
        }

        List<ModelDefinition> models = new ArrayList<>(merged.values());
        models.sort(Comparator
                .comparing((ModelDefinition m) -> m.getSortOrder() == null ? Integer.MAX_VALUE : m.getSortOrder())
                .thenComparing(ModelDefinition::getId));

        Map<Long, String> providerCodes = loadProviderCodes(models);
        Map<Long, List<ModelCapability>> capabilities = loadCapabilities(models);
        Set<Long> byokProviderSet = Set.copyOf(byokProviderIds);

        List<ModelView> views = new ArrayList<>(models.size());
        for (ModelDefinition model : models) {
            String providerCode = providerCodes.get(model.getProviderId());
            // 供应商被禁用（或已被删）→ 整个模型不可用，跳过。
            if (providerCode == null) {
                continue;
            }
            views.add(new ModelView(
                    model.getId(),
                    model.getCode(),
                    model.getDisplayName(),
                    providerCode,
                    model.getModelType(),
                    model.getContextWindow(),
                    model.getMaxOutputTokens(),
                    toCapabilityViews(capabilities.getOrDefault(model.getId(), List.of())),
                    model.getInputPricePer1k(),
                    model.getOutputPricePer1k(),
                    model.getCurrency(),
                    Boolean.TRUE.equals(model.getIsDefault()),
                    credentialModeOf(model, byokProviderSet)));
        }
        return ModelListView.of(views);
    }

    // ------------------------------------------------------------------
    // Agent 模型绑定
    // ------------------------------------------------------------------

    /** 某 Agent 的全部用途绑定（契约 {@code GET /agents/{id}/model-configs}）。 */
    public ModelConfigListView listConfigs(Long tenantId, Long userId, Long agentId) {
        Agent agent = requireOwned(tenantId, userId, agentId);
        List<AgentModelConfig> configs = modelConfigMapper.listOfAgent(agent.getTenantId(), agentId);
        if (configs.isEmpty()) {
            return ModelConfigListView.of(List.of());
        }

        List<Long> modelIds = configs.stream().map(AgentModelConfig::getModelId).distinct().toList();
        Map<Long, String> codes = new HashMap<>();
        for (ModelDefinition model : modelDefinitionMapper.listByIds(modelIds)) {
            codes.put(model.getId(), model.getCode());
        }

        List<ModelConfigView> views = new ArrayList<>(configs.size());
        for (AgentModelConfig config : configs) {
            views.add(new ModelConfigView(
                    config.getPurpose(),
                    config.getModelId(),
                    codes.get(config.getModelId()),
                    config.getCredentialMode(),
                    config.getUserApiKeyId(),
                    config.getTemperature(),
                    config.getMaxOutputTokens(),
                    config.getFallbackModelId()));
        }
        return ModelConfigListView.of(views);
    }

    /**
     * 改辅助用途的模型绑定（契约 {@code PATCH /agents/{id}/model-configs/{purpose}}）。
     *
     * <p><b>不做 1203（已归档）判断</b>：契约给这个端点列的错误码是
     * {@code 1202/1604/1601/1001/1003/1002}，没有 1203。已归档的 Agent 无法发起对话，
     * 给它绑一个 EMBEDDING 模型不会造成任何实际影响；而多返回一个契约里没有的码，
     * 会让客户端把「已归档」当成「这次请求本身有问题」去重试。
     */
    public ModelConfigView switchPurpose(Long tenantId, Long userId, Long agentId,
                                         String purpose, ModelSwitchCommand command) {
        String normalizedPurpose = requireAuxPurpose(purpose);
        Agent agent = requireOwned(tenantId, userId, agentId);

        String modelType = PURPOSE_MODEL_TYPE.get(normalizedPurpose);
        String requestedMode = normalizeCredentialMode(command.credentialMode());
        ResolvedModel resolved = resolveModel(command.modelCode(), modelType, requestedMode);

        KeyBinding binding = resolveApiKeyBinding(resolved.model(), resolved.credentialMode(),
                command.userApiKeyId(), tenantId, userId);

        BigDecimal temperature = requireTemperature(command.temperature());

        tx.upsertModelConfig(agent.getTenantId(), agentId, normalizedPurpose,
                resolved.model().getId(), binding.credentialMode(), binding.userApiKeyId(), temperature,
                audit(agent.getTenantId(), userId, "agent.model_config.update", agentId,
                        "purpose=" + normalizedPurpose + " model=" + resolved.model().getCode()
                                + " mode=" + binding.credentialMode()));

        log.info("切换辅助模型绑定 tenantId={} agentId={} purpose={} modelCode={} mode={}",
                tenantId, agentId, normalizedPurpose, resolved.model().getCode(), binding.credentialMode());

        // 重新读一次，而不是用入参拼返回值：upsertSwitch 的 DO UPDATE 刻意不动
        // maxOutputTokens / fallbackModelId（ModelSwitchRequest 里没有这两个字段），
        // 用入参拼就会把库里的真实值报成 null，客户端会以为被清空了。
        AgentModelConfig saved = modelConfigMapper.findByPurpose(tenantId, agentId, normalizedPurpose);
        if (saved == null) {
            // 事务已提交却读不到，只可能是 find_by_purpose 的过滤条件与表的软删语义不一致。
            throw new IllegalStateException("模型绑定写入后读不到：agentId=" + agentId
                    + " purpose=" + normalizedPurpose);
        }
        return new ModelConfigView(
                saved.getPurpose(),
                saved.getModelId(),
                resolved.model().getCode(),
                saved.getCredentialMode(),
                saved.getUserApiKeyId(),
                saved.getTemperature(),
                saved.getMaxOutputTokens(),
                saved.getFallbackModelId());
    }

    /**
     * 切换对话模型（契约 {@code PATCH /agents/{id}/model}）。
     *
     * <p><b>1605 的判定为什么查历史会话</b>：{@code ERROR_CODES.md:137} 原文
     * 「会话含图片但所选模型 supports_image=false」。如果不拦，用户把模型换成
     * 无视觉能力的之后，回老会话追问「这张图里是什么」，模型收到的是
     * {@code [图片]} 占位符——它不会报错，会开始编造。这种错用户看不出来，
     * 所以只能在切换这一刻拦住。
     *
     * <p>判定口径是「这个 Agent 名下<b>任何</b>一条消息带过图片」，不看
     * 「当前打开的那个会话」——切换动作本身不知道客户端此刻在看哪一段历史。
     */
    public ModelSwitchView switchChatModel(Long tenantId, Long userId, Long agentId,
                                           ModelSwitchCommand command) {
        Agent agent = requireOwned(tenantId, userId, agentId);
        if (Agent.STATUS_ARCHIVED.equals(agent.getStatus())) {
            throw new BizException(ErrorCode.AGENT_ARCHIVED, "Agent 已归档，请先恢复再切换模型");
        }

        String requestedMode = normalizeCredentialMode(command.credentialMode());
        ResolvedModel resolved = resolveModel(command.modelCode(), ModelDefinition.TYPE_CHAT, requestedMode);
        ModelDefinition model = resolved.model();

        Set<String> availableCapabilities = availableCapabilityNames(model.getId());
        boolean supportsVision = availableCapabilities.contains(ModelCapability.CAP_VISION);
        if (!supportsVision) {
            long imageParts = imageProbeMapper.countImageParts(agent.getTenantId(), agentId);
            if (imageParts > 0) {
                throw new BizException(ErrorCode.MODEL_LACKS_VISION,
                        "该 Agent 的历史会话中有图片，所选模型不支持视觉",
                        Map.of("availableVisionModels", visionModelCodes()));
            }
        }

        KeyBinding binding = resolveApiKeyBinding(model, resolved.credentialMode(),
                command.userApiKeyId(), tenantId, userId);
        BigDecimal temperature = requireTemperature(command.temperature());

        tx.upsertModelConfig(agent.getTenantId(), agentId, PURPOSE_CHAT,
                model.getId(), binding.credentialMode(), binding.userApiKeyId(), temperature,
                audit(agent.getTenantId(), userId, "agent.model.switch", agentId,
                        "model=" + model.getCode() + " mode=" + binding.credentialMode()
                                + " from=" + previousChatModelCode(agent)));

        log.info("切换对话模型 tenantId={} agentId={} modelCode={} mode={}",
                tenantId, agentId, model.getCode(), binding.credentialMode());

        return ModelSwitchView.of(model.getCode(), model.getContextWindow(),
                toCapabilityViews(modelCapabilityMapper.listByModelId(model.getId())));
    }

    // ------------------------------------------------------------------
    // 内部：模型解析与校验
    // ------------------------------------------------------------------

    /** 解析后的模型与「实际生效」的凭证模式（可能因用户 Key 缺失而从 BYOK 降级为报错）。 */
    private record ResolvedModel(ModelDefinition model, String credentialMode) {
    }

    /** 校验通过的 Key 绑定；{@code PLATFORM} 时 {@code userApiKeyId} 必为 null。 */
    private record KeyBinding(String credentialMode, Long userApiKeyId) {
    }

    /**
     * 按 code 找到可用模型。
     *
     * <p>两条查询路径不能合并：平台模式要求 {@code is_platform=TRUE}，
     * 而 BYOK 模式恰恰要能选中 {@code is_platform=FALSE} 的纯 BYOK 模型
     * （见 {@link com.diewei.domain.model.mapper.ModelDefinitionMapper#findEnabledByCode}）。
     * 用平台查询去找 BYOK 模型，结果是「用户明明有 Key 却切不过去」。
     */
    private ResolvedModel resolveModel(String rawCode, String modelType, String requestedMode) {
        String code = trimToNull(rawCode);
        if (code == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "modelCode 不能为空");
        }
        ModelDefinition model;
        if (AgentModelConfig.CREDENTIAL_BYOK.equals(requestedMode)) {
            model = modelDefinitionMapper.findEnabledByCode(code, modelType);
        } else {
            model = modelDefinitionMapper.findUsableByCode(code, modelType);
        }
        if (model == null) {
            // 1604「模型已下线/被禁用，或当前租户无权使用」——三种情况故意合并成一个码：
            // 区分「不存在」与「你没权限」会泄露平台上还有哪些模型。
            throw new BizException(ErrorCode.MODEL_NOT_AVAILABLE,
                    "模型不可用：" + code + "（未启用、类型不匹配或当前账号无权使用）");
        }
        return new ResolvedModel(model, requestedMode);
    }

    /**
     * 校验 BYOK 的 Key 归属与状态，并给出库里能存的那组值。
     *
     * <p>三条规则：
     * <ol>
     *   <li>{@code PLATFORM} 模式忽略 {@code userApiKeyId}，一律存 null——
     *       {@code ck_agent_model_byok} 要求 {@code PLATFORM AND user_api_key_id IS NULL}，
     *       把传进来的 id 存下去会撞 CHECK（500），而这是客户端多传一个字段，
     *       不该让整个请求失败。</li>
     *   <li>{@code BYOK} 模式必须给 id，否则 1001（同样是让 CHECK 不变成 500）。</li>
     *   <li>Key 必须属于当前用户，且供应商与模型一致。查不到统一 1609
     *       （契约「含越权访问」），不返回 1004，否则能探测别家 Key 的 id 是否存在。</li>
     * </ol>
     */
    private KeyBinding resolveApiKeyBinding(ModelDefinition model, String requestedMode,
                                            Long userApiKeyId, Long tenantId, Long userId) {
        if (!AgentModelConfig.CREDENTIAL_BYOK.equals(requestedMode)) {
            return new KeyBinding(AgentModelConfig.CREDENTIAL_PLATFORM, null);
        }
        if (userApiKeyId == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "credentialMode=BYOK 时必须提供 userApiKeyId");
        }
        UserApiKey key = userApiKeyMapper.findOwned(userApiKeyId, tenantId, userId);
        if (key == null) {
            throw new BizException(ErrorCode.APIKEY_NOT_FOUND, "API Key 不存在或不属于当前账号");
        }
        if (!key.isUsable()) {
            // 1601 的语义是「上游返回 401/403」，这里提前拦一把：把 INVALID/DISABLED 的 Key
            // 绑上去，结果是下一条消息必然 1601，不如在切换时就告诉用户换一把。
            throw new BizException(ErrorCode.APIKEY_INVALID,
                    "该 API Key 状态为 " + key.getStatus() + "，请先验证或更换");
        }
        if (!model.getProviderId().equals(key.getProviderId())) {
            throw new BizException(ErrorCode.APIKEY_INVALID, "该 API Key 不属于模型所在供应商");
        }
        return new KeyBinding(AgentModelConfig.CREDENTIAL_BYOK, userApiKeyId);
    }

    /** 契约 {@code ModelSwitchRequest.temperature} 的区间校验（0~2），越界 1001 而非撞库 CHECK。 */
    private BigDecimal requireTemperature(BigDecimal temperature) {
        if (temperature == null) {
            return null;
        }
        if (temperature.compareTo(TEMPERATURE_MIN) < 0 || temperature.compareTo(TEMPERATURE_MAX) > 0) {
            throw new BizException(ErrorCode.INVALID_PARAM, "temperature 须在 0~2 之间");
        }
        return temperature;
    }

    private String normalizeCredentialMode(String raw) {
        String mode = trimToNull(raw);
        if (mode == null) {
            return AgentModelConfig.CREDENTIAL_PLATFORM;
        }
        if (AgentModelConfig.CREDENTIAL_PLATFORM.equals(mode) || AgentModelConfig.CREDENTIAL_BYOK.equals(mode)) {
            return mode;
        }
        throw new BizException(ErrorCode.INVALID_PARAM, "credentialMode 只接受 PLATFORM 或 BYOK");
    }

    private String normalizeModelType(String raw) {
        String type = trimToNull(raw);
        if (type == null) {
            return null;
        }
        if (!ACCEPTED_MODEL_TYPES.contains(type)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "modelType 取值非法，允许：CHAT/EMBEDDING/ASR/TTS/IMAGE/VISION");
        }
        return type;
    }

    private String requireAuxPurpose(String raw) {
        String purpose = trimToNull(raw);
        if (purpose == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "purpose 不能为空");
        }
        if (PURPOSE_CHAT.equals(purpose)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "CHAT 用途请使用 PATCH /api/v1/agents/{id}/model（需要能力校验）");
        }
        if (!AUX_PURPOSES.contains(purpose)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "purpose 取值非法，允许：EMBEDDING/SUMMARY/MEMORY_EXTRACT/ASR/TTS");
        }
        return purpose;
    }

    /**
     * 可用视觉模型的 code 列表（1605 的 payload，契约要求「附可用视觉模型列表」）。
     *
     * <p>只取平台可用且 {@code VISION} 能力不为 {@code NONE} 的 CHAT 模型：
     * 给用户推一个他自己没配 Key 的 BYOK 模型，等于让他点一下再失败一次。
     */
    private List<String> visionModelCodes() {
        List<ModelDefinition> chatModels = modelDefinitionMapper.listUsable(ModelDefinition.TYPE_CHAT);
        if (chatModels.isEmpty()) {
            return List.of();
        }
        Map<Long, List<ModelCapability>> caps = loadCapabilities(chatModels);
        List<String> codes = new ArrayList<>();
        for (ModelDefinition model : chatModels) {
            List<ModelCapability> rows = caps.getOrDefault(model.getId(), List.of());
            for (ModelCapability row : rows) {
                if (ModelCapability.CAP_VISION.equals(row.getCapability()) && row.isAvailable()) {
                    codes.add(model.getCode());
                    break;
                }
            }
        }
        return codes;
    }

    /**
     * 可用视觉模型的 code 列表（公开入口，给媒体分析组装 1605 的 payload）。
     *
     * <p>为什么不直接把 {@link #visionModelCodes()} 改成 public：那个方法的
     * javadoc 写的是「给换对话模型的用户推选择」，而媒体分析要的是
     * 「告诉用户拿什么模型才能分析这张图」。两处语义会分叉（将来媒体侧
     * 可能要排除某些支持视觉但不支持图片 URL 输入的模型），所以留一个
     * 明确的转发点，改一侧不会悄悄改到另一侧。
     */
    public List<String> visionModelCodesPublic() {
        return visionModelCodes();
    }

    /**
     * 某个模型的能力行（公开入口，给媒体分析判 1605）。
     *
     * <p>返回原始行而不是 {@code Set<String>}：调用方除了「有没有 VISION」
     * 还要看 {@code level}（{@code NONE} 视为没有）与 {@code isEnabled}，
     * 提前收窄成集合会把这两条信息丢掉，逼出第二套查询。
     */
    public List<ModelCapability> capabilitiesOf(Long modelId) {
        if (modelId == null) {
            return List.of();
        }
        List<ModelCapability> rows = modelCapabilityMapper.listByModelId(modelId);
        return rows == null ? List.of() : rows;
    }

    private Set<String> availableCapabilityNames(Long modelId) {
        Set<String> names = new java.util.HashSet<>();
        for (ModelCapability cap : modelCapabilityMapper.listByModelId(modelId)) {
            if (cap.isAvailable()) {
                names.add(cap.getCapability());
            }
        }
        return names;
    }

    private Map<Long, List<ModelCapability>> loadCapabilities(List<ModelDefinition> models) {
        List<Long> ids = models.stream().map(ModelDefinition::getId).toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<ModelCapability>> grouped = new HashMap<>();
        for (ModelCapability cap : modelCapabilityMapper.listByModelIds(ids)) {
            grouped.computeIfAbsent(cap.getModelId(), k -> new ArrayList<>()).add(cap);
        }
        return grouped;
    }

    private Map<Long, String> loadProviderCodes(List<ModelDefinition> models) {
        List<Long> providerIds = models.stream()
                .map(ModelDefinition::getProviderId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
        if (providerIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> codes = new HashMap<>();
        for (ModelProvider provider : modelProviderMapper.listByIds(providerIds)) {
            // 与 listUsable 的口径保持一致：供应商被禁用时，它下面的模型一律不可见。
            if ("ENABLED".equals(provider.getStatus())) {
                codes.put(provider.getId(), provider.getCode());
            }
        }
        return codes;
    }

    /**
     * 计算 {@code credentialMode} 的三态。
     *
     * <p>纯 BYOK 模型的 {@code is_platform=FALSE}，它对用户来说只可能走 BYOK
     * （能查到它就说明用户在这个供应商下有 Key）。
     */
    private String credentialModeOf(ModelDefinition model, Set<Long> byokProviderIds) {
        if (!Boolean.TRUE.equals(model.getIsPlatform())) {
            return "BYOK";
        }
        return byokProviderIds.contains(model.getProviderId()) ? "BOTH" : "PLATFORM";
    }

    /**
     * 能力行 → 契约视图，{@code capability} 小写化。
     *
     * <p>输 {@code NONE} 是刻意的：契约要求客户端能看到「这个模型不支持视觉」，
     * 而不是在列表里找不到这一行就自己猜。缺省不返回会让「GEMINI 到底支不支持音频」
     * 这种问题必须去读文档。
     */
    private List<ModelCapabilityView> toCapabilityViews(List<ModelCapability> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<ModelCapabilityView> views = new ArrayList<>(rows.size());
        for (ModelCapability row : rows) {
            views.add(new ModelCapabilityView(
                    row.getCapability() == null ? null : row.getCapability().toLowerCase(Locale.ROOT),
                    row.getLevel(),
                    row.getRemark()));
        }
        return views;
    }

    /**
     * 记一条模型变更审计。
     *
     * <p>安全红线（AGENTS.md §9.6）点名「模型启停」必须进 {@code audit_log}。
     * 换模型改的是「这个 Agent 以后花谁的钱、用谁的能力」，属于同类操作。
     *
     * <p>与 {@code AgentTx.upsertModelConfig} 同一个事务：审计行必须与变更同生共死，
     * 不能像登录失败那样用独立事务——那样会出现「审计里有、实际没改成」的假记录。
     */
    private com.diewei.domain.system.entity.AuditLog audit(Long tenantId, Long userId,
                                                            String action, Long agentId, String reason) {
        com.diewei.domain.system.entity.AuditLog entry = new com.diewei.domain.system.entity.AuditLog();
        entry.setTenantId(tenantId);
        entry.setActorType(com.diewei.domain.system.entity.AuditLog.ACTOR_USER);
        entry.setActorId(userId);
        entry.setAction(action);
        entry.setResourceType("agent");
        entry.setResourceId(agentId);
        entry.setResult(com.diewei.domain.system.entity.AuditLog.RESULT_SUCCESS);
        entry.setReason(reason);
        entry.setDetail("{}");
        entry.setRequestId(com.diewei.common.api.RequestIdHolder.current());
        return entry;
    }

    /** 切换前的 CHAT 模型 code，只用于审计的 from 字段；读不到给 null。 */
    private String previousChatModelCode(Agent agent) {
        AgentModelConfig current = modelConfigMapper.findByPurpose(
                agent.getTenantId(), agent.getId(), PURPOSE_CHAT);
        if (current == null) {
            return null;
        }
        ModelDefinition model = modelDefinitionMapper.findById(current.getModelId());
        return model == null ? null : model.getCode();
    }

    private Agent requireOwned(Long tenantId, Long userId, Long agentId) {
        Agent agent = agentMapper.findOwned(agentId, tenantId, userId);
        if (agent == null) {
            throw new BizException(ErrorCode.AGENT_NOT_FOUND, "Agent 不存在或不属于当前账号");
        }
        return agent;
    }

    private String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.strip();
        return t.isEmpty() ? null : t;
    }
}
