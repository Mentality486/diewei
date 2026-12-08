package com.diewei.admin.auth;

import com.diewei.application.admin.auth.AdminAuthService;
import com.diewei.application.admin.auth.AdminAuthViews;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.context.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 当前管理员的身份与凭证（契约 §A-100）。
 *
 * <p><b>为什么这两个接口都没有 {@code @RequirePermission}</b>：权限码的语义是
 * 「能不能操作别人的资源」。这两个接口只操作「我自己的会话与密码」，
 * 一个只有 {@code dashboard:read} 的只读管理员也应该能改自己的密码——
 * 给他加权限码等于要求「先有权改别人的密码，才能改自己的」。
 * 身份本身由过滤器保证（不在 {@code PUBLIC_PATHS} 里，没有 access token 一律 401）。
 *
 * <p>身份只从 {@link TenantContext} 取：管理员的租户为 NULL，
 * 若在这里调 {@code TenantContext.tenantId()} 会直接抛 403，
 * 所以本类只用 {@code userId()} 与 {@code sessionId()}。
 */
@RestController
@RequestMapping("/api/v1/admin/me")
@RequiredArgsConstructor
public class AdminMeController {

    private final AdminAuthService adminAuthService;

    /**
     * 我是谁：角色与权限每次现算，不读 60 秒的权限缓存。
     *
     * <p>理由见 {@code AdminAuthService.me} 的注释：这个接口被前端用来刷新菜单，
     * 读到旧缓存会让刚被降权的管理员以为自己还能点。
     */
    @GetMapping
    public ApiResponse<AdminAuthViews.AdminMeDto> me() {
        return ApiResponse.ok(adminAuthService.me(TenantContext.require().userId()));
    }

    /**
     * 修改自己的密码。
     *
     * <p>成功后服务层会吊销「除当前会话外」的全部会话，所以当前这张 access token 仍然可用；
     * 响应无内容，前端不需要处理任何返回值。
     */
    @PutMapping("/password")
    public ApiResponse<Void> changePassword(@RequestBody AdminAuthViews.AdminPasswordChangeRequest request) {
        var principal = TenantContext.require();
        adminAuthService.changePassword(principal.userId(), principal.sessionIdAsLong(), request);
        return ApiResponse.ok();
    }
}
