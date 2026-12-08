package com.diewei.admin.auth;

import com.diewei.application.admin.auth.AdminAccountService;
import com.diewei.application.admin.auth.AdminAuthViews;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.OffsetPage;
import com.diewei.common.api.PageQuery;
import com.diewei.common.context.TenantContext;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import com.diewei.security.rbac.AdminPermissionCache;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员账号管理（契约 §A-101，{@code /api/v1/admin/admins}）。
 *
 * <p><b>为什么这里要注入 {@code AdminPermissionCache}</b>：角色的写入在
 * {@code AdminAccountService}（application 层），而权限缓存在 {@code diewei-security} 模块，
 * application 层看不到它。这个控制器是「同时看得见两者」的最薄的一层，所以由它在
 * <b>服务方法返回之后</b>清缓存。
 *
 * <p><b>顺序为什么必须是「服务返回之后再清」</b>：服务方法带 {@code @Transactional}，
 * 方法返回的那一刻事务才提交。如果在提交前清，缓存在这段时间窗里会被并发请求
 * 用<b>旧权限集</b>重新填上，于是刚被降权的管理员最多还能用 60 秒旧权限——
 * 而这 60 秒正是审计员以为「已经生效」的时刻。
 *
 * <p>身份只从 {@link TenantContext} 取；管理员没有租户，
 * 绝不调 {@code TenantContext.tenantId()}（会抛 403）。
 */
@RestController
@RequestMapping("/api/v1/admin/admins")
@RequiredArgsConstructor
public class AdminController {

    private final AdminAccountService adminAccountService;
    private final AdminPermissionCache permissionCache;

    /** 管理员列表。契约只有 page/size，不额外提供搜索参数。 */
    @GetMapping
    @RequirePermission(PermissionCode.ADMIN_READ)
    public ApiResponse<OffsetPage<AdminAuthViews.AdminAccountDto>> list(
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(adminAccountService.list(PageQuery.of(page, size)));
    }

    /**
     * 新建管理员，返回 201。
     *
     * <p>初始密码由服务端生成并发邮件，本接口不接收密码字段；
     * <b>SMTP 未接入时若 {@code sendInvite=true}（缺省）直接报 2014</b>，而不是
     * 建一个「谁都不知道口令」的账号——运营应改走 {@code sendInvite=false} + 下面的重置口令端点。
     */
    @PostMapping
    @RequirePermission(PermissionCode.ADMIN_WRITE)
    public ResponseEntity<ApiResponse<AdminAuthViews.AdminAccountDto>> create(
            @RequestBody AdminAuthViews.AdminCreateRequest request) {
        AdminAuthViews.AdminAccountDto created =
                adminAccountService.create(request, currentAdminId());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(created));
    }

    /**
     * 重置某个管理员的初始口令（R-OPS-02）。
     *
     * <p>唯一的「在响应里返回口令」的端点：超级管理员为下属生成一次性口令，当面/安全渠道转交，
     * 补上 SMTP 未接入时「建了号却拿不到口令」的空档。重置会吊销该管理员全部会话，需 {@code reason} 进审计。
     */
    @PostMapping("/{id}/reset-password")
    @RequirePermission(PermissionCode.ADMIN_WRITE)
    public ApiResponse<AdminAuthViews.AdminPasswordResetView> resetPassword(
            @PathVariable Long id,
            @RequestBody AdminAuthViews.AdminPasswordResetRequest request) {
        return ApiResponse.ok(adminAccountService.resetPassword(id, request.reason(), currentAdminId()));
    }

    /**
     * 修改管理员：显示名、角色全量替换、状态启停。
     *
     * <p>角色改完后必须清该管理员的权限缓存，否则他手上的旧权限还能用 60 秒。
     * 清缓存放在服务返回之后，理由见类注释。
     */
    @PatchMapping("/{id}")
    @RequirePermission(PermissionCode.ADMIN_WRITE)
    public ApiResponse<AdminAuthViews.AdminAccountDto> update(
            @PathVariable Long id,
            @RequestBody AdminAuthViews.AdminUpdateRequest request) {
        AdminAuthViews.AdminAccountDto updated =
                adminAccountService.update(id, request, currentAdminId());
        // 事务已提交（服务方法返回即提交），此刻清缓存 ConcurrentHashMap 里的旧权限集
        permissionCache.evict(id);
        return ApiResponse.ok(updated);
    }

    /** 当前管理员 id。管理员没有租户，只用 userId()。 */
    private static Long currentAdminId() {
        return TenantContext.require().userId();
    }
}
