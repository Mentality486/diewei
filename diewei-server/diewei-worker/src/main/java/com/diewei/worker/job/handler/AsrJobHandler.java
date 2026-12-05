package com.diewei.worker.job.handler;

import com.diewei.application.chat.JsonSupport;
import com.diewei.application.chat.ModelRouteResolver;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.enums.JobType;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.domain.media.entity.AudioProcessingJob;
import com.diewei.domain.media.entity.AudioTranscript;
import com.diewei.domain.media.mapper.AudioProcessingJobMapper;
import com.diewei.domain.media.mapper.AudioTranscriptMapper;
import com.diewei.domain.system.entity.AsyncJob;
import com.diewei.domain.system.mapper.AsyncJobMapper;
import com.diewei.worker.job.JobEnvelope;
import com.diewei.worker.job.JobHandler;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 语音转写处理器（{@code ASR}）。
 *
 * <p><b>本环境没有 ASR 供应商</b>（TBD-02 未落地，{@code model_definition}
 * 里没有任何 {@code TYPE_ASR} 模型）。所以这里的行为是：
 * 把 {@code audio_processing_job} 与 {@code audio_transcript} 标成
 * {@code FAILED} 并带上 1806 的原因，然后抛异常让任务如实失败。
 *
 * <p><b>为什么抛异常而不是「标失败后正常返回」</b>：如果正常返回，
 * {@code async_job} 会显示 {@code SUCCEEDED}，运维在后台看到「任务全部成功、
 * 但用户都说转写没结果」，这是最坏的一种可观测性。抛异常让任务在
 * {@code async_job} 里也是失败，两处口径一致。代价是每次请求会重试
 * {@code max_attempts} 次——所以 {@code TranscriptionService} 在入队前
 * 就先解析 ASR 路由，没有就直接 1806 拒绝，**根本不会走到本处理器**。
 * 本处理器是「配置存在但上游挂了」与「配置被中途摘掉」的兜底。
 *
 * <p><b>为什么不做真实调用</b>：AGENTS §5 第 10 条禁止编造不确定的第三方能力。
 * 现在没有可验证的 ASR 接口形态（音频怎么传、结果怎么回、有无进度回调），
 * 写一个「看起来能跑」的 HTTP 调用就是伪造。等 TBD-02 落地后在这里补
 * {@code AsrProvider} 适配器即可——任务链路、状态机、错误码都已经就位。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AsrJobHandler implements JobHandler {

    private final AsyncJobMapper jobMapper;
    private final AudioProcessingJobMapper audioJobMapper;
    private final AudioTranscriptMapper transcriptMapper;
    private final ModelRouteResolver routeResolver;

    @Override
    public String jobType() {
        return JobType.ASR.name();
    }

    @Override
    public void handle(JobEnvelope envelope) throws Exception {
        Long jobId = envelope.jobId();
        AsyncJob job = jobId == null ? null : jobMapper.findById(jobId);
        if (job != null && job.isTerminal()) {
            log.debug("转写任务已是终态，跳过 jobId={} status={}", jobId, job.getStatus());
            return;
        }
        JsonNode payload = loadPayload(job, envelope);
        Long tenantId = longOf(payload, "tenantId");
        if (tenantId == null) {
            tenantId = parseLong(envelope.fields().get("tenantId"));
        }
        Long audioJobId = longOf(payload, "audioJobId");
        Long mediaId = longOf(payload, "mediaId");
        if (tenantId == null || audioJobId == null || mediaId == null) {
            throw new IllegalArgumentException(
                    "ASR 载荷缺少 tenantId/audioJobId/mediaId（库与 Stream 都没有）："
                            + envelope.describe());
        }

        AudioProcessingJob audioJob = audioJobMapper.findOwned(tenantId, audioJobId);
        if (audioJob == null) {
            log.info("转写子任务已不存在，跳过 audioJobId={}", audioJobId);
            return;
        }
        if (AudioProcessingJob.STATUS_SUCCEEDED.equals(audioJob.getStatus())) {
            log.debug("转写子任务已完成，跳过 audioJobId={}", audioJobId);
            return;
        }

        Long userId = longOf(payload, "userId");
        Long agentId = longOf(payload, "agentId");

        boolean configured;
        try {
            routeResolver.resolveForPurpose(tenantId, userId, agentId,
                    AgentModelConfig.PURPOSE_ASR, null);
            configured = true;
        } catch (RuntimeException e) {
            configured = false;
        }

        String reason = configured
                ? "语音识别上游调用尚未接入（TBD-02 适配器未交付）"
                : "平台尚未配置语音识别模型";
        audioJobMapper.markRunning(audioJobId);
        audioJobMapper.markFailed(audioJobId, reason);
        failTranscript(tenantId, mediaId, reason);
        throw new BizException(ErrorCode.ASR_NOT_CONFIGURED,
                "语音转写失败：" + reason, null);
    }

    private void failTranscript(Long tenantId, Long mediaId, String reason) {
        try {
            AudioTranscript existing = transcriptMapper.findByMedia(tenantId, mediaId);
            if (existing == null) {
                return;
            }
            existing.setStatus(AudioTranscript.STATUS_FAILED);
            existing.setErrorMessage(reason);
            transcriptMapper.upsert(existing);
        } catch (RuntimeException e) {
            // 主错误已经在往上抛的路上，这里再抛会掩盖真正的原因。
            log.error("写转写失败记录失败 tenantId={} mediaId={}：{}", tenantId, mediaId, e.toString());
        }
    }

    private static JsonNode loadPayload(AsyncJob job, JobEnvelope envelope) {
        JsonNode node = job == null ? null : JsonSupport.readTree(job.getPayload());
        if (node == null) {
            node = JsonSupport.readTree(envelope.fields().get("payload"));
        }
        return node == null ? JsonSupport.readTree("{}") : node;
    }

    private static Long longOf(JsonNode payload, String field) {
        if (payload == null) {
            return null;
        }
        JsonNode node = payload.get(field);
        return node == null || !node.isNumber() ? null : node.asLong();
    }

    private static Long parseLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
