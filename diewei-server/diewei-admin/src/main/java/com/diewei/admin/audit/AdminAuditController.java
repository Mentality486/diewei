package com.diewei.admin.audit;

import com.diewei.application.admin.audit.AdminAuditQueryService;
import com.diewei.application.admin.audit.AdminAuditViews;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * 后台「审计日志」接口（第 9 批，契约 §29 {@code /admin/audit-logs**}）。
 *
 * <p>只读，权限只有一档 {@code audit:read}：审计的用法是「出了事翻证据」，
 * 把它拆成读列表/读详情两档只会让排查变成「先要一个权限再要另一个权限」。
 *
 * <p><b>{@code from}/{@code to} 用 {@link DateTimeFormat} 收 ISO-8601 串再转
 * {@link Instant}</b>，而不是让 Spring 直接绑定 {@code Instant}：
 * 后者在部分配置下会把不带时区的 {@code 2026-12-07T00:00:00} 当成 UTC，
 * 而运营手上拿到的时间通常是本地时间。这里显式声明格式，解析失败给 400 而不是静默偏移 8 小时。
 *
 * <p><b>{@code detail} 在服务层按白名单裁剪</b>（见 {@code AdminAuditViews#pruneDetail}）：
 * 审计详情是最容易被塞进内容的地方，出口一处收口比指望每个写入方自觉更可靠。
 */
@RestController
@RequestMapping("/api/v1/admin/audit-logs")
@RequiredArgsConstructor
public class AdminAuditController {

    private final AdminAuditQueryService auditQueryService;

    /**
     * 审计列表（契约 {@code GET /admin/audit-logs}）。
     *
     * <p>{@code actorType}/{@code result} 的非法枚举报 1001；时间窗缺省为最近 7 天
     * （审计表按月分区，不给范围会扫全部分区）。
     *
     * <p>{@code keyword} 只模糊匹配动作/资源类型/操作者名/原因/请求 id，
     * <b>不搜 {@code detail}</b>——那里是各写入方拼的 JSON，模糊搜索会把它变成
     * 一条绕过白名单的旁路。
     */
    @GetMapping
    @RequirePermission(PermissionCode.AUDIT_READ)
    public ApiResponse<AdminAuditViews.AuditLogList> list(
            @RequestParam(required = false) String actorType,
            @RequestParam(required = false) Long actorId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String result,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(auditQueryService.list(actorType, actorId, action, resourceType,
                result, keyword, from, to, page, size));
    }

    /**
     * 审计详情（契约 {@code GET /admin/audit-logs/{id}}）。不存在报 1004。
     *
     * <p>按 id 查全部分区（{@code audit_log} 的主键是 {@code (id, created_at)}，
     * 只给 id 时必须跨分区找）——调用方通常只从列表里点进来，代价可接受。
     */
    @GetMapping("/{id}")
    @RequirePermission(PermissionCode.AUDIT_READ)
    public ApiResponse<AdminAuditViews.AuditLogDetailDto> detail(@PathVariable Long id) {
        return ApiResponse.ok(auditQueryService.detail(id));
    }
}
