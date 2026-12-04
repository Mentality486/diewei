package com.diewei.security.ratelimit;

import com.diewei.common.api.ClientAddresses;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.context.TenantContext;
import com.diewei.common.context.TenantPrincipal;
import com.diewei.security.filter.AdminOrUserTokenFilter;
import com.diewei.security.filter.FilterErrorWriter;
import com.diewei.security.filter.FilterOrder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * 限流过滤器（MODULE_DESIGN §4.1 第 5 环）。
 *
 * <p>位置很关键：在 {@link AdminOrUserTokenFilter}（解析 token、写 {@code TenantContext}）
 * 之后、授权之前。两个方向都不能挪：
 * <ul>
 *   <li>不能更早：{@code USER}/{@code ADMIN} 维度的策略要靠 {@code TenantContext} 拿到主体，
 *       太早只能按 IP 计，NAT 后的用户会互相拖累。</li>
 *   <li>不能更晚：授权会挡掉未登录请求，而**被刷的恰恰是登录/注册这类公开接口**——
 *       授权在前等于这些接口完全没有限流。</li>
 * </ul>
 *
 * <p>策略与阈值来自 {@link RateLimitPolicies}（由 {@code tools/codegen/gen_rate_policies.py}
 * 从契约源数据生成），此处不含任何具体数字。
 */
@Component
@Order(FilterOrder.RATE_LIMIT)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    /** 不做限流的路径：预检与健康检查。 */
    private static final List<String> SKIP_PATHS = List.of(
            "/actuator/health",
            "/actuator/health/**",
            "/actuator/info");

    private final RateLimiter limiter;
    private final RateLimitProperties props;
    private final AntPathMatcher matcher = new AntPathMatcher();

    public RateLimitFilter(RateLimiter limiter, RateLimitProperties props) {
        this.limiter = limiter;
        this.props = props;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (!props.enabled()) {
            chain.doFilter(request, response);
            return;
        }

        // 预检请求不计数：浏览器对每个跨域写请求都会先发一次 OPTIONS，
        // 把它算进配额会让前端的正常交互凭空消耗一半额度
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }

        String path = request.getRequestURI();
        for (String skip : SKIP_PATHS) {
            if (matcher.match(skip, path)) {
                chain.doFilter(request, response);
                return;
            }
        }

        RateLimitPolicies.Policy policy = resolvePolicy(request.getMethod(), path);
        if (policy == null) {
            // 契约里 155 个端点全部声明了限流键；走到这里说明请求打到了契约外的东西
            // （actuator 之外的新路径、错拼的 URL、静态资源）。不拒绝——404 由后续处理，
            // 但记一条 warn，让"有人加了端点忘了在契约里声明 rate"能被发现。
            log.debug("无限流策略，放行：{} {}", request.getMethod(), path);
            chain.doFilter(request, response);
            return;
        }

        if (!policy.isBucket()) {
            // 并发型策略（chat.stream）需要占用与释放配对，由流式接口自己用信号量管，
            // 在过滤器里既拿不到流结束的时刻、也无法在连接被掐断时可靠归还。
            chain.doFilter(request, response);
            return;
        }

        String subject = resolveSubject(policy.scope(), request);
        RateLimiter.Decision decision = limiter.tryAcquire(policy, subject);

        if (!decision.allowed()) {
            long retryAfter = decision.retryAfterSeconds();
            log.warn("限流拒绝：policy={} scope={} subject={} retryAfter={}s path={} {}",
                    policy.key(), policy.scope(), mask(subject), retryAfter, request.getMethod(), path);
            FilterErrorWriter.write(response, ErrorCode.RATE_LIMITED,
                    "请求过于频繁，请 " + retryAfter + " 秒后重试",
                    Map.of("Retry-After", String.valueOf(retryAfter)));
            return;
        }

        chain.doFilter(request, response);
    }

    /**
     * 按「方法 + 路径」查策略。
     *
     * <p>用 Ant 模式而不是精确字符串比较：契约路径里 74 个带 {@code {id}} 占位符，
     * 精确比较会让这些端点全部落空——即最常被脚本刷的资源级接口反而不设防。
     */
    RateLimitPolicies.Policy resolvePolicy(String method, String path) {
        String key = RateLimitPolicies.routes().get(method + " " + path);
        if (key != null) {
            return RateLimitPolicies.of(key);
        }
        // 退化为模式匹配：路由表里存的是把 {id} 换成 * 的 Ant 模式
        for (Map.Entry<String, String> e : RateLimitPolicies.routes().entrySet()) {
            String route = e.getKey();
            int sp = route.indexOf(' ');
            if (sp < 0 || !route.substring(0, sp).equals(method)) {
                continue;
            }
            if (matcher.match(route.substring(sp + 1), path)) {
                return RateLimitPolicies.of(e.getValue());
            }
        }
        return null;
    }

    /** 取计数主体：IP / 用户 / 管理员，取不到时回落到 IP。 */
    String resolveSubject(RateLimitPolicies.Scope scope, HttpServletRequest request) {
        TenantPrincipal principal = TenantContext.peek();
        switch (scope) {
            case USER -> {
                if (principal != null && principal.userId() != null) {
                    return "u:" + principal.userId();
                }
                return "ip:" + clientIp(request);
            }
            case ADMIN -> {
                if (principal != null && principal.userId() != null && principal.isAdmin()) {
                    return "a:" + principal.userId();
                }
                return "ip:" + clientIp(request);
            }
            case IP -> {
                return "ip:" + clientIp(request);
            }
            default -> {
                return "ip:" + clientIp(request);
            }
        }
    }

    /**
     * 取客户端 IP。
     *
     * <p>默认只信 {@code getRemoteAddr()}。{@code X-Forwarded-For} 是客户端可伪造的头，
     * 默认信任等于把 IP 维度限流交给攻击者开关（见 {@link RateLimitProperties}）。
     *
     * <p>解析逻辑委托给 {@link ClientAddresses}：会话行记录的 IP 必须与限流计数用的是<b>同一个</b>，
     * 否则用户被限流时客服查到的是另一个地址。
     */
    String clientIp(HttpServletRequest request) {
        return ClientAddresses.resolve(
                request.getRemoteAddr(),
                request.getHeader("X-Forwarded-For"),
                request.getHeader("X-Real-IP"),
                props.trustForwardedFor());
    }

    /** 日志里不写完整 IP/用户标识：限流日志量大，完整值进日志等于在日志里建一份访问者档案。 */
    static String mask(String subject) {
        if (subject == null || subject.length() <= 4) {
            return "***";
        }
        return subject.substring(0, 2) + "***" + subject.substring(subject.length() - 2);
    }

    /** 供测试：不做限流的路径副本。 */
    static List<String> skipPaths() {
        return SKIP_PATHS;
    }
}
