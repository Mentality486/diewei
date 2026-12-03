package com.diewei.application.common;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 时间来源。
 *
 * <p>业务代码一律注入 {@link Clock} 而不是直接 {@code Instant.now()}：令牌过期、
 * 验证码 10 分钟、连续 5 次失败锁定 15 分钟这些规则全部依赖「现在几点」，
 * 用固定时钟才能写出真正可断言的测试（否则只能 sleep，测试又慢又不稳）。
 *
 * <p>统一 UTC：库表全是 {@code timestamptz}，应用层不得引入本地时区。
 */
@Configuration
public class TimeConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
