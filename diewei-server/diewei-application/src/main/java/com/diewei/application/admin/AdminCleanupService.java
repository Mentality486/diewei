package com.diewei.application.admin;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.media.entity.MediaCleanupTask;
import com.diewei.domain.media.mapper.MediaCleanupTaskMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 后台清理任务（契约 §28 {@code GET /admin/cleanup-tasks}）。
 *
 * <p><b>清理任务与普通任务分开看</b>：它不在 {@code async_job} 里，
 * 而在 {@code media_cleanup_task}。这不是历史包袱——两者的生命周期不同：
 * 清理任务的「业务状态」是「这个媒体清干净没有」，而 {@code async_job}
 * 关心的是「这次调度跑了没」。一个清理任务可能被重投三次，
 * 但它始终是同一个清理任务。
 *
 * <p><b>{@code tenant_id} 可空</b>：系统扫描器建的任务（过期媒体、孤儿对象）
 * 没有发起租户。所以这里的 {@code tenantId} 参数同样只是筛选条件，
 * 传 null 表示全部——后台默认就该看全部。
 *
 * <p><b>列表里必须能看出「卡住了」</b>：{@code execute_at} 已过但状态仍是
 * {@code PENDING} 的行就是卡住的清理任务，运维要靠这个字段发现
 * 「清理队列挂了但没人知道」。所以 {@code executeAt} 原样返回，
 * 不在后台做任何「美化」。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminCleanupService {

    private final MediaCleanupTaskMapper cleanupMapper;

    /**
     * 清理任务列表。
     *
     * @param status 契约词表，库里包含 {@code SKIPPED} 这个契约没有的值，
     *               这里按库词表收（后台是给运维看的，不是给用户看的）
     */
    public AdminViews.CleanupTaskPage list(Long tenantId, String status,
                                           Integer page, Integer size) {
        String dbStatus = status == null || status.isBlank()
                ? null : dbStatusOf(status.trim().toUpperCase(java.util.Locale.ROOT));
        int safeSize = size == null || size <= 0
                ? AdminJobService.DEFAULT_PAGE_SIZE
                : Math.min(size, AdminJobService.MAX_PAGE_SIZE);
        int safePage = page == null || page <= 0 ? 1 : page;

        List<MediaCleanupTask> rows = cleanupMapper.listPage(tenantId, dbStatus,
                safeSize, (long) (safePage - 1) * safeSize);
        long total = cleanupMapper.countPage(tenantId, dbStatus);
        return AdminViews.CleanupTaskPage.of(AdminViews.CleanupTaskView.of(rows),
                total, safePage, safeSize);
    }

    /**
     * 契约词表 → 库词表。
     *
     * <p>契约只有五值 {@code PENDING/RUNNING/SUCCESS/FAILED/DEAD/CANCELLED}
     * 里的一部分，而库有 {@code SKIPPED}。{@code SUCCESS} 与 {@code SKIPPED}
     * 在库里是两种结果，筛 {@code SUCCESS} 时不该把跳过的一起返回——
     * 运维要找的就是「没清成的那批」。
     */
    private static String dbStatusOf(String apiStatus) {
        return switch (apiStatus) {
            case "PENDING" -> MediaCleanupTask.STATUS_PENDING;
            case "RUNNING" -> MediaCleanupTask.STATUS_RUNNING;
            case "SUCCESS" -> MediaCleanupTask.STATUS_SUCCEEDED;
            case "FAILED" -> MediaCleanupTask.STATUS_FAILED;
            case "SKIPPED" -> MediaCleanupTask.STATUS_SKIPPED;
            default -> throw new BizException(ErrorCode.INVALID_PARAM,
                    "不支持的 status：" + apiStatus,
                    Map.of("supportedStatus", List.of("PENDING", "RUNNING", "SUCCESS",
                            "FAILED", "SKIPPED")));
        };
    }
}
