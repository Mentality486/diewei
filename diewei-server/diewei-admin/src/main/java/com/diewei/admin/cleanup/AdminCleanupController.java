package com.diewei.admin.cleanup;

import com.diewei.application.admin.AdminCleanupService;
import com.diewei.application.admin.AdminViews;
import com.diewei.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台媒体清理任务（契约 §28 {@code GET /admin/cleanup-tasks}）。
 *
 * <p><b>这个页面存在的意义是发现漏清</b>：媒体有 30 天生命周期，
 * 到期后由定时扫描器建清理任务并异步删对象。如果清理任务一直
 * {@code PENDING} 而 {@code executeAt} 早已过去，说明清理链路断了——
 * 存储账单会持续上涨但没人知道为什么。所以列表按 {@code executeAt}
 * 升序最关键，契约的 {@code beforeCount/afterCount}（SQ-07）用于确认
 * 「删之前有几处引用、删完剩几处」。
 *
 * <p><b>不含任何媒体内容</b>：只给 mediaId、原因、状态、计数、时间。
 * 管理员要判断的是「清没清」，不是「清了什么」。
 */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminCleanupController {

    private final AdminCleanupService cleanupService;

    /** 清理任务列表（契约 {@code GET /admin/cleanup-tasks}）。 */
    @GetMapping("/cleanup-tasks")
    public ApiResponse<AdminViews.CleanupTaskPage> cleanupTasks(
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(cleanupService.list(tenantId, status, page, size));
    }
}
