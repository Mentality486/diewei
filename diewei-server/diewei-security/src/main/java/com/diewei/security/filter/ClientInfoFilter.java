package com.diewei.security.filter;

import com.diewei.common.api.ClientAddresses;
import com.diewei.common.api.ClientInfoHolder;
import com.diewei.security.ratelimit.RateLimitProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 客户端来源记录过滤器（过滤器链第 2.5 环）。
 *
 * <p>职责：把本次请求的 IP 与 User-Agent 放进请求级上下文，供会话行写入时取用。
 * 应用层（{@code diewei-application}）刻意不依赖 spring-web，拿不到 {@code HttpServletRequest}；
 * 由这里一次性解析好、以纯字符串形式暴露，web 相关的知识就仍然只存在于 web 层。
 *
 * <p><b>为什么放在 Token 之前</b>：登录与注册是"账号从哪儿被登录"最该留痕的两个入口，
 * 而它们恰好还没有解析出用户。放在 Token 之后就会漏掉这两条。
 *
 * <p><b>为什么不在 finally 之外提前返回</b>：预检请求（OPTIONS）没有会话可记，
 * 提前返回能省掉一次 User-Agent 截断，但这个开销是几十纳秒级，
 * 而提前返回会引入"某些请求没有 clear()"的路径风险——统一走 finally 更稳。
 */
@Component
@Order(FilterOrder.CLIENT_INFO)
public class ClientInfoFilter extends OncePerRequestFilter {

    private final RateLimitProperties props;

    public ClientInfoFilter(RateLimitProperties props) {
        this.props = props;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String ip = ClientAddresses.resolve(
                request.getRemoteAddr(),
                request.getHeader("X-Forwarded-For"),
                request.getHeader("X-Real-IP"),
                props.trustForwardedFor());
        ClientInfoHolder.set(ip, request.getHeader("User-Agent"));
        try {
            chain.doFilter(request, response);
        } finally {
            // 线程复用会把上一位访客的 IP 带进下一位的会话行，这是最坏的一种串号
            ClientInfoHolder.clear();
        }
    }
}
