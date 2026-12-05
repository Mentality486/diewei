package com.diewei.worker.job.handler;

import com.diewei.application.chat.JsonSupport;
import com.diewei.application.media.MediaService;
import com.diewei.common.enums.JobType;
import com.diewei.domain.media.entity.MediaCleanupTask;
import com.diewei.domain.media.mapper.MediaAssetMapper;
import com.diewei.domain.media.mapper.MediaCleanupTaskMapper;
import com.diewei.domain.system.entity.AsyncJob;
import com.diewei.domain.system.mapper.AsyncJobMapper;
import com.diewei.worker.job.JobEnvelope;
import com.diewei.worker.job.JobHandler;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 媒体清理处理器（{@code MEDIA_CLEANUP}）。
 *
 * <p><b>清两样东西</b>：对象存储里的字节，和 {@code media_asset} 行里的引用。
 * 行不能物理删（审计要留），所以是「对象删掉 + 状态置 DELETED」。
 * 顺序必须是<b>先删对象再改行</b>：反过来的话，删对象失败就再也没有
 * 任何记录指向那个对象了——它会永远留在桶里，成为看不见的存储账单。
 *
 * <p><b>为什么对象不存在也算成功</b>：S3 的 DELETE 是幂等的，不存在的 key
 * 返回 204。重投时会走到这里，把「已经删过了」当成失败会让任务永远
 * 重试到死信，而实际上该做的事已经做完了。
 *
 * <p><b>{@code countInProgress} 与 {@code claim}</b>：同一媒体可能因为
 * 「用户删除」和「过期扫描」被建两条清理任务，两条同时跑到这里会都去删
 * 同一个对象。用 {@code claim}（只认 PENDING 的原子更新）把并发收成一条。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MediaCleanupJobHandler implements JobHandler {

    private final AsyncJobMapper jobMapper;
    private final MediaCleanupTaskMapper cleanupMapper;
    private final MediaAssetMapper assetMapper;
    private final MediaService mediaService;

    @Override
    public String jobType() {
        return JobType.MEDIA_CLEANUP.name();
    }

    @Override
    public void handle(JobEnvelope envelope) throws Exception {
        Long jobId = envelope.jobId();
        AsyncJob job = jobId == null ? null : jobMapper.findById(jobId);
        if (job != null && job.isTerminal()) {
            log.debug("清理任务已是终态，跳过 jobId={} status={}", jobId, job.getStatus());
            return;
        }
        JsonNode payload = loadPayload(job, envelope);
        Long taskId = longOf(payload, "taskId");
        if (taskId == null) {
            taskId = longOf(envelope, "taskId");
        }
        if (taskId == null) {
            throw new IllegalArgumentException(
                    "MEDIA_CLEANUP 载荷缺少 taskId（库与 Stream 都没有）：" + envelope.describe());
        }

        MediaCleanupTask task = cleanupMapper.selectById(taskId);
        if (task == null) {
            log.info("清理任务行已不存在，跳过 taskId={}", taskId);
            return;
        }
        if (task.isSettled()) {
            log.debug("清理任务已收尾，跳过 taskId={} status={}", taskId, task.getStatus());
            return;
        }
        if (cleanupMapper.claim(taskId) == 0) {
            log.info("清理任务被其它 worker 抢走，跳过 taskId={}", taskId);
            return;
        }

        execute(task);
    }

    private void execute(MediaCleanupTask task) {
        Long mediaId = task.getMediaId();
        Long tenantId = task.getTenantId();
        int before = 0;
        try {
            // 引用还在：说明消息或文档仍在用它。跳过而不是失败——
            // 「用户删了媒体但引用方还没释放」是可恢复状态，等引用释放后
            // 下一轮扫描会重新建任务。判死会让这条媒体彻底没人管。
            if (assetMapper.countDocumentsUsing(mediaId) > 0) {
                cleanupMapper.markSkipped(task.getId(), "仍被文档引用，等待引用释放");
                log.info("媒体仍被文档引用，跳过清理 taskId={} mediaId={}", task.getId(), mediaId);
                return;
            }
            before = (int) Math.min(Integer.MAX_VALUE, assetMapper.countReferences(mediaId));
            String objectKey = assetMapper.findObjectKey(mediaId);
            if (objectKey != null && !objectKey.isBlank()) {
                mediaService.deleteObject(objectKey);
            }
            assetMapper.markDeleted(mediaId, tenantId);
            int after = (int) Math.min(Integer.MAX_VALUE, assetMapper.countReferences(mediaId));
            cleanupMapper.markSucceeded(task.getId(), before, after);
            log.info("媒体清理完成 taskId={} mediaId={} before={} after={}",
                    task.getId(), mediaId, before, after);
        } catch (RuntimeException e) {
            cleanupMapper.markFailed(task.getId(), truncate(e));
            throw e;
        }
    }

    private static String truncate(RuntimeException e) {
        String message = e.getClass().getSimpleName() + ": " + e.getMessage();
        return message.length() <= 500 ? message : message.substring(0, 500);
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

    private static Long longOf(JobEnvelope envelope, String field) {
        String raw = envelope.fields().get(field);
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
