package com.diewei.application.billing;

import com.diewei.application.chat.JsonSupport;
import com.diewei.common.enums.JobType;
import com.diewei.common.port.JobQueue;
import com.diewei.common.port.StorageGateway;
import com.diewei.domain.system.entity.AsyncJob;
import com.diewei.domain.system.mapper.AsyncJobMapper;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;

/**
 * 数据导出申请的受理与查询（契约 {@code /account/export-request}）。
 *
 * <p><b>为什么是异步</b>：导出要跨 6 张表聚合可能几十 MB 的数据，同步做会占满一条请求线程
 * 并随用户数据量线性变慢。这里只负责「落一条 EXPORT 任务 + 叫醒 worker」，立刻返回
 * {@code PROCESSING}；worker 生成后把结果写回 {@code async_job.result}，用户再轮询拿下载链接。
 *
 * <p><b>去重键每次唯一（带毫秒时间戳）</b>：{@code ux_async_job_dedup} 把 {@code SUCCEEDED}
 * 也算占用（D-109 同类坑）。若用固定键 {@code export:{userId}}，一次导出成功后，
 * 该用户**永远**不能再发起第二次导出（插入撞索引、恒返回旧任务）。所以键里带
 * {@code now} 毫秒。真正要防的「并发重复发起」由先查 {@link AsyncJobMapper#findLatestExport}
 * 处理：最近一条仍在 {@code PENDING/RUNNING} 时直接返回它，不重复入队。
 */
@Service
public class AccountExportService {

    private final JobQueue jobQueue;
    private final AsyncJobMapper jobMapper;
    private final StorageGateway storageGateway;

    public AccountExportService(JobQueue jobQueue, AsyncJobMapper jobMapper, StorageGateway storageGateway) {
        this.jobQueue = jobQueue;
        this.jobMapper = jobMapper;
        this.storageGateway = storageGateway;
    }

    /**
     * 发起导出。已有进行中的导出任务时直接返回该任务（不重复创建）。
     *
     * @return 当前导出任务视图；理论上入队后必能查到，查不到返回 {@code null}
     */
    public ExportRequestView begin(Long tenantId, Long userId) {
        AsyncJob latest = jobMapper.findLatestExport(tenantId, userId);
        if (latest != null && isProcessing(latest)) {
            return toView(latest);
        }
        String dedupKey = "export:" + userId + ":" + System.currentTimeMillis();
        String payload = JsonSupport.toJson(Map.of("tenantId", tenantId, "userId", userId));
        jobQueue.enqueue(JobType.EXPORT, tenantId, dedupKey, payload, 5, 3);

        AsyncJob job = jobMapper.findLatestExport(tenantId, userId);
        return job == null ? null : toView(job);
    }

    /** 查询最近一次导出状态；从未发起过返回 {@code null}（接口 data=null）。 */
    public ExportRequestView status(Long tenantId, Long userId) {
        AsyncJob job = jobMapper.findLatestExport(tenantId, userId);
        return job == null ? null : toView(job);
    }

    private static boolean isProcessing(AsyncJob job) {
        return AsyncJob.STATUS_PENDING.equals(job.getStatus())
                || AsyncJob.STATUS_RUNNING.equals(job.getStatus());
    }

    private ExportRequestView toView(AsyncJob job) {
        String apiStatus = mapStatus(job.getStatus());
        Instant expiresAt = null;
        Long sizeBytes = null;
        String downloadUrl = null;

        if (AsyncJob.STATUS_SUCCEEDED.equals(job.getStatus())) {
            JsonNode result = JsonSupport.readTree(job.getResult());
            if (result != null) {
                if (result.hasNonNull("expiresAt")) {
                    expiresAt = parseInstant(result.get("expiresAt").asText());
                }
                if (result.hasNonNull("sizeBytes")) {
                    sizeBytes = result.get("sizeBytes").asLong();
                }
                String objectKey = result.hasNonNull("objectKey") ? result.get("objectKey").asText() : null;
                boolean expired = expiresAt != null && Instant.now().isAfter(expiresAt);
                if (expired) {
                    apiStatus = "EXPIRED";
                } else if (objectKey != null) {
                    apiStatus = "READY";
                    downloadUrl = storageGateway.presignGet(objectKey, StorageGateway.DEFAULT_GET_TTL);
                }
            }
        }
        return new ExportRequestView(job.getId(), apiStatus, job.getCreatedAt(), expiresAt, sizeBytes, downloadUrl);
    }

    /** 库状态 → 契约三态。 */
    private static String mapStatus(String dbStatus) {
        if (AsyncJob.STATUS_PENDING.equals(dbStatus) || AsyncJob.STATUS_RUNNING.equals(dbStatus)) {
            return "PROCESSING";
        }
        if (AsyncJob.STATUS_SUCCEEDED.equals(dbStatus)) {
            return "READY";
        }
        return "FAILED";
    }

    private static Instant parseInstant(String text) {
        try {
            return Instant.parse(text);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
