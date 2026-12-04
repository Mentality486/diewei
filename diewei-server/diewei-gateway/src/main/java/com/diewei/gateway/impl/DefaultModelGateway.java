package com.diewei.gateway.impl;

import com.diewei.common.api.ErrorCode;
import com.diewei.gateway.ModelGateway;
import com.diewei.gateway.config.GatewayProperties;
import com.diewei.gateway.error.ModelUpstreamException;
import com.diewei.gateway.provider.ChatChunk;
import com.diewei.gateway.provider.ChatStream;
import com.diewei.gateway.provider.ModelProviderAdapter;
import com.diewei.gateway.route.ModelRoute;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 网关默认实现：按协议选适配器，加上重试与熔断。
 *
 * <p><b>为什么重试放这里而不放适配器</b>：适配器只该懂「怎么跟这一个上游说话」，
 * 「失败了再来一次」是策略，对所有协议一致。放适配器里会导致每加一个供应商
 * 就要重新实现一遍退避逻辑，而三份退避迟早会出现不同的错误。
 *
 * <p><b>流式为什么只重试「首包前」的失败</b>：一旦已经开始向客户端输出，
 * 重试会让用户看到「前半段 + 重新开始的前半段」。而首包前的失败（连接失败、
 * 401、429）还没有任何字节离开本进程，重试是安全的——这个边界由
 * 「先拿到 HttpResponse 再返回 ChatStream」保证：{@code stream()} 在
 * 上游返回非 200 时抛异常，此时调用方还没开始迭代。
 *
 * <p><b>熔断器按 {@code modelId} 分桶</b>：一个模型的下游故障不该熔断另一个模型。
 * 用 {@code modelId} 而不是 {@code modelCode}，因为同一个对外名可能在不同租户
 * 下路由到不同上游配置。
 */
public class DefaultModelGateway implements ModelGateway {

    private static final Logger log = LoggerFactory.getLogger(DefaultModelGateway.class);

    private final Map<ModelProviderAdapter.ProviderProtocol, ModelProviderAdapter> adapters =
            new EnumMap<>(ModelProviderAdapter.ProviderProtocol.class);
    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final GatewayProperties properties;

    /** 缓存「桶名 → 熔断器」，避免每次调用都走 registry 的锁。 */
    private final Map<String, CircuitBreaker> breakers = new ConcurrentHashMap<>();

    public DefaultModelGateway(ModelProviderAdapter adapter,
                               GatewayProperties properties) {
        this(List.of(adapter), properties);
    }

    public DefaultModelGateway(List<ModelProviderAdapter> adapterList,
                               GatewayProperties properties) {
        for (ModelProviderAdapter a : adapterList) {
            adapters.put(a.protocol(), a);
        }
        this.properties = properties;
        this.circuitBreakerRegistry = CircuitBreakerRegistry.of(circuitBreakerConfig(properties));
    }

    private static CircuitBreakerConfig circuitBreakerConfig(GatewayProperties p) {
        GatewayProperties.CircuitBreaker cb = p.getCircuitBreaker();
        return CircuitBreakerConfig.custom()
                .failureRateThreshold(cb.getFailureRateThreshold())
                .minimumNumberOfCalls(cb.getMinimumNumberOfCalls())
                .slidingWindowSize(cb.getSlidingWindowSize())
                .waitDurationInOpenState(Duration.ofSeconds(cb.getWaitDurationSeconds()))
                .permittedNumberOfCallsInHalfOpenState(cb.getPermittedCallsInHalfOpen())
                // 「上游说错」不该算熔断失败：401 是用户钥匙问题，429/402 是对方的配额，
                // 把它们算进去会让一个配错 Key 的用户把整个模型熔断掉
                .ignoreExceptions(ModelUpstreamException.class, IllegalArgumentException.class)
                .recordException(e -> e instanceof ModelUpstreamException u && u.retryable())
                .build();
    }

    private ModelProviderAdapter adapterFor(ModelRoute route) {
        ModelProviderAdapter adapter = adapters.get(route.protocol());
        if (adapter == null) {
            throw new ModelUpstreamException(ErrorCode.MODEL_NOT_AVAILABLE,
                    "未接入该协议：" + route.protocol(), 0, null, false, null);
        }
        return adapter;
    }

    private CircuitBreaker breakerOf(ModelRoute route) {
        String key = route.modelId() == null ? route.modelCode() : String.valueOf(route.modelId());
        return breakers.computeIfAbsent(key, k -> circuitBreakerRegistry.circuitBreaker(k));
    }

    // ==================== 流式 ====================

    @Override
    public ChatStream stream(ModelRoute route, ModelProviderAdapter.ChatRequest request) {
        CircuitBreaker breaker = breakerOf(route);
        if (!breaker.tryAcquirePermission()) {
            throw new ModelUpstreamException(ErrorCode.MODEL_CIRCUIT_OPEN,
                    "模型 " + route.modelCode() + " 处于熔断状态，请稍后重试", 0, null, true, null);
        }
        ModelProviderAdapter adapter = adapterFor(route);
        long start = System.nanoTime();
        try {
            ChatStream raw = adapter.stream(route, request);
            breaker.onSuccess(System.nanoTime() - start, java.util.concurrent.TimeUnit.NANOSECONDS);
            // 包一层：close 时释放许可，并把「流中途失败」计入熔断统计
            return new MeteredChatStream(raw, breaker);
        } catch (RuntimeException e) {
            breaker.onError(System.nanoTime() - start, java.util.concurrent.TimeUnit.NANOSECONDS, e);
            throw e;
        }
    }

    /** 流包装：把流的生命周期映射成熔断器的成功/失败事件。 */
    private static final class MeteredChatStream implements ChatStream {

        private final ChatStream delegate;
        private final CircuitBreaker breaker;
        private final long startNanos = System.nanoTime();
        private boolean failed;

        MeteredChatStream(ChatStream delegate, CircuitBreaker breaker) {
            this.delegate = delegate;
            this.breaker = breaker;
        }

        @Override
        public ChatChunk next() {
            try {
                return delegate.next();
            } catch (RuntimeException e) {
                failed = true;
                breaker.onError(System.nanoTime() - startNanos,
                        java.util.concurrent.TimeUnit.NANOSECONDS, e);
                throw e;
            }
        }

        @Override
        public void close() {
            try {
                delegate.close();
            } finally {
                if (!failed) {
                    breaker.onSuccess(System.nanoTime() - startNanos,
                            java.util.concurrent.TimeUnit.NANOSECONDS);
                }
            }
        }
    }

    // ==================== 非流式（可重试） ====================

    @Override
    public ModelProviderAdapter.ChatCompletion complete(ModelRoute route,
                                                        ModelProviderAdapter.ChatRequest request) {
        return withRetry(route, () -> {
            ModelProviderAdapter adapter = adapterFor(route);
            return breakerCall(route, () -> adapter.complete(route, request));
        });
    }

    @Override
    public ModelProviderAdapter.EmbeddingResult embed(ModelRoute route,
                                                      ModelProviderAdapter.EmbeddingRequest request) {
        return withRetry(route, () -> {
            ModelProviderAdapter adapter = adapterFor(route);
            return breakerCall(route, () -> adapter.embed(route, request));
        });
    }

    @Override
    public ModelProviderAdapter.CapabilityProbe probe(ModelRoute route) {
        // 探活不重试、不计熔断：它就是用来回答「现在通不通」的，
        // 重试会让一个已经恢复的地址看起来更像没恢复，熔断会让它永远探不通
        return adapterFor(route).probe(new ModelProviderAdapter.ProviderCredential(
                route.apiKey(), route.baseUrl()));
    }

    private <T> T breakerCall(ModelRoute route, java.util.function.Supplier<T> call) {
        CircuitBreaker breaker = breakerOf(route);
        if (!breaker.tryAcquirePermission()) {
            throw new ModelUpstreamException(ErrorCode.MODEL_CIRCUIT_OPEN,
                    "模型 " + route.modelCode() + " 处于熔断状态，请稍后重试", 0, null, true, null);
        }
        long start = System.nanoTime();
        try {
            T result = call.get();
            breaker.onSuccess(System.nanoTime() - start, java.util.concurrent.TimeUnit.NANOSECONDS);
            return result;
        } catch (RuntimeException e) {
            breaker.onError(System.nanoTime() - start, java.util.concurrent.TimeUnit.NANOSECONDS, e);
            throw e;
        }
    }

    /**
     * 指数退避重试。
     *
     * <p>只重试 {@code retryable} 的失败（超时、5xx、429）。401/402/404 立刻抛出——
     * 重试一个错误的 Key 只会让上游把它记成「暴力尝试」，可能触发对方的风控。
     *
     * <p>重试次数取 {@code model_provider.max_retries}，缺省用全局配置。
     */
    private <T> T withRetry(ModelRoute route, java.util.function.Supplier<T> call) {
        int maxRetries = route.maxRetries() >= 0
                ? Math.min(route.maxRetries(), 5)
                : Math.max(0, properties.getDefaultMaxRetries());
        long backoff = Math.max(0, properties.getRetryBackoffMs());

        RuntimeException last = null;
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            try {
                return call.get();
            } catch (ModelUpstreamException e) {
                last = e;
                if (!e.retryable() || attempt == maxRetries) {
                    throw e;
                }
                sleepBackoff(backoff, attempt, e);
            }
        }
        throw last == null
                ? new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_ERROR, "重试耗尽", 0, null, false, null)
                : last;
    }

    private static void sleepBackoff(long baseMs, int attempt, ModelUpstreamException e) {
        if (baseMs <= 0) {
            return;
        }
        // 指数退避 + 抖动：抖动避免多个并发请求在同一毫秒一起重试（thundering herd）
        long delay = baseMs * (1L << Math.min(attempt, 5));
        long jitter = ThreadLocalRandom.current().nextLong(Math.max(1, delay / 2));
        long total = Math.min(delay + jitter, 5_000);
        try {
            Thread.sleep(total);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_TIMEOUT,
                    "重试等待被中断", 0, null, false, ie);
        }
        log.debug("重试第 {} 次，等待 {}ms，原因={}", attempt + 1, total, e.describe());
    }
}
