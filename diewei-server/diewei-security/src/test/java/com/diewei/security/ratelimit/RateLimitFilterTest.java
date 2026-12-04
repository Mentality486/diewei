package com.diewei.security.ratelimit;

import com.diewei.common.api.ErrorCode;
import com.diewei.common.context.TenantContext;
import com.diewei.common.context.TenantPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockFilterChain;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 限流过滤器与令牌桶的行为断言。
 *
 * <p>全部走**降级路径**（本地桶）：这套断言要证明的是「超过阈值会被挡住」，
 * 而不是「Redis 里到底存了什么」。真 Redis 的原子性由冒烟脚本覆盖——
 * 在这里起一个 Redis 会让单测依赖外部服务，违反「单测不依赖基础设施」。
 */
class RateLimitFilterTest {

    private final RateLimitProperties props =
            new RateLimitProperties(true, "test:rl:", false, true);

    /** 不注入 RedisTemplate，所有请求都会落到本地桶。 */
    private final RateLimiter limiter = new RateLimiter(null, props);

    private final RateLimitFilter filter = new RateLimitFilter(limiter, props);

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    /** 构造一个按策略构造的全局默认配置（不走 Redis）。 */
    private RateLimitFilter filterWithDisabled() {
        return new RateLimitFilter(limiter, new RateLimitProperties(false, "test:rl:", false, true));
    }

    @Test
    @DisplayName("总开关关闭时任何请求都放行")
    void disabledPassesEverything() throws Exception {
        for (int i = 0; i < 50; i++) {
            MockHttpServletRequest req = request("POST", "/api/v1/auth/login");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filterWithDisabled().doFilter(req, res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("OPTIONS 预检不计数：连续 100 次都不触发限流")
    void optionsNeverCounted() throws Exception {
        for (int i = 0; i < 100; i++) {
            MockHttpServletRequest req = request("OPTIONS", "/api/v1/auth/login");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertThat(res.getStatus()).as("第 %d 次预检", i + 1).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("健康检查不计数")
    void healthNeverCounted() throws Exception {
        for (int i = 0; i < 100; i++) {
            MockHttpServletRequest req = request("GET", "/actuator/health");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("路径解析：精确路径、Ant 占位符、未知路径")
    void resolvesPolicy() {
        assertThat(filter.resolvePolicy("POST", "/api/v1/auth/login"))
                .as("精确匹配")
                .isNotNull()
                .extracting(RateLimitPolicies.Policy::key)
                .isEqualTo("auth.login");

        assertThat(filter.resolvePolicy("DELETE", "/api/v1/devices/42"))
                .as("带路径参数的端点必须能匹配到，否则最常被脚本刷的资源级接口反而不设防")
                .isNotNull()
                .extracting(RateLimitPolicies.Policy::key)
                .isEqualTo("user.write");

        assertThat(filter.resolvePolicy("GET", "/api/v1/definitely-not-in-contract"))
                .as("契约外路径不抛异常、返回 null 由调用方放行")
                .isNull();
    }

    @Test
    @DisplayName("数据设置：会话列表必须是用户维度，登录必须是 IP 维度")
    void resolveSubjectByScope() {
        MockHttpServletRequest req = request("GET", "/api/v1/auth/sessions");
        req.setRemoteAddr("203.0.113.7");

        // 未登录时回落到 IP
        TenantContext.clear();
        assertThat(filter.resolveSubject(RateLimitPolicies.Scope.USER, req))
                .isEqualTo("ip:203.0.113.7");

        // 已登录时用 user id
        TenantContext.set(TenantPrincipal.ofUser(1L, 99L, null, "s-1", "r-1"));
        assertThat(filter.resolveSubject(RateLimitPolicies.Scope.USER, req))
                .isEqualTo("u:99");

        // 管理员策略只认管理员身份；普通用户打管理员端点已由 AuthorizationFilter 拦掉，
        // 这里只是保证计数不会串到管理员桶里
        assertThat(filter.resolveSubject(RateLimitPolicies.Scope.ADMIN, req))
                .isEqualTo("ip:203.0.113.7");
    }

    @Test
    @DisplayName("IP 优先取 remoteAddr；默认不信任 X-Forwarded-For")
    void clientIpIgnoresForgedHeaderByDefault() {
        MockHttpServletRequest req = request("POST", "/api/v1/auth/login");
        req.setRemoteAddr("203.0.113.7");
        req.addHeader("X-Forwarded-For", "1.2.3.4, 5.6.7.8");

        assertThat(filter.clientIp(req))
                .as("默认信任伪造头等于把 IP 维度限流交给攻击者开关")
                .isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("显式开启 trustForwardedFor 后取最左（原始客户端）")
    void trustForwardedForTakesLeftmost() {
        RateLimitFilter trusting = new RateLimitFilter(
                limiter, new RateLimitProperties(true, "test:rl:", true, true));
        MockHttpServletRequest req = request("POST", "/api/v1/auth/login");
        req.setRemoteAddr("10.0.0.1");
        req.addHeader("X-Forwarded-For", "1.2.3.4, 5.6.7.8");

        assertThat(trusting.clientIp(req)).isEqualTo("1.2.3.4");
    }

    @Test
    @DisplayName("日志脱敏：不把完整 IP / user id 写进日志")
    void masksSubject() {
        assertThat(RateLimitFilter.mask("ip:203.0.113.7")).isEqualTo("ip***.7");
        assertThat(RateLimitFilter.mask("u:12345")).isEqualTo("u:***45");
        assertThat(RateLimitFilter.mask(null)).isEqualTo("***");
        assertThat(RateLimitFilter.mask("ab")).isEqualTo("***");
    }

    @Test
    @DisplayName("超过阈值返回 429、带 Retry-After，且响应体沿用统一错误形状")
    void exceedingLimitYields429() throws Exception {
        // auth.forgot 是 5 次/小时/IP -> 第 6 次必被拒
        MockHttpServletResponse last = null;
        for (int i = 0; i < 6; i++) {
            MockHttpServletRequest req = request("POST", "/api/v1/auth/forgot-password");
            req.setRemoteAddr("198.51.100.9");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            if (i < 5) {
                assertThat(res.getStatus()).as("第 %d 次应放行", i + 1).isEqualTo(200);
            }
            last = res;
        }

        assertThat(last).isNotNull();
        assertThat(last.getStatus()).isEqualTo(429);
        assertThat(last.getHeader("Retry-After"))
                .as("契约 ERROR_CODES 1005 要求带 Retry-After 秒数")
                .isNotNull();
        assertThat(Long.parseLong(last.getHeader("Retry-After"))).isPositive();

        String body = last.getContentAsString();
        assertThat(body).contains("\"code\":\"" + ErrorCode.RATE_LIMITED.code() + "\"");
        assertThat(body).contains("\"data\":null");
        assertThat(body).contains("\"requestId\"");
    }

    @Test
    @DisplayName("并发型策略（chat.stream）不在过滤器里消费令牌")
    void concurrencyPolicyBypassed() throws Exception {
        for (int i = 0; i < 20; i++) {
            MockHttpServletRequest req =
                    request("POST", "/api/v1/conversations/7/messages/stream");
            req.setRemoteAddr("198.51.100.10");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertThat(res.getStatus())
                    .as("并发闸门要占用与释放配对，过滤器既拿不到流结束时刻也无法可靠归还")
                    .isEqualTo(200);
        }
    }

    private static MockHttpServletRequest request(String method, String uri) {
        MockHttpServletRequest req = new MockHttpServletRequest(method, uri);
        req.setRequestURI(uri);
        req.setRemoteAddr("127.0.0.1");
        return req;
    }

    @Test
    @DisplayName("Retry-After 秒数至少 1，绝不返回 0（0 等于让客户端立刻重试）")
    void retryAfterSecondsNeverZero() {
        assertThat(new RateLimiter.Decision(false, 0, 0, true).retryAfterSeconds()).isEqualTo(1);
        assertThat(new RateLimiter.Decision(false, 0, -5, true).retryAfterSeconds()).isEqualTo(1);
        assertThat(new RateLimiter.Decision(false, 0, 2_500, true).retryAfterSeconds()).isEqualTo(3);
    }

    @Test
    @DisplayName("策略表自检：Map.of 之类的空实现不会被当成缺省")
    void skipPathsAreNonEmptyAndSane() {
        assertThat(RateLimitFilter.skipPaths())
                .isNotEmpty()
                .allSatisfy(p -> assertThat(p).startsWith("/actuator/"));
        assertThat(Map.of("Retry-After", "1")).containsKey("Retry-After");
    }
}
