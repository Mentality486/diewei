package com.diewei.application.media;

import com.diewei.application.agent.ModelService;
import com.diewei.application.chat.JsonSupport;
import com.diewei.application.chat.ModelRouteResolver;
import com.diewei.application.usage.ModelUsageRecorder;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.port.StorageGateway;
import com.diewei.gateway.ModelGateway;
import com.diewei.gateway.provider.ChatChunk;
import com.diewei.gateway.provider.ModelProviderAdapter;
import com.diewei.gateway.route.ModelRoute;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.domain.knowledge.model.KnowledgeSearchRow;
import com.diewei.domain.media.entity.MediaAnalysis;
import com.diewei.domain.media.entity.MediaAsset;
import com.diewei.domain.media.mapper.MediaAnalysisMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 图片分析（契约 §16 {@code POST /media/{id}/analyze}）。
 *
 * <p><b>同步而非异步</b>：分析一次通常 2~8 秒，用户点「这张图是什么」后
 * 期待立刻看到答案。做成异步要再加一套轮询协议，而契约里的
 * {@code AnalysisDto} 是直接返回结果的结构，不是为了轮询设计的。
 * 代价是占用一个请求线程，所以网关侧超时（120s）必须小于反向代理的读超时。
 *
 * <p><b>图片以预签名 URL 交给上游，不塞 base64</b>：10MB 图 base64 后是 13.3MB
 * 的 JSON 字符串，2GB 容器里并发几个请求就 OOM；而且 base64 会让每次调用都
 * 重新上传一遍字节。预签名 GET 有效期 10 分钟，上游拿到 URL 自己去取。
 *
 * <p><b>非幂等</b>（契约原文）：每次调用都真的消耗上游 token。所以不做
 * 「同参数直接返回缓存」——用户重复点就是要重新看一次。30 秒内带
 * {@code Idempotency-Key} 的去重靠调用方传，本服务不猜。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaAnalysisService {

    /** prompt 上限（契约 {@code AnalyzeRequest.prompt} ≤500）。 */
    public static final int PROMPT_MAX = 500;
    /** 默认温度：分析要稳定，不要创造。 */
    private static final double TEMPERATURE = 0.20;
    /** 默认输出上限。 */
    private static final int MAX_TOKENS = 1024;

    private static final String PROMPT_DESCRIBE =
            "请用简洁的中文描述这张图片的内容。如果图中有文字，一并提取出来。"
                    + "只输出描述本身，不要加「这张图片显示了」这类开场白。";
    private static final String PROMPT_OCR =
            "请提取这张图片中的全部文字，保持原有的换行与顺序。只输出文字内容，不要任何解释。";

    private final MediaService mediaService;
    private final MediaAnalysisMapper analysisMapper;
    private final ModelRouteResolver routeResolver;
    private final ModelService modelService;
    private final ModelGateway modelGateway;
    private final ModelUsageRecorder usageRecorder;
    private final StorageGateway storage;
    /**
     * 失败记录走独立事务（D-111）：本方法失败路径是「先落失败行再抛异常」，
     * 同事务写的那行会被 Spring 回滚掉。
     */
    private final MediaAnalysisFailureRecorder failureRecorder;

    /** 分析结果（含用于视图的 modelCode）。 */
    public record AnalysisResult(MediaAnalysis analysis, String modelCode) {
    }

    /**
     * 分析一张图。
     *
     * @param analysisType {@code DESCRIBE} / {@code OCR} / {@code QA}
     * @param prompt       用户问题（{@code QA} 必填，其余可空）
     * @param modelCode    指定模型；空则用 Agent 的 CHAT 绑定
     */
    @Transactional
    public AnalysisResult analyze(Long tenantId, Long userId, Long agentId, Long mediaId,
                                  String analysisType, String prompt, String modelCode) {
        MediaAsset asset = mediaService.requireUsable(tenantId, userId, mediaId);
        if (!MediaAsset.TYPE_IMAGE.equals(asset.getMediaType())) {
            throw new BizException(ErrorCode.MEDIA_TYPE_UNSUPPORTED,
                    "只有图片可以分析（当前媒体类型：" + asset.getMediaType() + "）",
                    Map.of("mediaType", asset.getMediaType()));
        }
        String apiType = normalizeAnalysisType(analysisType);
        String question = requirePrompt(apiType, prompt);

        ModelRoute route = routeResolver.resolveForPurpose(tenantId, userId, agentId,
                AgentModelConfig.PURPOSE_CHAT, modelCode);
        requireVision(route);

        String imageUrl = storage.presignGet(requireKey(asset), StorageGateway.DEFAULT_GET_TTL);
        String instruction = instructionOf(apiType, question);

        List<ModelProviderAdapter.GatewayMessage> messages = List.of(
                new ModelProviderAdapter.GatewayMessage(
                        ModelProviderAdapter.MessageRole.USER, instruction, List.of(imageUrl)));
        ModelProviderAdapter.ChatRequest request = new ModelProviderAdapter.ChatRequest(
                route.upstreamName(), messages, TEMPERATURE, MAX_TOKENS, false, Map.of());

        long startedAt = System.nanoTime();
        ModelProviderAdapter.ChatCompletion completion;
        try {
            completion = modelGateway.complete(route, request);
        } catch (com.diewei.gateway.error.ModelUpstreamException e) {
            // 网关只抛 ModelUpstreamException（D-079），它不是 BizException，
            // 不在这里翻译就会一路走到 GlobalExceptionHandler 的兜底分支变成
            // 500「服务器内部错误」——用户看不出「是你选的模型不支持图片」
            // 还是「平台挂了」，而这恰恰是他唯一能自己动手解决的问题。
            Integer failedLatency = elapsedMs(startedAt);
            // 上游对「分析一张图」这个请求回 400，说明它拒绝了这次请求。
            // 这个请求里唯一可能被拒的东西就是图片本身，所以把它翻译成
            // 1605（当前模型不支持视觉）——用户能做的事是换一个视觉模型。
            // 若翻译成 1606（上游服务错误），文案会提示「稍后重试」，
            // 而重试一百次结果都一样。这是本方法唯一做的一处语义提升。
            boolean imageRejected = e.upstreamStatus() == 400;
            ErrorCode code = imageRejected ? ErrorCode.MODEL_LACKS_VISION : e.errorCode();
            String detail = imageRejected
                    ? "当前模型不接受图片输入，请更换支持视觉的模型后重试"
                    : "图片分析失败：" + e.errorCode().message();
            recordUsage(tenantId, userId, agentId, route, null, failedLatency, false,
                    code.code());
            failureRecorder.markFailed(tenantId, mediaId, apiType, question, detail);
            log.warn("图片分析上游失败 tenantId={} mediaId={} type={} model={} status={}：{}",
                    tenantId, mediaId, apiType, route.modelCode(),
                    e.upstreamStatus(), e.describe());
            throw new BizException(code, detail, null);
        } catch (BizException e) {
            recordUsage(tenantId, userId, agentId, route, null, elapsedMs(startedAt), false,
                    String.valueOf(e.errorCode()));
            failureRecorder.markFailed(tenantId, mediaId, apiType, question, e.displayMessage());
            throw e;
        }
        Integer latencyMs = elapsedMs(startedAt);
        String text = completion.content() == null ? "" : completion.content().trim();
        if (text.isEmpty()) {
            BizException e = new BizException(ErrorCode.MODEL_UPSTREAM_ERROR,
                    "上游返回了空内容，图片分析失败");
            recordUsage(tenantId, userId, agentId, route, completion.usage(), latencyMs, false,
                    String.valueOf(e.errorCode()));
            failureRecorder.markFailed(tenantId, mediaId, apiType, question, e.displayMessage());
            throw e;
        }

        MediaAnalysis saved = persistSuccess(tenantId, mediaId, apiType, question, route, text, latencyMs);
        recordUsage(tenantId, userId, agentId, route, completion.usage(), latencyMs, true, null);
        log.info("图片分析完成 tenantId={} mediaId={} type={} model={} latencyMs={} chars={}",
                tenantId, mediaId, apiType, route.modelCode(), latencyMs, text.length());
        return new AnalysisResult(saved, route.modelCode());
    }

    /** 取最近一次分析（GET /media/{id}/analysis 用）。 */
    public MediaAnalysis findOne(Long tenantId, Long mediaId, String analysisType) {
        return analysisMapper.findOne(tenantId, mediaId,
                MediaMappings.dbAnalysisType(normalizeAnalysisType(analysisType)));
    }

    /** 列表（GET /media/{id}/analysis 不带 analysisType 时）。 */
    public List<MediaAnalysis> list(Long tenantId, Long mediaId, String cursor, int limit) {
        String analysisType = null;
        java.time.Instant cursorAt = null;
        Long cursorId = null;
        if (cursor != null && !cursor.isBlank()) {
            String[] parts = cursor.split("_", 2);
            if (parts.length != 2) {
                throw BizException.invalidParam("cursor 格式应为 {毫秒}_{id}");
            }
            try {
                cursorAt = java.time.Instant.ofEpochMilli(Long.parseLong(parts[0]));
                cursorId = Long.parseLong(parts[1]);
            } catch (NumberFormatException e) {
                throw BizException.invalidParam("cursor 不是合法数字");
            }
        }
        int size = limit <= 0 ? 20 : Math.min(limit, 100);
        List<MediaAnalysis> rows =
                analysisMapper.listPage(tenantId, mediaId, analysisType, cursorAt, cursorId, size);
        return rows == null ? List.of() : rows;
    }

    /** 模型是否支持视觉（1605 的判定口径与 {@code ModelService.switchChatModel} 一致）。 */
    private void requireVision(ModelRoute route) {
        List<com.diewei.domain.model.entity.ModelCapability> caps =
                modelService.capabilitiesOf(route.modelId());
        boolean vision = caps.stream()
                .anyMatch(c -> com.diewei.domain.model.entity.ModelCapability.CAP_VISION
                        .equals(c.getCapability()) && c.isAvailable());
        if (!vision) {
            throw new BizException(ErrorCode.MODEL_LACKS_VISION,
                    "所选模型不支持图片理解：" + route.modelCode(),
                    Map.of("availableVisionModels", modelService.visionModelCodesPublic()));
        }
    }

    private MediaAnalysis persistSuccess(Long tenantId, Long mediaId, String apiType, String question,
                                         ModelRoute route, String text, Integer latencyMs) {
        MediaAnalysis row = new MediaAnalysis();
        row.setTenantId(tenantId);
        row.setMediaId(mediaId);
        row.setAnalysisType(MediaMappings.dbAnalysisType(apiType));
        row.setModelId(route.modelId());
        row.setResultText(text);
        row.setResultJson(resultJsonOf(apiType, question));
        row.setStatus(MediaAnalysis.STATUS_SUCCEEDED);
        row.setErrorMessage(null);
        row.setLatencyMs(latencyMs);
        analysisMapper.upsert(row);
        MediaAnalysis saved = analysisMapper.findOne(tenantId, mediaId, row.getAnalysisType());
        return saved == null ? row : saved;
    }

    /**
     * 结果附加信息。
     *
     * <p>{@code QA} 的问题必须留下来——否则出口时无法把
     * {@code IMAGE_DESCRIBE} 还原成 {@code QA}（D-099 的有损映射）。
     * 这是反向映射唯一的信息来源，丢了就永远是 DESCRIBE。
     */
    private static String resultJsonOf(String apiType, String question) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("apiType", apiType);
        if (question != null && !question.isBlank()) {
            json.put("question", question);
        }
        return JsonSupport.toJson(json);
    }

    private static String instructionOf(String apiType, String question) {
        return switch (apiType) {
            case MediaMappings.API_ANALYSIS_OCR -> PROMPT_OCR;
            case MediaMappings.API_ANALYSIS_QA -> question;
            default -> PROMPT_DESCRIBE;
        };
    }

    private void recordUsage(Long tenantId, Long userId, Long agentId, ModelRoute route,
                             ChatChunk.Usage usage, Integer latencyMs, boolean success, String errorCode) {
        usageRecorder.record(tenantId, userId, agentId, null, null, route,
                AgentModelConfig.PURPOSE_CHAT, route.credentialMode(), usage,
                usage == null, latencyMs, success, errorCode);
    }

    private static Integer elapsedMs(long startedNanos) {
        long ms = (System.nanoTime() - startedNanos) / 1_000_000L;
        return Integer.valueOf((int) Math.min(Integer.MAX_VALUE, Math.max(0L, ms)));
    }

    private static String normalizeAnalysisType(String raw) {
        if (raw == null || raw.isBlank()) {
            return MediaMappings.API_ANALYSIS_DESCRIBE;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case MediaMappings.API_ANALYSIS_DESCRIBE,
                 MediaMappings.API_ANALYSIS_OCR,
                 MediaMappings.API_ANALYSIS_QA -> upper;
            default -> throw new BizException(ErrorCode.INVALID_PARAM,
                    "不支持的 analysisType：" + raw + "（仅 DESCRIBE / OCR / QA）",
                    Map.of("supportedTypes", List.of(
                            MediaMappings.API_ANALYSIS_DESCRIBE,
                            MediaMappings.API_ANALYSIS_OCR,
                            MediaMappings.API_ANALYSIS_QA)));
        };
    }

    private static String requirePrompt(String apiType, String prompt) {
        String trimmed = prompt == null ? null : prompt.trim();
        if (MediaMappings.API_ANALYSIS_QA.equals(apiType)) {
            if (trimmed == null || trimmed.isEmpty()) {
                throw BizException.invalidParam("analysisType=QA 时必须提供 prompt（要问的问题）");
            }
            if (trimmed.length() > PROMPT_MAX) {
                throw BizException.invalidParam("prompt 不能超过 " + PROMPT_MAX + " 字");
            }
            return trimmed;
        }
        if (trimmed != null && trimmed.length() > PROMPT_MAX) {
            throw BizException.invalidParam("prompt 不能超过 " + PROMPT_MAX + " 字");
        }
        return trimmed == null || trimmed.isEmpty() ? null : trimmed;
    }

    private static String requireKey(MediaAsset asset) {
        String key = asset.getObjectKey();
        if (key == null || key.isBlank()) {
            throw MediaAudit.mediaNotFound();
        }
        return key;
    }
}
