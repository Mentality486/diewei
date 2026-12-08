package com.diewei.admin.cleanup;

import com.diewei.application.admin.AdminCleanupService;
import com.diewei.application.admin.AdminViews;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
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
 *
 * <p><b>需要 {@code content:read}</b>：清理任务挂的是用户上传的媒体对象，
 * 与知识库那三个只读端点同属「用户内容域的运维视图」，故复用同一个权限码。
 * 第 9 批之前这里只靠「持 {@code aud=ADMIN} 令牌」这一层粗校验，
 * {@code PermissionAspect} 落地后才有按角色的细分授权。
 */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminCleanupController {

    private final AdminCleanupService cleanupService;

    /** 清理任务列表（契约 {@code GET /admin/cleanup-tasks}）。 */
    @GetMapping("/cleanup-tasks")
    @RequirePermission(PermissionCode.CONTENT_READ)
    public ApiResponse<AdminViews.CleanupTaskPage> cleanupTasks(
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(cleanupService.list(tenantId, status, page, size));
    }
}
