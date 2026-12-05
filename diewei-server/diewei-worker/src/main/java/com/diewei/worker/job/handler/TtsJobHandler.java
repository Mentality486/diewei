package com.diewei.worker.job.handler;

import com.diewei.application.chat.JsonSupport;
import com.diewei.application.chat.ModelRouteResolver;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.enums.JobType;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.domain.media.entity.SpeechGeneration;
import com.diewei.domain.media.mapper.SpeechGenerationMapper;
import com.diewei.domain.system.entity.AsyncJob;
import com.diewei.domain.system.mapper.AsyncJobMapper;
import com.diewei.worker.job.JobEnvelope;
import com.diewei.worker.job.JobHandler;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 语音合成处理器（{@code TTS}）。
 *
 * <p><b>本环境没有 TTS 供应商</b>（TBD-02 未落地，{@code model_definition}
 * 里没有 {@code TYPE_TTS} 模型；FREE 套餐的 {@code features.tts} 也是 false）。
 * 与 {@code AsrJobHandler} 同样的处理：先把 {@code speech_generation}
 * 标成 {@code FAILED} 并写明原因，再抛异常让任务如实失败。
 *
 * <p><b>契约 AC-MM-04 的落地方式</b>：「TTS 不可用时消息文本仍然可读」。
 * 这条不是靠本处理器保证的，而是靠两件事：①{@code POST /messages/{id}/speech}
 * 在入队前就解析 TTS 路由，没有就 1807 拒绝，不产生任何任务；
 * ②{@code GET /messages/{id}/speech} 在 FAILED 时返回 200 + reason，
 * 而消息正文在 {@code GET /messages} 里，本来就与语音无关。
 * 所以「朗读坏了」从来不会连带「消息看不到」。
 *
 * <p><b>为什么现在不做真实调用</b>：与 ASR 同一个理由——没有可验证的
 * TTS 接口形态（返回二进制还是返回 URL、流式还是整段、音色标识怎么命名）。
 * 等 TBD-02 落地后，在 {@code SpeechGeneration.outputMediaId} 上接一个
 * 产出媒体文件的上游即可，链路其余部分不变。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TtsJobHandler implements JobHandler {

    private final AsyncJobMapper jobMapper;
    private final SpeechGenerationMapper speechMapper;
    private final ModelRouteResolver routeResolver;

    @Override
    public String jobType() {
        return JobType.TTS.name();
    }

    @Override
    public void handle(JobEnvelope envelope) throws Exception {
        Long jobId = envelope.jobId();
        AsyncJob job = jobId == null ? null : jobMapper.findById(jobId);
        if (job != null && job.isTerminal()) {
            log.debug("合成任务已是终态，跳过 jobId={} status={}", jobId, job.getStatus());
            return;
        }
        JsonNode payload = loadPayload(job, envelope);
        Long speechId = longOf(payload, "speechId");
        if (speechId == null) {
            speechId = parseLong(envelope.fields().get("speechId"));
        }
        if (speechId == null) {
            throw new IllegalArgumentException(
                    "TTS 载荷缺少 speechId（库与 Stream 都没有）：" + envelope.describe());
        }

        Long tenantId = longOf(payload, "tenantId");
        Long userId = longOf(payload, "userId");
        Long ownerId = userId == null ? tenantId : userId;
        SpeechGeneration speech = (tenantId == null || ownerId == null)
                ? null : speechMapper.findOwned(tenantId, ownerId, speechId);
        if (speech == null) {
            log.info("合成任务行已不存在，跳过 speechId={}", speechId);
            return;
        }
        if (SpeechGeneration.STATUS_READY.equals(speech.getStatus())) {
            log.debug("合成任务已有音频，跳过 speechId={}", speechId);
            return;
        }

        Long agentId = longOf(payload, "agentId");
        Long messageId = speech.getMessageId();
        boolean configured;
        try {
            routeResolver.resolveForPurpose(speech.getTenantId(), userId, agentId,
                    AgentModelConfig.PURPOSE_TTS, null);
            configured = true;
        } catch (RuntimeException e) {
            configured = false;
        }

        String reason = configured
                ? "语音合成上游调用尚未接入（TBD-02 适配器未交付）"
                : "平台尚未配置语音合成模型";
        speechMapper.markGenerating(speechId);
        speechMapper.markFailed(speechId, reason, null);
        log.warn("语音合成失败 speechId={} messageId={} reason={}", speechId, messageId, reason);
        throw new BizException(ErrorCode.TTS_NOT_CONFIGURED,
                "语音合成失败：" + reason, null);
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
