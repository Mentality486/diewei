package com.diewei.admin.auth;

import com.diewei.application.admin.auth.AdminAuthService;
import com.diewei.application.admin.auth.AdminAuthViews;
import com.diewei.application.auth.TokenView;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.context.TenantContext;
import com.diewei.common.context.TenantPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台认证入口：登录 / 刷新 / 登出（契约 §A-100）。
 *
 * <p>三个方法都没有 {@code @RequirePermission}，这是<b>契约规定而不是遗漏</b>：
 * <ul>
 *   <li>{@code login} 与 {@code refresh} 是 {@code auth: NONE} 的公开端点——
 *       调用者还没有身份，不可能有权限码。它们被放行到这一层靠的是
 *       {@code AdminOrUserTokenFilter.PUBLIC_PATHS} 白名单，令牌本身不参与；</li>
 *   <li>{@code logout} 只需要「已登录」，不需要任何业务权限：连退出都要权限码的话，
 *       一个被降权的管理员会被困在后台里出不去。</li>
 * </ul>
 * 白名单放行不等于无校验：口令比对、失败计数与锁定、TOTP 降级全在
 * {@code AdminAuthService} 里，本类只做转发。
 */
@RestController
@RequestMapping("/api/v1/admin/auth")
@RequiredArgsConstructor
public class AdminAuthController {

    private final AdminAuthService adminAuthService;

    /** 管理员登录。失败一律 2001「用户名或密码不正确」，不区分账号是否存在。 */
    @PostMapping("/login")
    public ApiResponse<AdminAuthViews.AdminLoginResponse> login(
            @RequestBody AdminAuthViews.AdminLoginRequest request) {
        return ApiResponse.ok(adminAuthService.login(request));
    }

    /**
     * 刷新管理员令牌。
     *
     * <p>返回体是端用户也在用的 {@link TokenView}（契约 {@code TokenPair}），
     * 与登录响应的差别只在「不带 admin 身份块」——刷新时前端手里已经有身份了。
     */
    @PostMapping("/refresh")
    public ApiResponse<TokenView> refresh(@RequestBody AdminAuthViews.RefreshRequest request) {
        return ApiResponse.ok(adminAuthService.refresh(request));
    }

    /**
     * 登出。
     *
     * <p>契约要求幂等（已吊销也返回成功），所以服务层拿不到会话时不做任何事而直接返回。
     * {@code sid} 从 access token 的 claim 里取，<b>不从请求体取</b>——
     * 让调用方指定要吊销哪个会话等于把「登出别人」变成了一个公开能力。
     */
    @PostMapping("/logout")
    public ApiResponse<Void> logout() {
        TenantPrincipal principal = TenantContext.require();
        adminAuthService.logout(principal.userId(), principal.sessionIdAsLong());
        return ApiResponse.ok();
    }
}
