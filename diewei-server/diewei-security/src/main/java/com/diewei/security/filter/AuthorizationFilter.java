package com.diewei.security.filter;

import com.diewei.common.api.ErrorCode;
import com.diewei.common.context.TenantContext;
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
 * 授权过滤器，过滤器链最后一环（MODULE_DESIGN §4.1）。
 *
 * <p>职责：按路径断言「必须已登录」。方法级权限码由 {@code @RequirePermission} +
 * {@code PermissionAspect} 校验（阶段 6 接 RBAC 数据）。
 *
 * <p><b>为什么放在最后</b>：限流对未登录请求同样要生效。若授权在限流之前，
 * 攻击者用无效 token 打过来会在限流统计之前就被挡掉，看起来更"省"，
 * 但那样限流只对合法登录用户生效——被刷的恰恰是登录/注册这类公开接口。
 */
@Component
@Order(FilterOrder.AUTHORIZATION)
public class AuthorizationFilter extends OncePerRequestFilter {

    private final AntPathMatcher matcher = new AntPathMatcher();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI();

        // 公开路径直接放行（不要求登录）
        for (String p : AdminOrUserTokenFilter.PUBLIC_PATHS) {
            if (matcher.match(p, path)) {
                chain.doFilter(request, response);
                return;
            }
        }

        if (TenantContext.peek() == null) {
            FilterErrorWriter.write(response, ErrorCode.UNAUTHENTICATED);
            return;
        }

        chain.doFilter(request, response);
    }

    /** 供测试与诊断：判断某路径是否公开。 */
    static boolean isPublicPath(String path) {
        AntPathMatcher m = new AntPathMatcher();
        return AdminOrUserTokenFilter.PUBLIC_PATHS.stream().anyMatch(p -> m.match(p, path));
    }

    /** 公开路径列表副本，供测试断言一致性。 */
    static List<String> publicPaths() {
        return AdminOrUserTokenFilter.PUBLIC_PATHS;
    }
}
