package com.diewei.admin.user;

import com.diewei.application.admin.user.AdminUserService;
import com.diewei.application.admin.user.AdminUserViews;
import com.diewei.application.billing.QuotaSummaryView;
import com.diewei.application.billing.UsageSummaryView;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.context.TenantContext;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台「用户」接口（第 9 批，契约 §25 {@code /admin/users**}）。
 *
 * <p><b>权限码按「读数据」与「改数据」两层切，且额度单独一档</b>：
 * 用户元数据（列表、详情、设备、用量）走 {@code user:read}；
 * 封禁、解绑设备走 {@code user:write}；额度查看/调整走 {@code quota:read}/{@code quota:write}。
 * 之所以把额度从 {@code user:*} 里拆出去，是因为「能看用户列表」和「能给人加钱」
 * 在运营组织里几乎从不是同一个岗位——权限码一合并，前者就成了后者的前置条件。
 *
 * <p><b>管理员 id 取自 {@code TenantContext.require().userId()}，
 * 不用 {@code Identity.tenantId()}</b>：管理员没有租户，取租户会抛 403（1003）。
 * 被操作用户的租户一律由服务层从 {@code app_user} 行读出来，绝不从前端参数拿。
 */
@RestController
@RequestMapping("/api/v1/admin/users")
@RequiredArgsConstructor
public class AdminUserController {

    /** 额度调整的幂等键请求头名（契约要求必填，缺失报 1013）。 */
    private static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

    private final AdminUserService adminUserService;

    /**
     * 用户列表（契约 {@code GET /admin/users}）。
     *
     * <p>{@code keyword} 按邮箱/昵称模糊、{@code status} 按库状态精确、
     * {@code planCode} 按当前生效套餐筛（{@code FREE} 是「没有生效订阅」，走 NOT EXISTS）。
     */
    @GetMapping
    @RequirePermission(PermissionCode.USER_READ)
    public ApiResponse<AdminUserViews.AdminUserList> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String planCode,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(adminUserService.list(keyword, status, planCode, page, size));
    }

    /**
     * 用户详情（契约 {@code GET /admin/users/{id}}）。不存在报 2010。
     *
     * <p>与列表共用同一份计数 SQL，避免「列表说 3 个 Agent、点进去说 2 个」。
     */
    @GetMapping("/{id}")
    @RequirePermission(PermissionCode.USER_READ)
    public ApiResponse<AdminUserViews.AdminUserDto> detail(@PathVariable Long id) {
        return ApiResponse.ok(adminUserService.detail(id));
    }

    /**
     * 封禁 / 解封（契约 {@code PATCH /admin/users/{id}/status}）。
     *
     * <p>目标状态只接受 {@code ACTIVE} 与 {@code DISABLED}（其余报 2011），原因必填（否则 2012）。
     * {@code revokeSessions=true} 时就地吊销该用户全部会话——不吊销的话被封禁的人
     * 手里的 access token 还能再用最长 15 分钟。
     */
    @PatchMapping("/{id}/status")
    @RequirePermission(PermissionCode.USER_WRITE)
    public ApiResponse<AdminUserViews.AdminUserDto> updateStatus(
            @PathVariable Long id,
            @RequestBody AdminUserViews.UserStatusUpdateRequest request) {
        return ApiResponse.ok(adminUserService.updateStatus(adminId(), id, request));
    }

    /** 用户设备列表（契约 {@code GET /admin/users/{id}/devices}，含已解绑的设备）。 */
    @GetMapping("/{id}/devices")
    @RequirePermission(PermissionCode.USER_READ)
    public ApiResponse<AdminUserViews.AdminDeviceList> devices(@PathVariable Long id) {
        return ApiResponse.ok(adminUserService.devices(id));
    }

    /**
     * 强制解绑设备（契约 {@code DELETE /admin/users/{id}/devices/{deviceId}}）。
     *
     * <p><b>{@code deviceId} 必须是 {@code String}</b>：它是客户端生成的设备指纹
     * （{@code user_device.device_id VARCHAR(128)}），不是自增主键。
     * 契约的 OpenAPI 把它误标成 {@code int64}，若照字面声明成 {@code Long}，
     * 真实请求（UUID 风格的指纹串）会全部被 Spring 拒成 400——
     * 「设备解绑不了」而这个接口此前没有用例覆盖，查起来会很费时间。
     *
     * <p>原因用查询参数而不是请求体：HTTP DELETE 带 body 在部分代理/网关下会被丢掉，
     * 契约也没给这个端点定义请求体。原因不传也能执行（契约无此必填），
     * 但审计里会落一句默认说明。
     */
    @DeleteMapping("/{id}/devices/{deviceId}")
    @RequirePermission(PermissionCode.USER_WRITE)
    public ApiResponse<Void> unbindDevice(
            @PathVariable Long id,
            @PathVariable String deviceId,
            @RequestParam(required = false) String reason) {
        adminUserService.unbindDevice(adminId(), id, deviceId, reason);
        return ApiResponse.ok();
    }

    /**
     * 用户额度详情（契约 {@code GET /admin/users/{id}/quota}，权限 {@code quota:read}）。
     *
     * <p>直接复用第 8 批的 {@code QuotaQueryService#summary}：后台与 App 看同一份口径，
     * 否则「用户说自己还有额度、后台说没有」这种对话永远说不清。
     */
    @GetMapping("/{id}/quota")
    @RequirePermission(PermissionCode.QUOTA_READ)
    public ApiResponse<QuotaSummaryView> quota(@PathVariable Long id) {
        return ApiResponse.ok(adminUserService.quota(id));
    }

    /**
     * 调整用户额度（契约 {@code POST /admin/users/{id}/quota/adjust}）。
     *
     * <p><b>{@code Idempotency-Key} 是硬要求</b>：这个接口点一下真加钱，
     * 弱网重发、运营连点都会变成重复发放。缺头报 1013，同键不同参报 1012。
     *
     * <p>正数走 {@code total_granted} 增加、负数走 {@code used_amount} 增加，
     * 两条 UPDATE 都带 {@code version_no} 乐观锁；{@code quota_transaction}
     * 是追加型分区表，只 insert（{@code TX_ADJUST}）。
     */
    @PostMapping("/{id}/quota/adjust")
    @RequirePermission(PermissionCode.QUOTA_WRITE)
    public ApiResponse<AdminUserViews.QuotaAdjustResponse> adjustQuota(
            @PathVariable Long id,
            @RequestBody AdminUserViews.QuotaAdjustRequest request,
            @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) String idempotencyKey) {
        return ApiResponse.ok(adminUserService.adjustQuota(adminId(), id, request, idempotencyKey));
    }

    /**
     * 用户用量统计（契约 {@code GET /admin/users/{id}/usage}）。
     *
     * <p>复用 {@code UsageQueryService} 的日期区间解析与时区（{@code Asia/Shanghai}），
     * 与用户端 {@code GET /usage/summary} 是同一套算法。
     */
    @GetMapping("/{id}/usage")
    @RequirePermission(PermissionCode.USER_READ)
    public ApiResponse<UsageSummaryView> usage(
            @PathVariable Long id,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return ApiResponse.ok(adminUserService.usage(id, from, to));
    }

    /**
     * 当前管理员 id。
     *
     * <p>{@code TenantContext.require()} 在未登录时就抛 1002，不需要另判空；
     * 这里刻意不取 {@code tenantId()}——管理员没有租户。
     */
    private static Long adminId() {
        return TenantContext.require().userId();
    }
}
