package com.diewei.application.media;

import com.diewei.application.chat.JsonSupport;
import com.diewei.application.chat.ModelRouteResolver;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.enums.JobType;
import com.diewei.common.port.JobQueue;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.domain.conversation.entity.Message;
import com.diewei.domain.conversation.mapper.MessageMapper;
import com.diewei.domain.media.entity.SpeechGeneration;
import com.diewei.domain.media.mapper.SpeechGenerationMapper;
import com.diewei.gateway.route.ModelRoute;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 语音合成（契约 §18 {@code POST /messages/{id}/speech} 与
 * {@code GET /messages/{id}/speech}）。
 *
 * <p><b>为什么 POST 返回 202 而不是 200</b>：网关侧合成一段 300 字的中文
 * 要 3~10 秒。同步返回会让「点朗读」这个动作用户体感像卡住，而且失败时
 * 没有可重试的句柄。202 + {@code SpeechDto} 的语义是「已受理，来轮询」。
 *
 * <p><b>{@code text_content} 必须落库</b>（列 {@code NOT NULL}）：合成的输入
 * 是消息正文，而消息可以被用户删掉。合成结果要保留以备审计（谁在什么时候
 * 让谁念了哪段话），所以正文在创建时就冻结一份到 {@code speech_generation}。
 * 这不是冗余存储，是取证的必然代价。
 *
 * <p><b>未配置 TTS 时 {@code 1807}，但文本依然可读</b>（AC-MM-04）：
 * 契约专门写了这条，因为「朗读不可用」不应该影响用户看消息。
 * 所以这里既不删除消息、不写任何失败标志到消息行，也不影响后续重试。
 *
 * <p><b>音色从哪来</b>：契约原文「音色由 agent_persona 决定」，但
 * {@code agent_persona} 表里没有 {@code voice_code} 列（D-107 已登记这个缺口）。
 * 当前实现顺序是「请求显式指定 &gt; 平台默认音色」。不退回「按人格气质猜音色」：
 * 猜错了用户没法调，而显式默认值至少是可预期、可文档化的。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SpeechService {

    /** 单次合成的文本上限：沿用消息正文上限，超长合成会撞上游 input 限制。 */
    public static final int TEXT_MAX = Message.MAX_CONTENT_LENGTH;

    /** 平台默认音色。 */
    public static final String DEFAULT_VOICE_CODE = "zh-CN-female-01";

    /** PROCESSING 时建议的重试间隔（秒）。 */
    private static final int RETRY_AFTER_SECONDS = 3;

    private final MediaService mediaService;
    private final SpeechGenerationMapper speechMapper;
    private final MessageMapper messageMapper;
    private final ModelRouteResolver routeResolver;
    private final JobQueue jobQueue;

    /**
     * 发起合成。
     *
     * <p>幂等口径：同一消息已有 {@code READY} 记录直接返回它（重复点朗读
     * 不该重复扣 token）；已有 {@code PENDING}/{@code GENERATING} 返回现有的
     * （避免同一句话在队列里排三次）。
     */
    @Transactional
    public SpeechGeneration synthesize(Long tenantId, Long userId, Long agentId, Long messageId,
                                       String voiceCode, String modelCode) {
        Message message = requireMessage(tenantId, userId, messageId);
        String text = message.getContent();
        if (text == null || text.isBlank()) {
            throw BizException.invalidParam("这条消息没有可朗读的文本（可能是纯图片或已被清空）");
        }
        if (text.length() > TEXT_MAX) {
            throw BizException.invalidParam("文本超过单次合成上限 " + TEXT_MAX + " 字");
        }

        SpeechGeneration ready = speechMapper.findLatestByMessage(tenantId, userId, messageId);
        if (ready != null && SpeechGeneration.STATUS_READY.equals(ready.getStatus())
                && ready.getOutputMediaId() != null) {
            log.info("该消息已有可用语音，直接返回 tenantId={} messageId={} id={}",
                    tenantId, messageId, ready.getId());
            return ready;
        }
        SpeechGeneration inProgress = speechMapper.findInProgress(tenantId, userId, messageId);
        if (inProgress != null) {
            log.info("该消息的语音正在生成，返回现有任务 tenantId={} messageId={} id={}",
                    tenantId, messageId, inProgress.getId());
            return inProgress;
        }

        ModelRoute route = resolveTtsRouteOrFail(tenantId, userId, agentId, modelCode);
        String voice = voiceCode == null || voiceCode.isBlank()
                ? DEFAULT_VOICE_CODE : voiceCode.trim();

        SpeechGeneration row = new SpeechGeneration();
        row.setTenantId(tenantId);
        row.setUserId(userId);
        row.setMessageId(messageId);
        row.setModelId(route.modelId());
        row.setVoiceCode(voice);
        row.setTextContent(text);
        row.setOutputMediaId(null);
        row.setStatus(SpeechGeneration.STATUS_PENDING);
        row.setErrorMessage(null);
        row.setLatencyMs(null);
        speechMapper.insert(row);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("speechId", row.getId());
        payload.put("tenantId", tenantId);
        payload.put("userId", userId);
        payload.put("messageId", messageId);
        payload.put("voiceCode", voice);
        payload.put("modelCode", route.modelCode());
        payload.put("textLength", text.length());
        jobQueue.enqueue(JobType.TTS, "tts:" + row.getId(), JsonSupport.toJson(payload), 4, 3);

        log.info("语音合成已入队 tenantId={} messageId={} speechId={} voice={} chars={}",
                tenantId, messageId, row.getId(), voice, text.length());
        return row;
    }

    /**
     * 查询合成状态（{@code GET /messages/{id}/speech}）。
     *
     * <p>找不到记录时不是 404 而是 1807，理由：契约里这个 GET 的错误码
     * 只有 {@code 1302}（消息不存在）与 {@code 1807}（TTS 未配置）。
     * 「消息存在但从没合成过」在语义上等价于「朗读功能不可用」，
     * 直接报 1807 比造一个契约里没有的 404 更贴合契约。
     */
    public SpeechGeneration latest(Long tenantId, Long userId, Long messageId) {
        requireMessage(tenantId, userId, messageId);
        SpeechGeneration row = speechMapper.findLatestByMessage(tenantId, userId, messageId);
        if (row == null) {
            throw new BizException(ErrorCode.TTS_NOT_CONFIGURED,
                    "这条消息还没有生成过语音", null);
        }
        return row;
    }

    /** PROCESSING 时给的重试间隔。 */
    public static int retryAfterSeconds() {
        return RETRY_AFTER_SECONDS;
    }

    /** 音频的签名下载地址（READY 但对象已被清理时为 null）。 */
    public String audioUrl(SpeechGeneration row) {
        if (row == null || row.getOutputMediaId() == null) {
            return null;
        }
        return mediaService.signedUrlIfPresent(row.getTenantId(), row.getOutputMediaId());
    }

    /** 语音对应的媒体行（出口时要它的过期时间与时长）。 */
    public Optional<com.diewei.domain.media.entity.MediaAsset> audioAsset(SpeechGeneration row) {
        if (row == null || row.getOutputMediaId() == null) {
            return Optional.empty();
        }
        return mediaService.findInTenant(row.getTenantId(), row.getOutputMediaId());
    }

    private Message requireMessage(Long tenantId, Long userId, Long messageId) {
        if (messageId == null) {
            throw BizException.invalidParam("messageId 不能为空");
        }
        return messageMapper.findOwned(messageId, tenantId, userId)
                .orElseThrow(() -> new BizException(ErrorCode.MESSAGE_NOT_FOUND,
                        "消息不存在或不属于当前用户", Map.of("messageId", messageId)));
    }

    /**
     * 解析 TTS 路由；平台没有可用 TTS 模型时抛 {@code 1807}。
     *
     * <p>与 {@code TranscriptionService} 同口径：把「平台没接语音合成」
     * 与「你选的模型不可用」分开报，前者只能等平台。
     */
    private ModelRoute resolveTtsRouteOrFail(Long tenantId, Long userId, Long agentId,
                                             String modelCode) {
        try {
            return routeResolver.resolveForPurpose(tenantId, userId, agentId,
                    AgentModelConfig.PURPOSE_TTS, modelCode);
        } catch (BizException e) {
            log.info("TTS 路由不可用 tenantId={} modelCode={}：{}", tenantId, modelCode, e.displayMessage());
            throw new BizException(ErrorCode.TTS_NOT_CONFIGURED,
                    "语音合成服务尚未配置，暂时无法朗读（消息文本不受影响）", null);
        }
    }
}
