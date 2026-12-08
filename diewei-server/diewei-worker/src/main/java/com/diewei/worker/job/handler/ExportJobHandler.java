package com.diewei.worker.job.handler;

import com.diewei.application.billing.DataExportService;
import com.diewei.application.chat.JsonSupport;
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
 * 数据导出处理器（{@code EXPORT}）。
 *
 * <p>只做四件事：取载荷、判幂等、调 {@link DataExportService} 生成、把结果写回任务行。
 *
 * <p><b>为什么本 handler 自己写 {@code async_job.result}，而不是靠运行时收尾</b>：
 * {@code WorkerRuntime.closeJobAsSucceeded} 调的是 {@code markSucceededFromAny(jobId, null)}，
 * 它会把 {@code result} 置为 {@code null}。导出结果（objectKey/size/expires）必须留存给
 * 状态接口签发下载链接，所以这里生成后立即 {@code markSucceeded(jobId, result)} 落库。
 * 之后运行时再调 {@code markSucceededFromAny}——其 WHERE 限定 {@code status IN ('PENDING','RUNNING')}，
 * 此时行已是 {@code SUCCEEDED}，更新影响 0 行，不会把 result 冲掉（这是刻意依赖的执行顺序）。
 *
 * <p><b>幂等</b>：任务已是终态直接返回；{@code markSucceeded} 无条件按 id 更新，重投重复执行
 * 也只是重新生成一份包并覆盖结果（对象键含 jobId+时间戳，会留旧对象，但导出是只读操作，
 * 重复无副作用）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExportJobHandler implements JobHandler {

    private final AsyncJobMapper jobMapper;
    private final DataExportService exportService;

    @Override
    public String jobType() {
        return JobType.EXPORT.name();
    }

    @Override
    public void handle(JobEnvelope envelope) throws Exception {
        Long jobId = envelope.jobId();
        if (jobId == null) {
            throw new IllegalArgumentException("EXPORT 任务缺少 jobId：" + envelope.describe());
        }
        AsyncJob job = jobMapper.findById(jobId);
        if (job == null) {
            throw new IllegalStateException("EXPORT 任务行不存在 jobId=" + jobId);
        }
        if (job.isTerminal()) {
            log.debug("导出任务已是终态，跳过 jobId={} status={}", jobId, job.getStatus());
            return;
        }

        JsonNode payload = loadPayload(job, envelope);
        Long tenantId = firstLong(payload, "tenantId");
        if (tenantId == null) {
            tenantId = parseLong(envelope.fields().get("tenantId"));
        }
        Long userId = firstLong(payload, "userId");
        if (tenantId == null || userId == null) {
            throw new IllegalArgumentException(
                    "EXPORT 载荷缺少 tenantId/userId：" + envelope.describe());
        }

        String resultJson = exportService.generate(tenantId, userId, jobId);
        jobMapper.markSucceeded(jobId, resultJson);
        log.debug("导出任务完成 jobId={} userId={}", jobId, userId);
    }

    private static JsonNode loadPayload(AsyncJob job, JobEnvelope envelope) {
        JsonNode node = job == null ? null : JsonSupport.readTree(job.getPayload());
        if (node == null || node.isNull()) {
            node = JsonSupport.readTree(envelope.fields().get("payload"));
        }
        return node == null ? JsonSupport.readTree("{}") : node;
    }

    private static Long firstLong(JsonNode payload, String field) {
        if (payload == null) {
            return null;
        }
        JsonNode node = payload.get(field);
        return node == null || !node.isNumber() ? null : node.asLong();
    }

    private static Long parseLong(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
