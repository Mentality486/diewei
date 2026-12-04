package com.diewei.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 网关配置（{@code diewei.gateway.*}）。
 *
 * <p><b>为什么默认值取这些数</b>：
 * <ul>
 *   <li>{@code default-timeout-ms=120000}：与 V6 种子 {@code model_provider.timeout_ms}
 *       的默认值一致。真实上游的首字延迟常见 1~3 秒，但整段响应（长回答）可能到分钟级；
 *       120 秒是「不会误杀正常长回答」与「不会让用户干等」的折中。</li>
 *   <li>{@code max-retries=2}：只用于非流式。三次尝试（首次 + 2 次重试）覆盖瞬时抖动，
 *       再多就变成「上游挂了还替它扛流量」。V4 的 CHECK 也限制在 0~5。</li>
 *   <li>{@code retry-backoff-ms=300}：指数退避的基数，实际等待 300 / 600 毫秒。
 *       再长会让同步接口（摘要任务）的尾延迟变得不可控。</li>
 *   <li>熔断 {@code minimum-number-of-calls=10}：低于 10 次的失败率没有统计意义，
 *       3 次里错 2 次就熔断会让偶发抖动误伤整段时间。</li>
 * </ul>
 */
@ConfigurationProperties("diewei.gateway")
public class GatewayProperties {

    /** 未在 {@code model_provider.timeout_ms} 上配置时的连接与首字节超时。 */
    private int defaultTimeoutMs = 120_000;

    /** 未在 {@code model_provider.max_retries} 上配置时的重试次数（仅非流式）。 */
    private int defaultMaxRetries = 2;

    /** 重试指数退避基数（毫秒）。 */
    private long retryBackoffMs = 300;

    /** 是否在流式请求里带 {@code stream_options.include_usage}（拿最后一次 usage 用于计量）。 */
    private boolean streamIncludeUsage = true;

    /** User-Agent，便于上游侧排查。 */
    private String userAgent = "diewei-server/1.0";

    /** 熔断参数。 */
    private CircuitBreaker circuitBreaker = new CircuitBreaker();

    public int getDefaultTimeoutMs() {
        return defaultTimeoutMs;
    }

    public void setDefaultTimeoutMs(int defaultTimeoutMs) {
        this.defaultTimeoutMs = defaultTimeoutMs;
    }

    public int getDefaultMaxRetries() {
        return defaultMaxRetries;
    }

    public void setDefaultMaxRetries(int defaultMaxRetries) {
        this.defaultMaxRetries = defaultMaxRetries;
    }

    public long getRetryBackoffMs() {
        return retryBackoffMs;
    }

    public void setRetryBackoffMs(long retryBackoffMs) {
        this.retryBackoffMs = retryBackoffMs;
    }

    public boolean isStreamIncludeUsage() {
        return streamIncludeUsage;
    }

    public void setStreamIncludeUsage(boolean streamIncludeUsage) {
        this.streamIncludeUsage = streamIncludeUsage;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public void setUserAgent(String userAgent) {
        this.userAgent = userAgent;
    }

    public CircuitBreaker getCircuitBreaker() {
        return circuitBreaker;
    }

    public void setCircuitBreaker(CircuitBreaker circuitBreaker) {
        this.circuitBreaker = circuitBreaker;
    }

    /** 熔断器参数。 */
    public static class CircuitBreaker {

        /** 统计窗口内失败率达到该百分比即打开。 */
        private int failureRateThreshold = 50;

        /** 窗口内至少这么多次调用才开始算失败率。 */
        private int minimumNumberOfCalls = 10;

        /** 滑动窗口大小（按次数）。 */
        private int slidingWindowSize = 20;

        /** 打开后保持多久再放一个探测请求（半开）。 */
        private int waitDurationSeconds = 30;

        /** 半开状态下允许的探测次数。 */
        private int permittedCallsInHalfOpen = 2;

        public int getFailureRateThreshold() {
            return failureRateThreshold;
        }

        public void setFailureRateThreshold(int failureRateThreshold) {
            this.failureRateThreshold = failureRateThreshold;
        }

        public int getMinimumNumberOfCalls() {
            return minimumNumberOfCalls;
        }

        public void setMinimumNumberOfCalls(int minimumNumberOfCalls) {
            this.minimumNumberOfCalls = minimumNumberOfCalls;
        }

        public int getSlidingWindowSize() {
            return slidingWindowSize;
        }

        public void setSlidingWindowSize(int slidingWindowSize) {
            this.slidingWindowSize = slidingWindowSize;
        }

        public int getWaitDurationSeconds() {
            return waitDurationSeconds;
        }

        public void setWaitDurationSeconds(int waitDurationSeconds) {
            this.waitDurationSeconds = waitDurationSeconds;
        }

        public int getPermittedCallsInHalfOpen() {
            return permittedCallsInHalfOpen;
        }

        public void setPermittedCallsInHalfOpen(int permittedCallsInHalfOpen) {
            this.permittedCallsInHalfOpen = permittedCallsInHalfOpen;
        }
    }
}
