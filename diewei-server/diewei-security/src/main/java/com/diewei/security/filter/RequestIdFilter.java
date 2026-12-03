package com.diewei.security.filter;

import com.diewei.common.api.RequestIdHolder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * 请求标识过滤器，过滤器链第一环（MODULE_DESIGN §4.1）。
 *
 * <p>职责：透传或生成 {@code X-Request-Id}，写入 MDC 与响应头。
 * 后续的日志、{@code model_usage}、{@code audit_log} 都靠它串联同一次请求。
 *
 * <p><b>为什么放第一位</b>：即使后面的鉴权失败、限流拒绝，也要让客户端拿到 requestId
 * 才能报障——把生成放在鉴权之后会让 401 响应丢失这个字段。
 *
 * <p><b>为什么限制长度与字符集</b>：入站头由客户端控制，直接把任意字符串塞进 MDC 会污染日志，
 * 甚至被用于日志注入（换行符伪造一条假日志）。这里只接受 8~64 位的单词字符与连字符。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    /** 入站头合法格式。 */
    private static final java.util.regex.Pattern SAFE =
            java.util.regex.Pattern.compile("^[A-Za-z0-9_-]{8,64}$");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String inbound = request.getHeader(RequestIdHolder.HEADER);
        String requestId = (inbound != null && SAFE.matcher(inbound).matches())
                ? inbound
                : UUID.randomUUID().toString().replace("-", "");

        RequestIdHolder.set(requestId);
        response.setHeader(RequestIdHolder.HEADER, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            // 必须清理：线程复用会把 requestId 带给下一个请求，日志串号
            RequestIdHolder.clear();
        }
    }
}
