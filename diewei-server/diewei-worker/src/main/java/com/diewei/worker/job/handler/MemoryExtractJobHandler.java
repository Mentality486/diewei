package com.diewei.worker.job.handler;

import com.diewei.application.chat.JsonSupport;
import com.diewei.application.memory.MemoryExtractService;
import com.diewei.common.enums.JobType;
import com.diewei.domain.system.entity.AsyncJob;
import com.diewei.domain.system.mapper.AsyncJobMapper;
import com.diewei.worker.job.JobEnvelope;
import com.diewei.worker.job.JobHandler;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 记忆抽取处理器（{@code MEMORY_EXTRACT}）。真正的业务在
 * {@link MemoryExtractService}——本类只做「取载荷、查任务状态、调服务」。
 *
 * <p><b>为什么业务不写在这里</b>：抽取逻辑要读 {@code message}、写
 * {@code agent_memory}/{@code memory_source}/{@code memory_confirmation}，
 * 全是应用层关注；而 worker 模块不该认识这些表。放应用层还有一个好处：
 * 同一套逻辑将来可以给「后台补抽」（第 9 批）复用，不必复制。
 *
 * <p><b>载荷从 {@code async_job.payload} 读，不从 Stream 字段读（端到端实测抓出来的）</b>：
 * 入队时 {@code RedisJobQueue} 只往 Stream 写 {@code jobType}/{@code jobId}/{@code tenantId}
 * 三个字段，业务载荷留在 {@code async_job.payload} 列。第一版这里从
 * {@code envelope.fields().get("payload")} 取，永远拿到 null → 报「载荷缺少 tenantId」，
 * 而任务在库里明明是完整的（实测 {@code async_job.payload} 为
 * {@code {"userId":70,"agentId":88,"tenantId":72,"conversationId":52,"assistantMessageId":143}}）。
 * <b>Stream 消息只是「叫醒信号」，库才是真相源</b>：消息体小、重投不带过期载荷、
 * 改载荷不必重投。保留 Stream 字段兜底是为了兼容手工 {@code XADD}（门禁与排障会用）。
 *
 * <p><b>幂等</b>：{@code async_job} 终态直接返回；未终态也允许重跑——
 * {@code MemoryExtractService.apply} 里「同槽位同内容只 reinforce」把重投吸收了。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryExtractJobHandler implements JobHandler {

    private final AsyncJobMapper jobMapper;
    private final MemoryExtractService extractService;

    @Override
    public String jobType() {
        return JobType.MEMORY_EXTRACT.name();
    }

    @Override
    public void handle(JobEnvelope envelope) throws Exception {
        Long jobId = envelope.jobId();
        AsyncJob job = null;
        if (jobId != null) {
            job = jobMapper.findById(jobId);
            if (job != null && job.isTerminal()) {
                log.debug("抽取任务已是终态，跳过 jobId={} status={}", jobId, job.getStatus());
                return;
            }
        }

        JsonNode payload = loadPayload(job, envelope);

        Long tenantId = firstLong(payload, "tenantId");
        if (tenantId == null) {
            tenantId = firstLong(envelope.fields(), "tenantId");
        }
        if (tenantId == null) {
            throw new IllegalArgumentException(
                    "MEMORY_EXTRACT 载荷缺少 tenantId（库与 Stream 都没有）：" + envelope.describe());
        }
        Long messageId = requireLong(payload, "assistantMessageId", envelope);

        int accepted = extractService.extract(tenantId, messageId);
        log.debug("抽取任务完成 jobId={} messageId={} accepted={}", jobId, messageId, accepted);
    }

    /** 先取库里的 payload，缺了再退回 Stream 字段里的 payload 副本。 */
    private static JsonNode loadPayload(AsyncJob job, JobEnvelope envelope) {
        JsonNode node = job == null ? null : JsonSupport.readTree(job.getPayload());
        if (node == null) {
            node = JsonSupport.readTree(envelope.fields().get("payload"));
        }
        if (node == null) {
            node = JsonSupport.readTree("{}");
        }
        return node;
    }

    private static Long firstLong(JsonNode payload, String field) {
        JsonNode value = payload.get(field);
        String raw = value == null || value.isNull() ? null : value.asText();
        return parse(raw);
    }

    private static Long firstLong(java.util.Map<String, String> fields, String field) {
        return parse(fields.get(field));
    }

    private static Long parse(String raw) {
        if (raw == null || raw.isBlank() || "null".equals(raw.trim())) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long requireLong(JsonNode payload, String field, JobEnvelope envelope) {
        Long value = firstLong(payload, field);
        if (value == null) {
            throw new IllegalArgumentException(
                    "MEMORY_EXTRACT 载荷缺少 " + field + "：" + envelope.describe());
        }
        return value;
    }
}
