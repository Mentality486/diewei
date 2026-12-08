package com.diewei.security.filter;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.RequestIdHolder;
import com.diewei.common.context.TenantContext;
import com.diewei.common.context.TenantPrincipal;
import com.diewei.security.jwt.JwtTokenProvider;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Token 解析过滤器，过滤器链第三环（MODULE_DESIGN §4.1）。
 *
 * <p>职责单一：把 {@code Authorization: Bearer <jwt>} 解析成 {@link TenantPrincipal} 写入
 * {@link TenantContext}。**不判定「要不要登录」**——那是 {@link AuthorizationFilter} 的事。
 * 这样公开接口（注册/登录）即使客户端误带了过期 token 也不会被拦，避免「想注册却先被 401」。
 *
 * <p><b>域隔离</b>：{@code /api/v1/admin/**} 只接受 {@code aud=ADMIN} 的 token，其余路径只接受
 * {@code aud=USER}。靠双密钥在验签阶段就分开，不是解析完再判角色——后者一旦某处漏判即越权。
 */
@Component
@Order(FilterOrder.TOKEN)
public class AdminOrUserTokenFilter extends OncePerRequestFilter {

    /** 后台路径前缀。 */
    private static final String ADMIN_PATTERN = "/api/v1/admin/**";

    /**
     * 无需登录即可访问的路径（Ant 风格），{@link AuthorizationFilter} 复用同一份。
     *
     * <p>路径取自 {@code tools/api/api_endpoints.py} 的「认证」分组，
     * 与 {@code docs/04-api/OPENAPI.yaml} 中 {@code security: []} 的操作一一对应。
     * <b>不在此列的一律要求登录</b>——白名单是"漏加一个即 401"，比黑名单"漏加一个即裸奔"安全。
     */
    public static final List<String> PUBLIC_PATHS = List.of(
            "/api/v1/auth/register",
            "/api/v1/auth/verify-email",
            "/api/v1/auth/resend-verification",
            "/api/v1/auth/login",
            "/api/v1/auth/refresh",
            "/api/v1/auth/forgot-password",
            "/api/v1/auth/reset-password",
            // 套餐目录是全平台唯一的公开业务接口（契约 auth: NONE）：落地页与支付前的
            // 比价页要在未登录状态下列套餐。注意公开路径上「有效 Token」仍会被解析并
            // 设置租户上下文，所以 App 内带 Token 调同一个接口也拿得到身份。
            "/api/v1/plans",
            // 支付回调（契约 auth: NONE）。渠道服务器回调时不带我们的 JWT，只带渠道自己的
            // 签名头——放行到控制器层，再在 PaymentGateway.verifyNotify 里用渠道公钥/APIv3
            // 密钥验签。**放行不等于信任**：验签失败的请求由服务层返回失败、不激活任何订阅。
            "/api/v1/payments/notify/wechat",
            "/api/v1/payments/notify/alipay",
            // 后台登录与刷新（第 9 批，契约 auth: NONE）。这两个不能靠踩「有 Token 就解析」
            // 的路径通过：登录时手上根本没有 Token，而 AuthorizationFilter 对白名单之外的
            // 无身份请求一律 401。若不加这两项，POST /api/v1/admin/auth/login 永远 401。
            // 放行只放行到控制器层：真正的口令校验、失败锁定、TOTP 降级都在
            // AdminAuthService 里做，白名单不等于「无校验」。
            "/api/v1/admin/auth/login",
            "/api/v1/admin/auth/refresh",
            "/actuator/health",
            "/actuator/info"
    );

    private final AntPathMatcher matcher = new AntPathMatcher();
    private final JwtTokenProvider tokenProvider;

    public AdminOrUserTokenFilter(JwtTokenProvider tokenProvider) {
        this.tokenProvider = tokenProvider;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI();
        String token = extractBearer(request);

        try {
            if (token != null) {
                try {
                    boolean adminPath = matcher.match(ADMIN_PATTERN, path);
                    JwtTokenProvider.AuthPrincipal p = adminPath
                            ? tokenProvider.parseAdminToken(token)
                            : tokenProvider.parseUserToken(token);
                    if (adminPath) {
                        TenantContext.set(TenantPrincipal.ofAdmin(
                                p.userId(), p.sessionId(), RequestIdHolder.current()));
                    } else {
                        TenantContext.set(TenantPrincipal.ofUser(
                                p.tenantId(), p.userId(), p.deviceId(), p.sessionId(),
                                RequestIdHolder.current()));
                    }
                } catch (BizException e) {
                    if (!isPublic(path)) {
                        // 受保护路径上无效 token：立即 401，让客户端去刷新/重新登录
                        FilterErrorWriter.write(response, e.errorCode(), e.displayMessage());
                        return;
                    }
                    // 公开路径上无效 token：忽略，当作未登录
                }
            }
            chain.doFilter(request, response);
        } finally {
            // 必须清理：线程复用会把上一个请求的租户带给下一个请求
            TenantContext.clear();
        }
    }

    private static String extractBearer(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || header.length() < 8) {
            return null;
        }
        if (!header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        String token = header.substring(7).trim();
        return token.isEmpty() ? null : token;
    }

    /** 是否为公开路径。 */
    public boolean isPublic(String path) {
        for (String p : PUBLIC_PATHS) {
            if (matcher.match(p, path)) {
                return true;
            }
        }
        return false;
    }
}
