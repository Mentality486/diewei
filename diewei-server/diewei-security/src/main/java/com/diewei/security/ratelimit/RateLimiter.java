package com.diewei.security.ratelimit;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 令牌桶限流器。
 *
 * <p><b>为什么是令牌桶而不是「计数器 + 固定窗口」</b>：固定窗口在窗口切换处允许
 * 双倍突发——第 59 秒打满 10 次、第 61 秒再打满 10 次，瞬时 20 次，而契约写的是
 * 10 次/分钟。令牌桶按时间连续补充，任意 60 秒滑动区间内都不超过 10 次，与文档语义一致。
 *
 * <p><b>为什么判定必须放在 Lua 里</b>：读余额 → 比较 → 扣减 → 写回，四步在应用侧做
 * 一定存在竞态。并发 20 个请求同时读到「还剩 1 个令牌」时会全部放行，实际放行 20 次。
 * Redis 单线程执行 Lua 保证这段逻辑原子。
 *
 * <p><b>时间取自 Redis 的 {@code TIME} 而不是应用进程的时钟</b>：多实例部署时，
 * 各机器时钟哪怕差 2 秒，限流结果就会随请求落到哪台机器而变。Redis 是唯一参考点。
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    /**
     * 返回 {allowed(0/1), 剩余令牌整数, retryAfterMs}。
     *
     * <p>注意 {@code tokens} 内部是浮点：用 {@code string.format("%.6f")} 落库而不是
     * 直接存 Lua 数字。Lua 的 {@code tostring} 只保留 14 位有效数字且可能输出科学计数法，
     * 两种都会让下次 {@code tonumber} 读出微小误差，长跑后表现为「明明还有 0.4 个令牌却拒绝」。
     */
    private static final String SCRIPT = """
            local key     = KEYS[1]
            local cap     = tonumber(ARGV[1])
            local rate    = tonumber(ARGV[2])
            local cost    = tonumber(ARGV[3])
            local ttlMs   = tonumber(ARGV[4])

            -- 时间以 Redis 为唯一参考点：多实例时钟漂移会让限流结果随实例而变
            local t  = redis.call('TIME')
            local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

            local v = redis.call('HMGET', key, 'tokens', 'ts')
            local tokens = tonumber(v[1])
            local ts     = tonumber(v[2])
            if tokens == nil then
              tokens = cap
              ts = now
            end

            -- 时钟绝不回退：若上次写入的时间戳比现在还晚（实例切换、Redis 恢复自持久化），
            -- 按「没有经过时间」处理，而不是补一大笔令牌
            if ts > now then
              ts = now
            end

            local elapsed = now - ts
            if elapsed > 0 and rate > 0 then
              tokens = math.min(cap, tokens + elapsed * rate)
            end

            local allowed = 0
            if tokens >= cost then
              tokens = tokens - cost
              allowed = 1
            end

            redis.call('HSET', key, 'tokens', string.format('%.6f', tokens), 'ts', now)
            redis.call('PEXPIRE', key, ttlMs)

            -- 拒绝时给出「还要等多久」：客户端据此设 Retry-After，避免无脑重试把桶继续压空
            local retry = 0
            if allowed == 0 then
              local need = cost - tokens
              if rate > 0 then
                retry = math.ceil(need / rate)
              else
                retry = ttlMs
              end
            end

            return { allowed, math.floor(tokens), retry }
            """;

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> SCRIPT_OBJ = new DefaultRedisScript<>(SCRIPT, List.class);

    /** Redis 判定失败后的降级冷却期：这段时间内直接走本地桶，不再每次都等超时。 */
    private static final long DEGRADE_MS = 10_000L;

    /** 本地降级桶的容量上限。超过后淘汰最久未用的键。 */
    private static final int LOCAL_MAX_KEYS = 20_000;

    private final StringRedisTemplate redis;
    private final RateLimitProperties props;

    /** 大于 0 表示「在某时刻之前 Redis 视为不可用」，避免每个请求都付一次连接超时。 */
    private final AtomicLong degradedUntil = new AtomicLong(0);

    /** 仅降级模式使用的进程内桶。访问顺序 = 插入顺序，超出上限淘汰最旧。 */
    private final Map<String, LocalBucket> localBuckets = new LinkedHashMap<>(256, 0.75f, true);

    public RateLimiter(StringRedisTemplate redis, RateLimitProperties props) {
        this.redis = redis;
        this.props = props;
    }

    /**
     * 尝试获取一个令牌。
     *
     * @param policy  策略
     * @param subject 计数主体（IP 或 user id）；{@code null}/空串表示无法识别主体
     * @return 判定结果，永不为 {@code null}
     */
    public Decision tryAcquire(RateLimitPolicies.Policy policy, String subject) {
        if (policy == null || !policy.isBucket()) {
            return Decision.allow(Integer.MAX_VALUE);
        }
        if (subject == null || subject.isBlank()) {
            // 识别不出主体时放行：限流不该因为「拿不到 IP」把正常请求全拒掉。
            // subject 为空本身是不可能的（getRemoteAddr 必有值），走到这里说明调用方漏传，
            // 记日志让问题暴露，而不是静默按 "null" 共用一个桶（那会变成一个人拖垮所有人）。
            log.warn("限流主体为空，放行：policy={}", policy.key());
            return Decision.allow(policy.limit());
        }

        String key = props.key(policy.key() + ":" + subject);
        int capacity = policy.limit();
        // 补充速率：每毫秒多少令牌。600 次/分钟 => 0.01 令牌/毫秒
        double refillPerMs = capacity / (double) Math.max(1L, policy.windowMillis());
        // 桶空闲到「完全充满」之后就没有继续保留的意义，过期即视为全新
        long ttlMs = (long) Math.ceil(capacity / Math.max(refillPerMs, 1e-9)) + 1_000L;

        if (props.enabled() && redis == null) {
            // 没有 Redis 模板（单测或配置残缺）：直接走本地桶。
            // 不在这里抛异常——限流器缺失不该让整个请求失败，但会 warn 一次让配置问题可见。
            if (degradedUntil.get() == 0) {
                degradedUntil.set(System.currentTimeMillis() + DEGRADE_MS);
                log.warn("未注入 RedisTemplate，限流走本地降级");
            }
            return localTryAcquire(key, capacity, refillPerMs);
        }

        if (System.currentTimeMillis() < degradedUntil.get() || !props.enabled()) {
            return props.enabled() ? localTryAcquire(key, capacity, refillPerMs) : Decision.allow(capacity);
        }

        try {
            @SuppressWarnings("unchecked")
            List<Long> res = (List<Long>) redis.execute(
                    SCRIPT_OBJ,
                    List.of(key),
                    String.valueOf(capacity),
                    String.valueOf(refillPerMs),
                    "1",
                    String.valueOf(ttlMs));
            if (res == null || res.size() < 3) {
                log.warn("限流脚本返回格式异常，放行：key={} result={}", key, res);
                return Decision.allow(capacity);
            }
            boolean allowed = res.get(0) != null && res.get(0) == 1L;
            int remaining = res.get(1) == null ? 0 : (int) Math.max(0, res.get(1));
            long retryAfterMs = res.get(2) == null ? 0 : Math.max(0, res.get(2));
            return new Decision(allowed, remaining, retryAfterMs, false);
        } catch (RuntimeException e) {
            // Redis 不可用：不吞异常当没事发生，而是明确降级并留下日志
            long until = System.currentTimeMillis() + DEGRADE_MS;
            degradedUntil.set(until);
            if (props.localFallbackEnabled()) {
                log.warn("限流改为本地降级（{} 秒内不再尝试 Redis）：{}", DEGRADE_MS / 1000, e.toString());
                return localTryAcquire(key, capacity, refillPerMs);
            }
            log.error("限流不可用且未配置本地降级，拒绝请求：policy={} subject={}", policy.key(), subject);
            return new Decision(false, 0, 1_000L, true);
        }
    }

    /** 进程内兜底：单实例正确，多实例等于阈值放大约数倍（已在 javadoc 与文档中说明）。 */
    private Decision localTryAcquire(String key, int capacity, double refillPerMs) {
        long now = System.currentTimeMillis();
        synchronized (localBuckets) {
            if (localBuckets.size() > LOCAL_MAX_KEYS) {
                var it = localBuckets.keySet().iterator();
                if (it.hasNext()) {
                    it.next();
                    it.remove();
                }
            }
            LocalBucket b = localBuckets.get(key);
            if (b == null) {
                b = new LocalBucket(capacity, now);
                localBuckets.put(key, b);
            }
            return b.acquire(now, capacity, refillPerMs);
        }
    }

    /** 当前是否处于 Redis 降级状态，供健康检查与测试使用。 */
    public boolean degraded() {
        return System.currentTimeMillis() < degradedUntil.get();
    }

    @PreDestroy
    void shutdown() {
        synchronized (localBuckets) {
            localBuckets.clear();
        }
    }

    /**
     * 一次判定的结果。
     *
     * @param allowed      是否放行
     * @param remaining    剩余令牌（向下取整）
     * @param retryAfterMs 建议重试等待毫秒；放行时为 0
     * @param degraded     是否来自降级路径
     */
    public record Decision(boolean allowed, int remaining, long retryAfterMs, boolean degraded) {

        static Decision allow(int remaining) {
            return new Decision(true, remaining, 0, false);
        }

        /** 转成 {@code Retry-After} 头需要的秒数（最小 1 秒，绝不返回 0）。 */
        public long retryAfterSeconds() {
            if (retryAfterMs <= 0) {
                return 1;
            }
            return Math.max(1, (retryAfterMs + 999) / 1000);
        }
    }

    /** 进程内令牌桶。 */
    private static final class LocalBucket {

        private double tokens;
        private long lastMs;

        LocalBucket(int capacity, long nowMs) {
            this.tokens = capacity;
            this.lastMs = nowMs;
        }

        Decision acquire(long nowMs, int capacity, double refillPerMs) {
            long elapsed = Math.max(0, nowMs - lastMs);
            if (elapsed > 0) {
                tokens = Math.min(capacity, tokens + elapsed * refillPerMs);
                lastMs = nowMs;
            }
            if (tokens >= 1) {
                tokens -= 1;
                return new Decision(true, (int) Math.floor(tokens), 0, true);
            }
            long retryMs = refillPerMs > 0 ? (long) Math.ceil((1 - tokens) / refillPerMs) : 1000L;
            return new Decision(false, 0, retryMs, true);
        }
    }

    /** 供测试注入固定策略；生产不调用。 */
    static List<String> policyKeys() {
        List<String> keys = new ArrayList<>();
        for (RateLimitPolicies.Policy p : RateLimitPolicies.ALL) {
            keys.add(p.key());
        }
        return keys;
    }
}
