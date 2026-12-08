package com.diewei.application.mail;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 真实 SMTP 通道配置（{@code diewei.mail.*}，R-OPS-02 / TBD-06）。
 *
 * <p><b>为什么是配置类而不是几个 {@code @Value}</b>：SMTP 的参数是一组必须成套出现的值
 * （host / port / from / 是否 STARTTLS），用 {@code @Value} 散落在实现里，
 * 「配漏了一个」只能在发信时才发现。收成一个 record，{@link #deliverable()} 就能集中回答
 * 「这套配置到底能不能投递」——这正是 {@code MailSender.isDeliverable()} 需要的语义。
 *
 * <p><b>默认 {@code enabled=false}</b>：本机没有 SMTP 服务，开发态不该因为缺配置而启动失败。
 * 只有显式置 {@code DIEWEI_MAIL_ENABLED=true} 才会装配真实实现；
 * 未启用时 {@code LoggingMailSenderConfig} 的日志版实现自动兜底（{@code @ConditionalOnMissingBean}）。
 */
@ConfigurationProperties(prefix = "diewei.mail")
public record SmtpMailProperties(
        boolean enabled,
        String host,
        @DefaultValue("587") int port,
        String username,
        String password,
        String from,
        @DefaultValue("迭未 DIWEI") String fromName,
        @DefaultValue("true") boolean starttls,
        @DefaultValue("false") boolean ssl,
        @DefaultValue("5000") int connectTimeoutMs,
        @DefaultValue("5000") int readTimeoutMs) {

    /**
     * 这套配置能否真实投递。
     *
     * <p>只要求 enabled + host + from：username/password 允许为空（内网 relay 常免认证）。
     * 少了 host 或 from 时发不出去，提前判定为不可投递，而不是等 {@code Transport.send} 抛异常。
     */
    public boolean deliverable() {
        return enabled
                && host != null && !host.isBlank()
                && from != null && !from.isBlank();
    }
}
