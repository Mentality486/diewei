package com.diewei.application.media;

import com.diewei.application.chat.JsonSupport;
import com.diewei.application.chat.ModelRouteResolver;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.enums.JobType;
import com.diewei.common.port.JobQueue;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.domain.media.entity.AudioProcessingJob;
import com.diewei.domain.media.entity.AudioTranscript;
import com.diewei.domain.media.entity.MediaAsset;
import com.diewei.domain.media.mapper.AudioProcessingJobMapper;
import com.diewei.domain.media.mapper.AudioTranscriptMapper;
import com.diewei.domain.system.entity.AsyncJob;
import com.diewei.domain.system.mapper.AsyncJobMapper;
import com.diewei.gateway.route.ModelRoute;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 音频转写（契约 §17 {@code POST /media/{id}/transcribe} 与
 * {@code GET /media/{id}/transcription}）。
 *
 * <p><b>为什么是异步</b>：一小时的录音转写要几分钟，中间还可能被供应商限流。
 * 同步做会一直占着请求线程，而且失败了用户拿不到任何可重试的句柄。
 *
 * <p><b>三层记录的分工</b>（这是本服务最容易看错的地方）：
 * <ul>
 *   <li>{@code audio_processing_job} —— 业务语义：「这个媒体的这次转写」。
 *       契约 {@code TranscribeResponse.audioJobId} 指的就是它。</li>
 *   <li>{@code async_job} —— 调度语义：重试次数、死信、状态机。
 *       契约 {@code TranscribeResponse.jobId} 指的是它。</li>
 *   <li>{@code audio_transcript} —— 结果：文本、分段、置信度、语言。</li>
 * </ul>
 * 三张表各自被不同的东西驱动（用户轮询 / worker 重试 / 结果展示），
 * 合成一张表就会让「重试」与「重新转写」变成同一个动作。
 *
 * <p><b>未配置 ASR 时明确失败，绝不伪造文本</b>（AGENTS §5 第 2 条）：
 * 本环境没有任何 ASR 供应商（TBD-02 未落地），契约给了 {@code 1806}
 * 这个专门的错误码。这里把任务置 {@code FAILED} 并写清原因，
 * 而不是留一个永远 {@code PENDING} 的任务让前端转到天荒地老。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TranscriptionService {

    /** 支持转写的媒体类型（图片没有音轨）。 */
    private static final String TYPE_AUDIO = MediaAsset.TYPE_AUDIO;

    private final MediaService mediaService;
    private final AudioProcessingJobMapper audioJobMapper;
    private final AudioTranscriptMapper transcriptMapper;
    private final ModelRouteResolver routeResolver;
    private final JobQueue jobQueue;
    private final AsyncJobMapper asyncJobMapper;

    /** 转写发起结果：两个 id 分别对应契约的两个字段。 */
    public record TranscribeTicket(Long asyncJobId, Long audioJobId, String status) {
    }

    /**
     * 发起转写。
     *
     * <p>幂等口径与契约原文一致：「同一媒体已有进行中的转写任务时返回该任务」。
     * 注意这里返回的是<b>已有</b>那个任务的两个 id，不是新建的——客户端据此
     * 可以安全重试而不会把队列塞满同一段音频。
     */
    @Transactional
    public TranscribeTicket transcribe(Long tenantId, Long userId, Long agentId, Long mediaId,
                                       String language, String modelCode) {
        MediaAsset asset = mediaService.requireUsable(tenantId, userId, mediaId);
        if (!TYPE_AUDIO.equals(asset.getMediaType())) {
            throw new BizException(ErrorCode.MEDIA_TYPE_UNSUPPORTED,
                    "只有音频可以转写（当前媒体类型：" + asset.getMediaType() + "）",
                    Map.of("mediaType", asset.getMediaType()));
        }

        AudioProcessingJob existing = audioJobMapper.findInProgressAsr(tenantId, mediaId);
        if (existing != null) {
            Long asyncJobId = findRunningJobId(tenantId, existing.getId());
            log.info("转写任务已在进行中，直接返回 tenantId={} mediaId={} audioJobId={}",
                    tenantId, mediaId, existing.getId());
            return new TranscribeTicket(asyncJobId, existing.getId(),
                    MediaMappings.apiJobStatus(existing.getStatus()));
        }

        // 先确认「有没有可用的 ASR 模型」。没有就立刻失败——不要先建任务再失败，
        // 那样每次点转写都会在表里留一条注定失败的行，用户重试几次就能把
        // 自己的列表刷满噪音。
        ModelRoute route = resolveAsrRouteOrFail(tenantId, userId, agentId, modelCode);

        AudioProcessingJob audioJob = new AudioProcessingJob();
        audioJob.setTenantId(tenantId);
        audioJob.setMediaId(mediaId);
        audioJob.setJobType(AudioProcessingJob.TYPE_ASR);
        audioJob.setStatus(AudioProcessingJob.STATUS_PENDING);
        audioJob.setProvider(route.modelCode());
        audioJob.setAttempts(0);
        audioJobMapper.insert(audioJob);

        // 结果行先建出来（PENDING），让 GET /transcription 在任务排队的
        // 那段时间里返回「还在处理」而不是 404——契约里 TranscriprDto
        // 有 status 字段就是为了表达这个中间态。
        AudioTranscript pending = new AudioTranscript();
        pending.setTenantId(tenantId);
        pending.setMediaId(mediaId);
        pending.setModelId(route.modelId());
        pending.setLanguage(language);
        pending.setTranscript(null);
        pending.setSegments(null);
        pending.setDurationMs(asset.getDurationMs());
        pending.setConfidence(null);
        pending.setStatus(AudioTranscript.STATUS_RUNNING);
        pending.setErrorMessage(null);
        transcriptMapper.upsert(pending);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("mediaId", mediaId);
        payload.put("tenantId", tenantId);
        payload.put("audioJobId", audioJob.getId());
        payload.put("language", language);
        payload.put("modelCode", route.modelCode());
        jobQueue.enqueue(JobType.ASR, "asr:" + audioJob.getId(), JsonSupport.toJson(payload), 4, 3);

        Long asyncJobId = findRunningJobId(tenantId, audioJob.getId());
        log.info("转写任务已入队 tenantId={} mediaId={} audioJobId={} asyncJobId={}",
                tenantId, mediaId, audioJob.getId(), asyncJobId);
        return new TranscribeTicket(asyncJobId, audioJob.getId(), "PENDING");
    }

    /** 取转写结果（{@code GET /media/{id}/transcription}）。 */
    public AudioTranscript transcript(Long tenantId, Long userId, Long mediaId) {
        mediaService.requireOwned(tenantId, userId, mediaId);
        AudioTranscript row = transcriptMapper.findByMedia(tenantId, mediaId);
        if (row == null) {
            // 契约专门给了 1808：媒体存在但从没发起过转写，
            // 这与「媒体不存在」（1801）是两件事，客户端处理方式也不同
            // （前者应该提示「点一下转写」，后者应该清缓存）。
            throw new BizException(ErrorCode.TRANSCRIBE_JOB_NOT_FOUND,
                    "该媒体还没有转写记录，请先调用 POST /media/{id}/transcribe");
        }
        return row;
    }

    /**
     * 解析 ASR 路由；平台没有可用 ASR 模型时抛 {@code 1806}。
     *
     * <p>为什么不直接让 {@code ModelRouteResolver} 抛 {@code 1604}：
     * 对用户来说「平台还没接语音识别」和「你选的模型不可用」是完全不同的
     * 信息，前者只能等平台支持，后者可以自己换模型。
     */
    private ModelRoute resolveAsrRouteOrFail(Long tenantId, Long userId, Long agentId,
                                             String modelCode) {
        try {
            return routeResolver.resolveForPurpose(tenantId, userId, agentId,
                    AgentModelConfig.PURPOSE_ASR, modelCode);
        } catch (BizException e) {
            log.info("ASR 路由不可用 tenantId={} modelCode={}：{}", tenantId, modelCode, e.displayMessage());
            throw new BizException(ErrorCode.ASR_NOT_CONFIGURED,
                    "语音转写服务尚未配置，暂时无法转写音频", null);
        }
    }

    /**
     * 按 dedupKey 反查 {@code async_job} 的 id。
     *
     * <p>为什么不让 {@link JobQueue#enqueue} 直接把 id 返回来：
     * 那个接口返回的是 {@code boolean}（「有没有新入队」），刻意不暴露 id——
     * 队列是通道，通道不该成为业务主键的来源。这里用同一个事务里刚插入的
     * {@code (job_type, dedup_key)} 反查：同一事务能看见自己未提交的行，
     * 所以拿到的一定是刚建的那条。
     *
     * <p>理论上不会返回 null（刚入队成功），但契约把 {@code jobId} 标成可空，
     * 所以不抛异常——客户端按 {@code audioJobId} 轮询同样能用。
     */
    private Long findRunningJobId(Long tenantId, Long audioJobId) {
        AsyncJob job = asyncJobMapper.findActiveByDedup(JobType.ASR.name(), "asr:" + audioJobId);
        return job == null ? null : job.getId();
    }
}
