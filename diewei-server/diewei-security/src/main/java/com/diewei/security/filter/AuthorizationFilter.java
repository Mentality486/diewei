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

    /**
     * 「凭票据鉴权」的路径：不要求 Bearer，鉴权交给端点自己。
     *
     * <p>为什么必须开这个口子：SSE 端点靠一次性票据鉴权，而票据存在的全部理由就是
     * 浏览器原生 {@code EventSource} 不能设 {@code Authorization} 头（App 端也常把
     * SSE 交给系统网络库）。如果这里仍强制 Bearer，票据就形同虚设——
     * 前端只能退回去把长期 Token 拼在 URL 里，那才是真正的安全问题。
     *
     * <p><b>放行不等于无鉴权</b>：{@code StreamController} 在开流前先消费票据
     * （一次性、5 分钟、绑定单条消息），且票据内的主体与路径里的会话必须匹配，
     * 否则 1304/1305/1301。这里放行的只是「不需要 Bearer」。
     */
    private static final List<String> TICKET_AUTH_PATHS = List.of(
            "/api/v1/conversations/*/messages/stream");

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

        // 票据鉴权路径：没有 Bearer 也放行，由端点自己校验票据
        if (TenantContext.peek() == null && isTicketAuthPath(path)) {
            chain.doFilter(request, response);
            return;
        }

        if (TenantContext.peek() == null) {
            FilterErrorWriter.write(response, ErrorCode.UNAUTHENTICATED);
            return;
        }

        chain.doFilter(request, response);
    }

    private boolean isTicketAuthPath(String path) {
        for (String p : TICKET_AUTH_PATHS) {
            if (matcher.match(p, path)) {
                return true;
            }
        }
        return false;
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
