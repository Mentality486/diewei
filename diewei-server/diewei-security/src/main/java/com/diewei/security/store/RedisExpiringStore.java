package com.diewei.security.store;

import com.diewei.common.port.ExpiringStore;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * {@link ExpiringStore} 的 Redis 实现。
 *
 * <p><b>为什么落在 {@code diewei-security}</b>：本模块是唯一持有
 * {@code spring-boot-starter-data-redis} 的「业务侧」模块，而本端口的真实用途
 * （验证码、登录失败计数、限流节流键）全部属于认证环节。放到 {@code application}
 * 会为了一个 Redis 客户端把整个编排层绑上缓存依赖。
 *
 * <p><b>不吞异常</b>：端口约定由调用方决定降级策略
 * （限流 fail-open、验证码 fail-closed），这里原样抛出
 * {@code RedisConnectionFailureException}。
 */
@Component
public class RedisExpiringStore implements ExpiringStore {

    private final StringRedisTemplate redis;

    public RedisExpiringStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Optional<String> get(String key) {
        return Optional.ofNullable(redis.opsForValue().get(key));
    }

    @Override
    public void set(String key, String value, Duration ttl) {
        redis.opsForValue().set(key, value, ttl);
    }

    /**
     * {@inheritDoc}
     *
     * <p><b>只在键还没有 TTL 时补一次 TTL</b>，而不是每次自增都无条件 {@code EXPIRE}。
     * 无条件重置的后果是：攻击者只要每 14 分钟试一次密码，计数就永远归不了零，
     * 「连续 5 次失败锁 15 分钟」变成「试过一次就永久上锁」。
     *
     * <p>检查与设置之间存在极窄的并发窗口，但两个线程都读到「无 TTL」时写入的是同一个
     * TTL，结果一致；真正不安全的写法是无条件覆盖 TTL，那会让窗口每次都被踩中。
     */
    @Override
    public long increment(String key, Duration ttl) {
        Long value = redis.opsForValue().increment(key);
        if (value == null) {
            throw new IllegalStateException("Redis INCR 返回空：" + key);
        }
        if (value == 1L) {
            // 键是本次 INCR 才创建的，必然没有 TTL，无需再查一次
            redis.expire(key, ttl.toSeconds(), TimeUnit.SECONDS);
        } else {
            Long remaining = redis.getExpire(key, TimeUnit.SECONDS);
            if (remaining == null || remaining < 0) {
                redis.expire(key, ttl.toSeconds(), TimeUnit.SECONDS);
            }
        }
        return value;
    }

    @Override
    public boolean delete(String key) {
        return Boolean.TRUE.equals(redis.delete(key));
    }

    @Override
    public Duration ttl(String key) {
        Long seconds = redis.getExpire(key, TimeUnit.SECONDS);
        // -2 = 键不存在，-1 = 键存在但无 TTL。后者说明写 TTL 的那一步丢了，
        // 对调用方等价于「它还活着但不知道何时死」——按 0 返回会误判为已过期，
        // 故统一按 ZERO 处理并让调用方自己决定（当前所有调用方都把 ZERO 当失效）。
        if (seconds == null || seconds < 0) {
            return Duration.ZERO;
        }
        return Duration.ofSeconds(seconds);
    }
}
