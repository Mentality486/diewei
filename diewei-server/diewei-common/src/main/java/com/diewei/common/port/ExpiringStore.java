package com.diewei.common.port;

import java.time.Duration;
import java.util.Optional;

/**
 * 一次性短生命周期键值存储端口（验证码、重置令牌、登录失败计数、节流标记）。
 *
 * <p><b>为什么需要这个端口</b>：这些数据有两个共同特征——带 TTL、丢了不影响正确性
 * （最坏结果是让用户重发一次验证码）。写进 PostgreSQL 会给主库增加高频小写入，
 * 而 Redis 天生就是干这个的。
 *
 * <p><b>为什么不直接注入 {@code RedisTemplate}</b>：那会让上层依赖具体的 Redis API，
 * 测试时只能起 Redis 或 mock 掉一大片接口。抽成五个方法的端口后，
 * 单测用一个 {@code HashMap} 实现即可。
 *
 * <p>本端口<b>不吞异常</b>：Redis 挂了该怎么降级由调用方决定
 * （限流类可以 fail-open，验证码类必须 fail-closed），端口不预设策略。
 */
public interface ExpiringStore {

    /**
     * 读一个值。
     *
     * @param key 键
     * @return 值；不存在或已过期时为空
     */
    Optional<String> get(String key);

    /**
     * 写入并设置存活时间。
     *
     * @param key   键
     * @param value 值
     * @param ttl   存活时间
     */
    void set(String key, String value, Duration ttl);

    /**
     * 原子自增，并在键不存在时设置 TTL。
     *
     * <p>「自增 + 设过期」必须原子：两步分开时若第二次调用前进程崩溃，
     * 这个键就永不过期，用户被永久锁定。
     *
     * @param key 键
     * @param ttl 首次创建时设置的存活时间
     * @return 自增后的值
     */
    long increment(String key, Duration ttl);

    /**
     * 删除一个键。
     *
     * @param key 键
     * @return 键原本是否存在
     */
    boolean delete(String key);

    /**
     * 剩余存活时间。
     *
     * @param key 键
     * @return 剩余时间；键不存在时为 {@link Duration#ZERO}
     */
    Duration ttl(String key);
}
