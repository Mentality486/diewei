package com.diewei.worker.job.handler;

import com.diewei.application.chat.JsonSupport;
import com.diewei.application.knowledge.DocumentParseService;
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
 * 文档解析处理器（{@code DOCUMENT_PARSE}）。
 *
 * <p>本类只做三件事：取载荷、判幂等、调 {@link DocumentParseService}。
 * 业务在应用层——worker 不该认识 {@code knowledge_document} 的字段含义，
 * 也不该依赖 PDFBox（那是 application 的编译期依赖，见
 * {@code diewei-application/pom.xml} 的注释）。
 *
 * <p><b>载荷从库读，Stream 只兜底</b>（与 {@code MemoryExtractJobHandler} 同口径）：
 * {@code RedisJobQueue} 往 Stream 只写 {@code jobType}/{@code jobId}/{@code tenantId}
 * 三个字段，业务载荷在 {@code async_job.payload}。之所以能这样，是因为
 * 入队已改到事务提交之后（D-091）——提交前投递会让 worker 读不到这一行。
 *
 * <p><b>幂等</b>：{@code DocumentParseService} 自己按状态判（READY 直接返回，
 * 已删直接返回），并先清旧块再写，所以重投安全。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentParseJobHandler implements JobHandler {

    private final AsyncJobMapper jobMapper;
    private final DocumentParseService parseService;

    @Override
    public String jobType() {
        return JobType.DOCUMENT_PARSE.name();
    }

    @Override
    public void handle(JobEnvelope envelope) throws Exception {
        Long jobId = envelope.jobId();
        AsyncJob job = null;
        if (jobId != null) {
            job = jobMapper.findById(jobId);
            if (job != null && job.isTerminal()) {
                log.debug("解析任务已是终态，跳过 jobId={} status={}", jobId, job.getStatus());
                return;
            }
        }

        JsonNode payload = loadPayload(job, envelope);
        Long tenantId = firstLong(payload, "tenantId");
        if (tenantId == null) {
            tenantId = envelope.fields().get("tenantId") == null
                    ? null : parseLong(envelope.fields().get("tenantId"));
        }
        if (tenantId == null) {
            throw new IllegalArgumentException(
                    "DOCUMENT_PARSE 载荷缺少 tenantId（库与 Stream 都没有）：" + envelope.describe());
        }
        Long documentId = requireLong(payload, "documentId", envelope);

        int chunks = parseService.parseAndChunk(tenantId, documentId);
        log.debug("解析任务完成 jobId={} documentId={} chunks={}", jobId, documentId, chunks);
    }

    private static JsonNode loadPayload(AsyncJob job, JobEnvelope envelope) {
        JsonNode node = job == null ? null : JsonSupport.readTree(job.getPayload());
        if (node == null || node.isNull()) {
            node = JsonSupport.readTree(envelope.fields().get("payload"));
        }
        return node == null ? JsonSupport.readTree("{}") : node;
    }

    private static Long requireLong(JsonNode payload, String field, JobEnvelope envelope) {
        Long value = firstLong(payload, field);
        if (value == null) {
            throw new IllegalArgumentException(
                    "DOCUMENT_PARSE 载荷缺少 " + field + "：" + envelope.describe());
        }
        return value;
    }

    private static Long firstLong(JsonNode payload, String field) {
        if (payload == null) {
            return null;
        }
        JsonNode node = payload.get(field);
        return node == null || !node.isNumber() ? null : node.asLong();
    }

    private static Long parseLong(String raw) {
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
