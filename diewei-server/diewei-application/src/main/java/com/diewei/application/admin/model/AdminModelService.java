package com.diewei.application.admin.model;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.diewei.application.admin.AdminAudit;
import com.diewei.application.chat.JsonSupport;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.model.entity.ModelCapability;
import com.diewei.domain.model.entity.ModelDefinition;
import com.diewei.domain.model.entity.ModelProvider;
import com.diewei.domain.model.mapper.ModelCapabilityMapper;
import com.diewei.domain.model.mapper.ModelDefinitionMapper;
import com.diewei.domain.model.mapper.ModelProviderMapper;
import com.diewei.domain.model.model.ModelWithProviderRow;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.mapper.AppUserMapper;
import com.diewei.gateway.ModelGateway;
import com.diewei.gateway.error.ModelUpstreamException;
import com.diewei.gateway.provider.ModelProviderAdapter;
import com.diewei.gateway.route.ModelRoute;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 后台「模型目录」服务（第 9 批）：列表、新建、局部更新、连通性测试。
 *
 * <p><b>为什么连通性测试放在 application 而不是 admin 模块</b>：ArchUnit {@code AR-06}
 * 禁止 {@code com.diewei.api../admin../worker../domain../common..} 依赖
 * {@code com.diewei.gateway.ModelGateway}。而「测试连接」必须真的打一次上游，
 * 唯一合法的出口就是这里（application 依赖 gateway）。这也是既有
 * {@code ApiKeyService.test} 的落点。
 *
 * <p><b>为什么没有删除</b>：契约只给了 GET/POST/PATCH。模型被 {@code model_usage} 引用
 * （历史用量要能说出「当时用的是哪个模型」），也不是可以物理删掉的配置。
 * 下线的正确姿势是 {@code status=DISABLED} 或 {@code DEPRECATED}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminModelService {

    private final ModelDefinitionMapper modelDefinitionMapper;
    private final ModelProviderMapper providerMapper;
    private final ModelCapabilityMapper capabilityMapper;
    private final AppUserMapper appUserMapper;
    private final AdminAudit adminAudit;
    private final ModelGateway modelGateway;

    private static final String ACTION_CREATE = "admin.model-create";
    private static final String ACTION_UPDATE = "admin.model-update";
    private static final String ACTION_TEST = "admin.model-test";
    private static final String RESOURCE_TYPE = "model_definition";

    /** 契约 {@code ModelTestRequest.prompt} 默认值。 */
    private static final String DEFAULT_PROBE_PROMPT = "ping";

    /** 回复预览的截断长度（契约：{@code replyPreview} 取前 100 字）。 */
    private static final int PREVIEW_LIMIT = 100;

    /** 上游错误摘要的截断长度：够定位问题，又不会把上游整段正文搬进后台页面。 */
    private static final int RAW_ERROR_LIMIT = 300;

    /** 测试请求的 max_tokens：只要一个能看出「模型活着」的最小回复。 */
    private static final int PROBE_MAX_TOKENS = 16;

    /** 这些类型的模型不产出文本 token，{@code max_output_tokens} 允许为 0（对齐 ck_model_window）。 */
    private static final List<String> NO_OUTPUT_TOKEN_TYPES = List.of("EMBEDDING", "ASR", "TTS");

    // =========================================================================
    // 列表
    // =========================================================================

    /**
     * 列出模型目录（含 DISABLED / DEPRECATED）。
     *
     * <p>后台必须看得见停用的模型，否则停用即等于「再也改不回来」。
     * 能力矩阵用一次批量查询补齐，避免每个模型查一次（N+1）——
     * 目录规模是几十条，但请求会在后台列表页反复触发。
     */
    public AdminModelViews.AdminModelList list(String providerCode, String modelType, String status) {
        String dbProviderCode = AdminModelViews.trimToNull(providerCode);
        String dbModelType = AdminModelViews.dbModelType(modelType);
        String dbStatus = AdminModelViews.dbModelStatus(status);

        List<ModelWithProviderRow> rows;
        if (dbProviderCode == null && dbModelType == null && dbStatus == null) {
            rows = modelDefinitionMapper.listAllWithProvider();
        } else {
            rows = modelDefinitionMapper.listPage(dbProviderCode, dbModelType, dbStatus, Integer.MAX_VALUE, 0L);
        }
        return buildList(rows);
    }

    /**
     * 按 id 取单个模型（带 providerCode 与能力矩阵），后台模型详情页使用。
     *
     * <p>不存在抛 {@code NOT_FOUND(1004)}——「查不到资源」不是参数格式错误。
     */
    public AdminModelViews.AdminModelView get(Long id) {
        if (id == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "id 不能为空");
        }
        return reloadView(id);
    }

    // =========================================================================
    // 新建
    // =========================================================================

    /**
     * 新建模型。
     *
     * <p><b>{@code is_default} 必须先清掉同类型的旧默认</b>：库上有部分唯一索引
     * {@code ux_model_definition_default (model_type) WHERE is_default AND deleted_at IS NULL}，
     * 一种类型只允许一个默认。直接插一条 {@code is_default=TRUE} 的新行，在已有默认时必然抛
     * {@code DuplicateKeyException}（本项目在账号注销脱敏时踩过同一类坑：
     * 「先改后撞唯一索引」的表现是 500，而不是可读的冲突提示）。
     * 因此顺序是「先把同类型旧默认置 false，再插新行」，同一事务内两步提交。
     */
    @Transactional
    public AdminModelViews.AdminModelView create(AdminModelViews.ModelUpsertCommand command, Long adminId) {
        if (command == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        String providerCode = AdminModelViews.requireText(command.providerCode(), "providerCode");
        String code = AdminModelViews.requireText(command.code(), "code");
        // 原因先校验（可选，但给了就必须有效），失败时一行都不写库
        String reason = AdminModelViews.optionalReason(command.reason());
        String modelType = AdminModelViews.dbModelType(AdminModelViews.requireText(command.modelType(), "modelType"));
        String displayName = AdminModelViews.requireText(command.displayName(), "displayName");
        String upstreamName = AdminModelViews.requireText(command.upstreamName(), "upstreamName");

        ModelProvider provider = providerMapper.findByCode(providerCode);
        if (provider == null) {
            throw new BizException(ErrorCode.PROVIDER_NOT_FOUND, "模型供应商不存在：" + providerCode,
                    Map.of("providerCode", providerCode));
        }

        Integer contextWindow = command.contextWindow() == null ? 8192 : command.contextWindow();
        if (contextWindow <= 0) {
            throw new BizException(ErrorCode.INVALID_PARAM, "contextWindow 必须大于 0，实际：" + contextWindow,
                    Map.of("field", "contextWindow"));
        }
        Integer maxOutputTokens = maxOutputTokensOf(modelType, command.maxOutputTokens());
        BigDecimal inputPrice = requireNonNegative(command.inputPricePer1k(), "inputPricePer1k");
        BigDecimal outputPrice = requireNonNegative(command.outputPricePer1k(), "outputPricePer1k");

        boolean defaultValue = Boolean.TRUE.equals(command.isDefault());
        String dbStatus = AdminModelViews.dbModelStatus(command.status());
        if (dbStatus == null) {
            dbStatus = ModelDefinition.STATUS_ENABLED;
        }

        List<AdminModelViews.CapabilityCommand> capabilities = command.capabilities();

        ModelDefinition entity = new ModelDefinition();
        entity.setProviderId(provider.getId());
        entity.setCode(code);
        entity.setDisplayName(displayName);
        entity.setUpstreamName(upstreamName);
        entity.setModelType(modelType);
        entity.setContextWindow(contextWindow);
        entity.setMaxOutputTokens(maxOutputTokens);
        entity.setInputPricePer1k(inputPrice == null ? BigDecimal.ZERO : inputPrice);
        entity.setOutputPricePer1k(outputPrice == null ? BigDecimal.ZERO : outputPrice);
        entity.setCurrency(AdminModelViews.trimToNull(command.currency()) == null
                ? "CNY" : command.currency().trim().toUpperCase(Locale.ROOT));
        entity.setIsPlatform(command.isPlatform() == null ? Boolean.TRUE : command.isPlatform());
        entity.setIsDefault(defaultValue);
        entity.setStatus(dbStatus);
        entity.setSortOrder(command.sortOrder() == null ? 0 : command.sortOrder());
        entity.setRemark(null);

        if (defaultValue) {
            clearOtherDefaults(modelType, null);
        }
        try {
            modelDefinitionMapper.insert(entity);
        } catch (DuplicateKeyException e) {
            // 命中 ux_model_definition_code (provider_id, code) 或并发下的 ux_model_definition_default
            throw new BizException(ErrorCode.CONFLICT,
                    "模型 code 在同一供应商下已存在，或该类型已有默认模型：" + providerCode + "/" + code,
                    Map.of("providerCode", providerCode, "code", code));
        }

        if (capabilities != null) {
            replaceCapabilities(entity.getId(), capabilities);
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("providerCode", providerCode);
        detail.put("code", code);
        detail.put("modelType", AdminModelViews.apiModelType(modelType));
        detail.put("isDefault", defaultValue);
        detail.put("status", AdminModelViews.apiModelStatus(dbStatus));
        if (capabilities != null) {
            detail.put("capabilityCount", capabilities.size());
        }
        adminAudit.record(null, adminId, actorName(adminId), ACTION_CREATE, RESOURCE_TYPE, entity.getId(),
                AuditLog.RESULT_SUCCESS, reason, detail);

        log.info("管理员新建模型 id={} {}/{} type={} default={} adminId={}",
                entity.getId(), providerCode, code, modelType, defaultValue, adminId);
        return reloadView(entity.getId());
    }

    // =========================================================================
    // 局部更新
    // =========================================================================

    /**
     * 局部更新模型：只覆盖请求里出现的字段。
     *
     * <p>{@code code} 与 {@code providerCode} 创建后不可改（契约明写），传入即忽略。
     * 改价格只影响后续计量，不回算历史 {@code model_usage}——审计里明确记下新旧价格，
     * 便于对账时解释「同一天两个单价」。
     */
    @Transactional
    public AdminModelViews.AdminModelView patch(Long id, AdminModelViews.ModelUpsertCommand command, Long adminId) {
        if (id == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "模型 id 不能为空");
        }
        if (command == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        ModelDefinition entity = modelDefinitionMapper.findById(id);
        if (entity == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "模型不存在：id=" + id, Map.of("id", id));
        }

        Map<String, Object> changes = new LinkedHashMap<>();
        // 原因先校验（可选，但给了就必须有效），非法就直接拒，不与写库混在一起
        String reason = AdminModelViews.optionalReason(command.reason());

        String displayName = AdminModelViews.trimToNull(command.displayName());
        if (displayName != null) {
            entity.setDisplayName(displayName);
            changes.put("displayName", displayName);
        }
        String upstreamName = AdminModelViews.trimToNull(command.upstreamName());
        if (upstreamName != null) {
            entity.setUpstreamName(upstreamName);
            changes.put("upstreamName", upstreamName);
        }
        if (command.contextWindow() != null) {
            if (command.contextWindow() <= 0) {
                throw new BizException(ErrorCode.INVALID_PARAM,
                        "contextWindow 必须大于 0，实际：" + command.contextWindow(),
                        Map.of("field", "contextWindow"));
            }
            entity.setContextWindow(command.contextWindow());
            changes.put("contextWindow", command.contextWindow());
        }
        if (command.maxOutputTokens() != null) {
            entity.setMaxOutputTokens(maxOutputTokensOf(entity.getModelType(), command.maxOutputTokens()));
            changes.put("maxOutputTokens", entity.getMaxOutputTokens());
        }
        if (command.inputPricePer1k() != null) {
            BigDecimal price = requireNonNegative(command.inputPricePer1k(), "inputPricePer1k");
            changes.put("inputPricePer1kBefore", entity.getInputPricePer1k());
            entity.setInputPricePer1k(price);
            changes.put("inputPricePer1kAfter", price);
        }
        if (command.outputPricePer1k() != null) {
            BigDecimal price = requireNonNegative(command.outputPricePer1k(), "outputPricePer1k");
            changes.put("outputPricePer1kBefore", entity.getOutputPricePer1k());
            entity.setOutputPricePer1k(price);
            changes.put("outputPricePer1kAfter", price);
        }
        String currency = AdminModelViews.trimToNull(command.currency());
        if (currency != null) {
            entity.setCurrency(currency.toUpperCase(Locale.ROOT));
            changes.put("currency", entity.getCurrency());
        }
        if (command.isPlatform() != null) {
            entity.setIsPlatform(command.isPlatform());
            changes.put("isPlatform", command.isPlatform());
        }
        String dbStatus = AdminModelViews.dbModelStatus(command.status());
        if (dbStatus != null) {
            changes.put("statusBefore", AdminModelViews.apiModelStatus(entity.getStatus()));
            entity.setStatus(dbStatus);
            changes.put("statusAfter", AdminModelViews.apiModelStatus(dbStatus));
        }
        if (command.sortOrder() != null) {
            entity.setSortOrder(command.sortOrder());
            changes.put("sortOrder", command.sortOrder());
        }
        if (command.isDefault() != null) {
            boolean defaultValue = command.isDefault();
            if (defaultValue) {
                // 同样是「先撤旧默认再设新默认」，否则唯一索引 ux_model_definition_default 直接拒
                clearOtherDefaults(entity.getModelType(), id);
            }
            entity.setIsDefault(defaultValue);
            changes.put("isDefault", defaultValue);
        }

        if (!changes.isEmpty()) {
            modelDefinitionMapper.updateById(entity);
        }
        // 能力矩阵与标量字段分开处理：传了才动，传空数组表示「清空能力」
        List<AdminModelViews.CapabilityCommand> capabilities = command.capabilities();
        if (capabilities != null) {
            replaceCapabilities(id, capabilities);
            changes.put("capabilityCount", capabilities.size());
        }

        if (changes.isEmpty()) {
            // 完全没有可改字段：返回现状，不写库也不产出空审计
            return reloadView(id);
        }

        adminAudit.record(null, adminId, actorName(adminId), ACTION_UPDATE, RESOURCE_TYPE, id,
                AuditLog.RESULT_SUCCESS, reason, changes);
        log.info("管理员修改模型 id={} 字段={} adminId={}", id, changes.keySet(), adminId);
        return reloadView(id);
    }

    // =========================================================================
    // 连通性测试
    // =========================================================================

    /**
     * 对指定模型发一次最小真实请求，返回结构化结果。
     *
     * <p><b>失败不抛异常</b>：契约把 {@code ok / httpStatus / latencyMs / normalizedError /
     * rawError / replyPreview} 定义在同一个 {@code ModelTestResult} 里，「调用失败」是这个
     * 接口的正常返回值，前端要靠 {@code latencyMs} 判断是超时还是立刻被拒。
     * 若改成抛 {@code BizException}，全局异常处理会把 payload 塞进响应 {@code data}，
     * 结构就不再是 {@code ModelTestResult}。
     *
     * <p><b>凭证从哪来</b>：{@code model_provider} 表不存密钥，平台密钥至今没有落点
     * （{@code ModelRouteResolver} 在平台模式下也是传 {@code apiKey=null}，即不发鉴权头；
     * 本地中转网关本就无需鉴权）。因此：
     * <ul>
     *   <li>{@code PLATFORM}：{@code apiKey=null}，不带鉴权头；</li>
     *   <li>{@code BYOK}：后台没有「哪个用户」的上下文，无密钥可取，直接 1001 说明清楚，
     *       不静默降级成平台模式——否则管理员会以为测的是用户自己的 Key。</li>
     * </ul>
     */
    public AdminModelViews.ModelTestResultView test(Long id, AdminModelViews.ModelTestCommand command, Long adminId) {
        if (id == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "模型 id 不能为空");
        }
        ModelDefinition model = modelDefinitionMapper.findById(id);
        if (model == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "模型不存在：id=" + id, Map.of("id", id));
        }
        ModelProvider provider = providerMapper.findById(model.getProviderId());
        if (provider == null) {
            throw new BizException(ErrorCode.PROVIDER_NOT_FOUND,
                    "模型所属供应商不存在：providerId=" + model.getProviderId(),
                    Map.of("providerId", model.getProviderId()));
        }

        String credentialMode = AdminModelViews.trimToNull(command == null ? null : command.credentialMode());
        if (credentialMode == null) {
            credentialMode = ModelRoute.MODE_PLATFORM;
        } else {
            credentialMode = credentialMode.toUpperCase(Locale.ROOT);
        }
        if (ModelRoute.MODE_BYOK.equals(credentialMode)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "后台连通性测试只支持平台凭证（PLATFORM）；BYOK 需要具体用户的密钥，请用用户端的『测试连接』");
        }
        if (!ModelRoute.MODE_PLATFORM.equals(credentialMode)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "credentialMode 只接受 PLATFORM 或 BYOK，实际：" + credentialMode,
                    Map.of("field", "credentialMode", "supported", List.of("PLATFORM", "BYOK")));
        }

        String prompt = AdminModelViews.trimToNull(command == null ? null : command.prompt());
        if (prompt == null) {
            prompt = DEFAULT_PROBE_PROMPT;
        }
        if (prompt.length() > 200) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "prompt 最长 200 字，实际：" + prompt.length(), Map.of("field", "prompt", "max", 200));
        }

        ModelRoute route;
        try {
            route = routeOf(model, provider, credentialMode);
        } catch (BizException e) {
            // 协议没有适配器（如库里 CUSTOM）：这时一个请求都还没发出去，
            // 但仍然按「测试结论」返回而不是抛错——管理员要看到的是「这家接不了」，
            // 而不是一个 409。错误码写进 normalizedError，前端照常渲染。
            int latencyMs = 0;
            AdminModelViews.ModelTestResultView result = failureOf(e.errorCode(), 0, latencyMs, e.displayMessage());
            adminAudit.record(null, adminId, actorName(adminId), ACTION_TEST, RESOURCE_TYPE, id,
                    AuditLog.RESULT_FAILURE, "未接入该协议：" + provider.getProtocol(),
                    testDetail(provider.getCode(), model.getCode(), credentialMode, latencyMs,
                            e.errorCode().code()));
            log.warn("模型连通性测试无法发起 model={}/{} protocol={} error={}",
                    provider.getCode(), model.getCode(), provider.getProtocol(), e.errorCode().code());
            return result;
        }
        ModelProviderAdapter.ChatRequest request = new ModelProviderAdapter.ChatRequest(
                model.getUpstreamName(),
                List.of(new ModelProviderAdapter.GatewayMessage(ModelProviderAdapter.MessageRole.USER, prompt)),
                0.0,
                PROBE_MAX_TOKENS,
                false,
                Map.of());

        // R-EXT-09：EMBEDDING 类模型必须用 embeddings 探活，不能发对话请求。
        // 此前这里对 embedding 模型也构造 ChatRequest——上游要么报「没有这个对话模型」，
        // 要么返回一个看似正常却毫无意义的对话结果，管理员据此判断「这个向量模型能用」是错的。
        if (ModelDefinition.TYPE_EMBEDDING.equals(model.getModelType())) {
            return testEmbedding(route, model, provider, credentialMode, prompt, adminId);
        }

        long started = System.nanoTime();
        AdminModelViews.ModelTestResultView result;
        try {
            ModelProviderAdapter.ChatCompletion completion = modelGateway.complete(route, request);
            int latencyMs = elapsedMs(started);
            result = new AdminModelViews.ModelTestResultView(
                    true, null, latencyMs, null, null, previewOf(completion == null ? null : completion.content()));
            adminAudit.record(null, adminId, actorName(adminId), ACTION_TEST, RESOURCE_TYPE, id,
                    AuditLog.RESULT_SUCCESS, null,
                    testDetail(provider.getCode(), model.getCode(), credentialMode, latencyMs, null));
            log.info("模型连通性测试成功 model={}/{} latencyMs={} adminId={}",
                    provider.getCode(), model.getCode(), latencyMs, adminId);
        } catch (ModelUpstreamException e) {
            int latencyMs = elapsedMs(started);
            result = failureOf(e.errorCode(), e.upstreamStatus(), latencyMs, sanitize(e));
            // 测试失败要留痕：管理员点了「测试」却失败，是需要被看到的事实
            adminAudit.record(null, adminId, actorName(adminId), ACTION_TEST, RESOURCE_TYPE, id,
                    AuditLog.RESULT_FAILURE, "上游不可用：" + e.errorCode().message(),
                    testDetail(provider.getCode(), model.getCode(), credentialMode, latencyMs,
                            e.errorCode().code()));
            log.warn("模型连通性测试失败 model={}/{} error={} latencyMs={} adminId={}",
                    provider.getCode(), model.getCode(), e.errorCode().code(), latencyMs, adminId);
        } catch (RuntimeException e) {
            int latencyMs = elapsedMs(started);
            // 非上游异常（配置错、序列化错）：归到「模型服务返回错误」，但仍然把摘要给出来，
            // 否则管理员只能看到一个没有信息量的 500
            log.error("模型连通性测试出现非上游异常 model={}/{}",
                    provider.getCode(), model.getCode(), e);
            result = failureOf(ErrorCode.MODEL_UPSTREAM_ERROR, 0, latencyMs,
                    sanitizeMessage(e.getClass().getSimpleName() + ": " + e.getMessage()));
            adminAudit.record(null, adminId, actorName(adminId), ACTION_TEST, RESOURCE_TYPE, id,
                    AuditLog.RESULT_FAILURE, "测试异常：" + e.getClass().getSimpleName(),
                    testDetail(provider.getCode(), model.getCode(), credentialMode, latencyMs,
                            ErrorCode.MODEL_UPSTREAM_ERROR.code()));
        }
        return result;
    }

    // =========================================================================
    // 内部：组装、能力替换、默认唯一
    // =========================================================================

    /**
     * EMBEDDING 类模型的连通性测试（R-EXT-09）。
     *
     * <p>发一次真实的 embeddings 请求，用返回的向量维度作为「真的能用」的证据。
     * 上游不存在 embedding 模型时（本环境 3425 网关对 {@code text-embedding-3-small} 返 404、
     * 对 {@code group/never-stuck} 返 500 {@code 11351:embedding model not found}），
     * 这里会如实返回 {@code ok=false} 并把上游原文摘要带给管理员——而不是像旧实现那样
     * 拿一个对话请求的结果冒充「向量模型可用」。
     */
    private AdminModelViews.ModelTestResultView testEmbedding(ModelRoute route, ModelDefinition model,
                                                              ModelProvider provider, String credentialMode,
                                                              String prompt, Long adminId) {
        ModelProviderAdapter.EmbeddingRequest embedRequest =
                new ModelProviderAdapter.EmbeddingRequest(model.getUpstreamName(), List.of(prompt));
        long started = System.nanoTime();
        try {
            ModelProviderAdapter.EmbeddingResult result = modelGateway.embed(route, embedRequest);
            int latencyMs = elapsedMs(started);
            int dim = (result == null || result.vectors() == null || result.vectors().isEmpty()
                    || result.vectors().get(0) == null) ? 0 : result.vectors().get(0).length;
            int count = result == null || result.vectors() == null ? 0 : result.vectors().size();
            adminAudit.record(null, adminId, actorName(adminId), ACTION_TEST, RESOURCE_TYPE, model.getId(),
                    AuditLog.RESULT_SUCCESS, null,
                    testDetail(provider.getCode(), model.getCode(), credentialMode, latencyMs, null));
            log.info("向量模型连通性测试成功 model={}/{} vectors={} dim={} adminId={}",
                    provider.getCode(), model.getCode(), count, dim, adminId);
            return new AdminModelViews.ModelTestResultView(
                    true, null, latencyMs, null, null,
                    "embedding ok：vectors=" + count + " dim=" + dim);
        } catch (ModelUpstreamException e) {
            int latencyMs = elapsedMs(started);
            adminAudit.record(null, adminId, actorName(adminId), ACTION_TEST, RESOURCE_TYPE, model.getId(),
                    AuditLog.RESULT_FAILURE, "上游不可用：" + e.errorCode().message(),
                    testDetail(provider.getCode(), model.getCode(), credentialMode, latencyMs,
                            e.errorCode().code()));
            log.warn("向量模型连通性测试失败 model={}/{} error={} latencyMs={} adminId={}",
                    provider.getCode(), model.getCode(), e.errorCode().code(), latencyMs, adminId);
            return failureOf(e.errorCode(), e.upstreamStatus(), latencyMs, sanitize(e));
        } catch (RuntimeException e) {
            int latencyMs = elapsedMs(started);
            log.error("向量模型连通性测试出现非上游异常 model={}/{}",
                    provider.getCode(), model.getCode(), e);
            adminAudit.record(null, adminId, actorName(adminId), ACTION_TEST, RESOURCE_TYPE, model.getId(),
                    AuditLog.RESULT_FAILURE, "测试异常：" + e.getClass().getSimpleName(),
                    testDetail(provider.getCode(), model.getCode(), credentialMode, latencyMs,
                            ErrorCode.MODEL_UPSTREAM_ERROR.code()));
            return failureOf(ErrorCode.MODEL_UPSTREAM_ERROR, 0, latencyMs,
                    sanitizeMessage(e.getClass().getSimpleName() + ": " + e.getMessage()));
        }
    }

    /** 模型 + 供应商 → 网关路由（与 {@code ModelRouteResolver} 平台模式同形，apiKey 恒为 null）。 */
    private ModelRoute routeOf(ModelDefinition model, ModelProvider provider, String credentialMode) {
        int timeoutMs = provider.getTimeoutMs() == null ? 120_000 : provider.getTimeoutMs();
        // 测试要快：供应商配的 120s 超时会让管理员在页面上干等两分钟，
        // 10s 拿不到响应基本可以判定「不通」，与 ApiKeyService 的探活超时口径一致
        int probeTimeoutMs = Math.min(timeoutMs, 10_000);
        Map<String, String> headers = extraHeadersOf(provider.getExtraHeaders());
        return new ModelRoute(
                // modelId 传 null 是刻意的：网关的熔断桶名是 modelId 优先、否则用 modelCode，
                // 传真实 id 会让「管理员点了一次测试」与线上真实流量共用同一个熔断桶——
                // 一次测失败就可能把生产流量打进熔断。传 null 让测试落在独立的 code 桶里。
                null,
                model.getCode(),
                model.getUpstreamName(),
                protocolOf(provider.getProtocol()),
                provider.getBaseUrl(),
                provider.getApiPath(),
                provider.getAuthType(),
                null,
                probeTimeoutMs,
                // 测试不重试：这里要回答的是「现在通不通」，重试只会把「立刻 401」
                // 变成几秒后仍然 401，徒增等待。上游瞬时抖动由线上链路的重试去兜。
                0,
                Boolean.TRUE.equals(provider.getSupportsStream()),
                headers,
                credentialMode);
    }

    /** 库协议名 → 网关枚举；{@code CUSTOM} 没有适配器，这里显式抛 1604 而不是悄悄当成 OPENAI。 */
    private ModelProviderAdapter.ProviderProtocol protocolOf(String dbProtocol) {
        String value = dbProtocol == null ? "" : dbProtocol.trim().toUpperCase(Locale.ROOT);
        return switch (value) {
            case "OPENAI_COMPATIBLE", "OPENAI" -> ModelProviderAdapter.ProviderProtocol.OPENAI;
            case "ANTHROPIC" -> ModelProviderAdapter.ProviderProtocol.ANTHROPIC;
            case "GEMINI" -> ModelProviderAdapter.ProviderProtocol.GEMINI;
            default -> throw new BizException(ErrorCode.MODEL_NOT_AVAILABLE,
                    "未接入该供应商协议：" + dbProtocol + "（当前只支持 OPENAI/ANTHROPIC/GEMINI）",
                    Map.of("protocol", AdminModelViews.apiProtocol(dbProtocol)));
        };
    }

    /** {@code extra_headers} 是 jsonb 文本，解析失败按空处理（与 ApiKeyService 同口径）。 */
    private static Map<String, String> extraHeadersOf(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            com.fasterxml.jackson.databind.JsonNode node = JsonSupport.readTree(raw);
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
            log.warn("model_provider.extra_headers 解析失败，按无额外头处理", e);
            return Map.of();
        }
    }

    /**
     * 把同类型下除 {@code keepId} 之外的默认标记全部取消。
     *
     * <p>存在理由：{@code ux_model_definition_default (model_type) WHERE is_default AND deleted_at IS NULL}
     * 保证一种类型只有一个默认。若不先撤旧默认就设新默认，插入/更新会直接撞唯一索引，
     * 表现为 500 {@code DuplicateKeyException}——本项目在账号注销脱敏时就吃过这个亏。
     */
    private void clearOtherDefaults(String modelType, Long keepId) {
        List<ModelDefinition> defaults = modelDefinitionMapper.selectList(
                new LambdaQueryWrapper<ModelDefinition>()
                        .eq(ModelDefinition::getModelType, modelType)
                        .eq(ModelDefinition::getIsDefault, true));
        if (defaults == null || defaults.isEmpty()) {
            return;
        }
        for (ModelDefinition other : defaults) {
            if (keepId != null && keepId.equals(other.getId())) {
                continue;
            }
            other.setIsDefault(false);
            modelDefinitionMapper.updateById(other);
            log.info("取消旧默认模型 id={} type={}（新默认 id={}）", other.getId(), modelType, keepId);
        }
    }

    /**
     * 能力矩阵全量替换：先软删该模型下所有能力行，再批量插入本次提交的项。
     *
     * <p>{@code deleteByModelId} 是软删（{@code deleted_at=now()}）而不是物理删除：
     * 条件唯一索引 {@code ux_model_capability (model_id, capability) WHERE deleted_at IS NULL}
     * 允许同一组合在软删后重新插入，既保住了「谁在什么时候改过能力」的痕迹，
     * 也不会因为历史行挡住新行。
     *
     * <p>空列表必须短路：{@code insertBatch} 的 {@code VALUES} 后跟空集合是 SQL 语法错误。
     */
    private void replaceCapabilities(Long modelId, List<AdminModelViews.CapabilityCommand> capabilities) {
        capabilityMapper.deleteByModelId(modelId);
        if (capabilities.isEmpty()) {
            return;
        }
        List<ModelCapability> rows = new ArrayList<>(capabilities.size());
        for (AdminModelViews.CapabilityCommand command : capabilities) {
            if (command == null) {
                continue;
            }
            ModelCapability row = new ModelCapability();
            row.setModelId(modelId);
            row.setCapability(AdminModelViews.dbCapabilityName(command.capability()));
            row.setLevel(AdminModelViews.dbCapabilityLevel(command.level()));
            String remark = AdminModelViews.trimToNull(command.remark());
            // remark 列是 varchar(128)，超长会让整批插入失败，这里提前截断
            row.setRemark(remark == null || remark.length() <= 128 ? remark : remark.substring(0, 128));
            rows.add(row);
        }
        if (!rows.isEmpty()) {
            capabilityMapper.insertBatch(rows);
        }
    }

    /** 按 id 重新读一行（带 providerCode）并补齐能力矩阵，保证返回值与库一致。 */
    private AdminModelViews.AdminModelView reloadView(Long id) {
        List<ModelWithProviderRow> rows = modelDefinitionMapper.listWithProviderByIds(List.of(id));
        if (rows == null || rows.isEmpty()) {
            // 理论上不会发生（同事务内刚插入/更新过），真发生了说明数据被并发删掉，
            // 此时报 404 比返回一个半空对象更诚实
            throw new BizException(ErrorCode.NOT_FOUND, "模型不存在：id=" + id, Map.of("id", id));
        }
        return buildList(rows).items().get(0);
    }

    /** 行 → 视图，能力矩阵按 modelId 批量取一次，避免 N+1。 */
    private AdminModelViews.AdminModelList buildList(List<ModelWithProviderRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return AdminModelViews.AdminModelList.of(List.of());
        }
        List<Long> modelIds = new ArrayList<>(rows.size());
        for (ModelWithProviderRow row : rows) {
            modelIds.add(row.getId());
        }
        Map<Long, List<ModelCapability>> grouped = new HashMap<>();
        for (ModelCapability capability : capabilityMapper.listByModelIds(modelIds)) {
            grouped.computeIfAbsent(capability.getModelId(), k -> new ArrayList<>()).add(capability);
        }
        List<AdminModelViews.AdminModelView> items = new ArrayList<>(rows.size());
        for (ModelWithProviderRow row : rows) {
            items.add(AdminModelViews.AdminModelView.of(row, grouped.get(row.getId())));
        }
        return AdminModelViews.AdminModelList.of(items);
    }

    // =========================================================================
    // 内部：测试结果的拼装与脱敏
    // =========================================================================

    private static AdminModelViews.ModelTestResultView failureOf(ErrorCode errorCode,
                                                                 int httpStatus,
                                                                 int latencyMs,
                                                                 String rawError) {
        return new AdminModelViews.ModelTestResultView(
                false,
                httpStatus <= 0 ? null : httpStatus,
                latencyMs,
                errorCode == null ? null : errorCode.code(),
                rawError,
                null);
    }

    /**
     * 上游异常 → 可展示的原始摘要。
     *
     * <p>直接给 {@code describe()} 会带上上游返回的原始正文，可能包含我们发出去的
     * Authorization 头回显、或几十 KB 的 HTML 错误页。这里做两层：错误码 + 上游状态码 +
     * 截断后的 detail，足以定位「是 401 还是 429、是超时还是网络不通」。
     */
    private static String sanitize(ModelUpstreamException e) {
        StringBuilder sb = new StringBuilder();
        sb.append("code=").append(e.errorCode().code());
        sb.append(" upstreamStatus=").append(e.upstreamStatus());
        if (e.upstreamCode() != null && !e.upstreamCode().isBlank()) {
            sb.append(" upstreamCode=").append(e.upstreamCode());
        }
        sb.append(" retryable=").append(e.retryable());
        // 上游正文是通过 ModelUpstreamException 的 message 传下来的（构造时 super(upstreamDetail, cause)），
        // 该异常没有单独的 detail 访问器，直接取 message 即可
        String detail = sanitizeMessage(e.getMessage());
        if (detail != null) {
            sb.append(" detail=").append(detail);
        }
        return truncate(sb.toString(), RAW_ERROR_LIMIT);
    }

    /**
     * 脱敏：去掉形如密钥的片段、折叠空白、截断超长正文。
     *
     * <p>审计与后端页面都可能被截图外传，密钥出现在「错误信息」里是最常见的泄漏路径
     * （上游 401 时往往把收到的 Authorization 头原样回显）。
     */
    private static String sanitizeMessage(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.replaceAll("\\s+", " ").trim();
        // 常见密钥前缀（sk-/Bearer 后跟长串）+ 泛化的长串 token
        s = s.replaceAll("(?i)(sk-|bearer\\s+)[A-Za-z0-9_\\-]{8,}", "$1***");
        s = s.replaceAll("(?i)(api[_-]?key\"?\\s*[:=]\\s*\")[^\"]{4,}", "$1***");
        return truncate(s, RAW_ERROR_LIMIT);
    }

    private static String truncate(String raw, int limit) {
        if (raw == null) {
            return null;
        }
        return raw.length() <= limit ? raw : raw.substring(0, limit) + "…";
    }

    /** 回复预览：只取前 100 字（契约要求），并折叠空白，避免多行回复撑破后台表格行高。 */
    private static String previewOf(String content) {
        if (content == null) {
            return null;
        }
        String s = content.replaceAll("\\s+", " ").trim();
        if (s.isEmpty()) {
            // 推理模型在只给 16 token 时 content 可能为空（正文在 reasoning_content）
            return "(空回复)";
        }
        return truncate(s, PREVIEW_LIMIT);
    }

    private static int elapsedMs(long startedNanos) {
        return (int) ((System.nanoTime() - startedNanos) / 1_000_000L);
    }

    private static Map<String, Object> testDetail(String providerCode, String modelCode, String credentialMode,
                                                  int latencyMs, String errorCode) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("providerCode", providerCode);
        detail.put("modelCode", modelCode);
        detail.put("credentialMode", credentialMode);
        detail.put("latencyMs", latencyMs);
        if (errorCode != null) {
            detail.put("errorCode", errorCode);
        }
        return detail;
    }

    // =========================================================================
    // 内部：校验与小工具
    // =========================================================================

    /**
     * {@code max_output_tokens} 的取值：{@code ck_model_window} 要求
     * {@code max_output_tokens > 0 OR model_type NOT IN ('CHAT','VISION')}，
     * 所以 EMBEDDING/ASR/TTS 允许 0，对话类必须 > 0。
     */
    private static Integer maxOutputTokensOf(String dbModelType, Integer requested) {
        int value = requested == null ? 2048 : requested;
        boolean allowZero = NO_OUTPUT_TOKEN_TYPES.contains(dbModelType);
        if (value < 0) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "maxOutputTokens 不能为负数，实际：" + value, Map.of("field", "maxOutputTokens"));
        }
        if (value == 0 && !allowZero) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "maxOutputTokens 必须大于 0（" + AdminModelViews.apiModelType(dbModelType) + " 类型会产出 token）",
                    Map.of("field", "maxOutputTokens"));
        }
        return value;
    }

    /** 价格列是 {@code NUMERIC(12,6)} 且带 {@code >= 0} 约束，负数在这里就拦掉。 */
    private static BigDecimal requireNonNegative(BigDecimal value, String field) {
        if (value == null) {
            return null;
        }
        if (value.signum() < 0) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    field + " 不能为负数，实际：" + value, Map.of("field", field));
        }
        return value;
    }

    private String actorName(Long adminId) {
        if (adminId == null) {
            return null;
        }
        AppUser user = appUserMapper.findById(adminId);
        return AdminModelViews.actorNameOf(user);
    }
}
