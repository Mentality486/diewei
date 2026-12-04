package com.diewei.security.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 限流配置。
 *
 * @param enabled        总开关。关闭后所有接口不限流（只为本地调试，生产必须开）
 * @param keyPrefix      Redis 键前缀，便于与业务键区分、便于按前缀清理
 * @param trustForwardedFor 是否信任 {@code X-Forwarded-For} 取客户端 IP
 * @param localFallback  Redis 不可用时是否降级为进程内令牌桶
 */
@ConfigurationProperties(prefix = "diewei.rate-limit")
public record RateLimitProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("diewei:rl:") String keyPrefix,
        @DefaultValue("false") boolean trustForwardedFor,
        @DefaultValue("true") boolean localFallback) {

    /**
     * 是否信任 {@code X-Forwarded-For}：默认 <b>false</b>。
     *
     * <p>理由：这个头客户端可以随便写。若默认信任，攻击者每次请求换一个假 IP，
     * 所有按 IP 计数的策略（登录 10 次/分钟、注册 10 次/小时、找回密码 5 次/小时）
     * 会瞬间全部失效——限流还在跑，但永不触发。这比没有限流更危险：
     * 它让人以为有防护。只有确实部署在可信反向代理之后（由 nginx 覆写该头）才可打开。
     */
    public RateLimitProperties {
    }

    /**
     * 是否降级为进程内令牌桶：默认 <b>true</b>。
     *
     * <p>为什么不是「Redis 挂了就全放行」：放行意味着 Redis 抖动一分钟，
     * 这一分钟内所有接口裸奔。降级为本地桶虽然没有跨实例一致性（N 个实例
     * 等于阈值放大 N 倍），但仍能挡住单实例上的暴力破解与脚本刷量。
     *
     * <p>置为 {@code false} 则是故障时拒绝（fail-closed）：宁可误伤正常请求，
     * 也不放过任何一个。适合真正在意被刷的场景，代价是 Redis 故障期间全员 429。
     */
    public boolean localFallbackEnabled() {
        return localFallback;
    }

    /** 拼接完整 Redis 键。 */
    public String key(String suffix) {
        return keyPrefix + suffix;
    }
}
