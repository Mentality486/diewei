package com.diewei.application.admin;

import com.diewei.application.knowledge.KnowledgeMappings;
import com.diewei.domain.knowledge.model.KnowledgeStorageRow;
import com.diewei.domain.system.entity.AsyncJob;
import com.diewei.domain.system.entity.JobExecutionLog;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 后台视图（契约 §28 三个端点的响应结构）。
 *
 * <p><b>为什么单独一个文件而不是塞进 {@code KnowledgeViews}</b>：这组结构
 * 供后台用，规则与用户端不同——{@code AR-07} 专门禁止
 * {@code com.diewei.admin..} 下的 record 出现 {@code content}/{@code text}/
 * {@code prompt} 等字段名。把它们与用户端视图混在一个文件里，
 * 下次有人「顺手复用」一个带 {@code content} 的视图给后台就直接破红线。
 * 物理隔开后，违反规则要主动跨文件引用，会被 review 拦下。
 *
 * <p><b>只给键名不给值</b>：{@code payloadKeys} 让运维能看出「这条任务
 * 在处理哪个文档」，但不把 {@code objectKey}、{@code textLength} 之类的
 * 实际值吐出去。任务载荷里可能含用户输入片段（比如 ASR 的语言、TTS 的
 * 音色偏好），值出口就构成隐私泄露面。
 */
public final class AdminViews {

    private AdminViews() {
    }

    /** 契约 {@code JobDto}（不含 payload 正文）。 */
    public record JobView(Long id,
                          String jobType,
                          String status,
                          Integer attempts,
                          Integer maxAttempts,
                          Long tenantId,
                          Long userId,
                          Instant scheduledAt,
                          Instant startedAt,
                          Instant finishedAt,
                          String errorMessage,
                          Instant createdAt) {

        /**
         * 从实体转换。
         *
         * <p>{@code userId} 取自载荷里的 {@code userId}——{@code async_job} 表
         * 本身没有这一列（只有 {@code tenant_id}）。取不到就是 null，
         * 不编造 0（0 会被前端当成真实用户 id）。
         */
        public static JobView of(AsyncJob job, String apiJobType, Long userId) {
            return new JobView(
                    job.getId(),
                    apiJobType,
                    KnowledgeMappings.apiJobStatus(job.getStatus()),
                    job.getAttempts(),
                    job.getMaxAttempts(),
                    job.getTenantId(),
                    userId,
                    job.getScheduledAt(),
                    job.getStartedAt(),
                    job.getFinishedAt(),
                    KnowledgeMappings.sanitize(job.getErrorMessage(), 500),
                    job.getCreatedAt());
        }
    }

    /** 契约 {@code JobList}。 */
    public record JobList(List<JobView> items, long total, int page, int size) {
        public static JobList of(List<JobView> items, long total, int page, int size) {
            return new JobList(items, total, page, size);
        }
    }

    /** 契约 {@code JobDetailDto}：{@code payloadKeys} 只有键名，{@code executions} 无堆栈原文。 */
    public record JobDetailView(JobView job, List<String> payloadKeys, List<ExecutionView> executions) {
        public static JobDetailView of(JobView job, List<String> payloadKeys,
                                       List<ExecutionView> executions) {
            return new JobDetailView(job, payloadKeys == null ? List.of() : payloadKeys,
                    executions == null ? List.of() : executions);
        }
    }

    /** 契约 {@code JobExecutionDto}。 */
    public record ExecutionView(Integer attemptNo,
                                String workerId,
                                String status,
                                Integer durationMs,
                                String errorMessage,
                                String stackDigest,
                                Instant startedAt) {

        public static ExecutionView of(JobExecutionLog row) {
            return new ExecutionView(
                    row.getAttemptNo(),
                    row.getWorkerId(),
                    KnowledgeMappings.apiExecutionStatus(row.getStatus()),
                    row.getDurationMs(),
                    KnowledgeMappings.sanitize(row.getErrorMessage(), 500),
                    row.getStackDigest(),
                    row.getStartedAt());
        }

        public static List<ExecutionView> of(List<JobExecutionLog> rows) {
            List<ExecutionView> views = new ArrayList<>();
            if (rows == null) {
                return views;
            }
            for (JobExecutionLog row : rows) {
                views.add(of(row));
            }
            return views;
        }
    }

    /** 契约 {@code KnowledgeStorageDto}。 */
    public record StorageView(Long spaceId,
                             String spaceName,
                             Long agentId,
                             Integer docCount,
                             Integer chunkCount,
                             Long totalBytes,
                             Instant updatedAt) {

        /**
         * 从聚合行转换。
         *
         * <p>{@code count(*)} 与 {@code sum()} 在 PG 返回 {@code bigint}，
         * 而契约是 {@code int32}。这里显式收窄并夹到 {@code Integer.MAX_VALUE}：
         * 直接强转一个超大的 long 会变成负数，前端会显示「-2147483648 个文档」。
         */
        public static StorageView of(KnowledgeStorageRow row) {
            return new StorageView(
                    row.getSpaceId(),
                    row.getSpaceName(),
                    row.getAgentId(),
                    intOf(row.getDocCount()),
                    intOf(row.getChunkCount()),
                    row.getTotalBytes(),
                    row.getUpdatedAt());
        }

        private static Integer intOf(Long value) {
            if (value == null) {
                return 0;
            }
            return value > Integer.MAX_VALUE ? Integer.MAX_VALUE : value.intValue();
        }
    }

    /** 契约 {@code OffsetPageOfKnowledgeStorageDto}。 */
    public record StoragePage(List<StorageView> items, long total, int page, int size) {
        public static StoragePage of(List<StorageView> items, long total, int page, int size) {
            return new StoragePage(items, total, page, size);
        }
    }

    /** 契约 {@code CleanupTaskDto}。 */
    public record CleanupTaskView(Long id,
                                  Long mediaId,
                                  String reason,
                                  String status,
                                  Integer beforeCount,
                                  Integer afterCount,
                                  Instant executeAt,
                                  Instant finishedAt,
                                  String errorMessage) {

        public static CleanupTaskView of(com.diewei.domain.media.entity.MediaCleanupTask task) {
            return new CleanupTaskView(
                    task.getId(),
                    task.getMediaId(),
                    task.getReason(),
                    KnowledgeMappings.apiCleanupStatus(task.getStatus()),
                    task.getBeforeCount(),
                    task.getAfterCount(),
                    task.getExecuteAt(),
                    task.getFinishedAt(),
                    KnowledgeMappings.sanitize(task.getErrorMessage(), 500));
        }

        public static List<CleanupTaskView> of(
                List<com.diewei.domain.media.entity.MediaCleanupTask> rows) {
            List<CleanupTaskView> views = new ArrayList<>();
            if (rows == null) {
                return views;
            }
            for (com.diewei.domain.media.entity.MediaCleanupTask row : rows) {
                views.add(of(row));
            }
            return views;
        }
    }

    /** 契约 {@code OffsetPageOfCleanupTaskDto}。 */
    public record CleanupTaskPage(List<CleanupTaskView> items, long total, int page, int size) {
        public static CleanupTaskPage of(List<CleanupTaskView> items, long total, int page, int size) {
            return new CleanupTaskPage(items, total, page, size);
        }
    }

    /**
     * 载荷的键名列表（只有键，没有值）。
     *
     * <p>解析失败返空列表而不是抛异常：后台列表页不该因为一条脏载荷整页 500。
     */
    public static List<String> payloadKeysOf(String payloadJson) {
        Map<String, Object> parsed = JsonPayloadKeys.parse(payloadJson);
        return new ArrayList<>(parsed.keySet());
    }
}
