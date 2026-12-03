package com.diewei.application.mail;

import com.diewei.common.port.MailSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 开发态的邮件实现：把内容打进日志，<b>不真实投递</b>。
 *
 * <p><b>存在的理由</b>：TBD-06 的 SMTP 通道还没有选型（RISK R-EXT-05）。
 * 若此刻为了「看起来完整」编一个假的 {@code SmtpMailSender}，就会在验收时
 * 出现「注册跑通了但用户永远收不到邮件」这种更难查的问题。
 * 明确标注成 LOG 实现，{@link #isDeliverable()} 恒 {@code false}，
 * 装配时用 {@code @ConditionalOnMissingBean} 让真实实现一旦接入就自动顶替。
 *
 * <p><b>为什么不打印验证码</b>：日志会被采集、轮转、被多人看到。
 * 验证码是能接管账号的凭证，写进日志等于把它扩散出去。
 * 开发态调试用邮箱里那条 {@code mail_send_log} 记录（不含码）+ 重发流程即可。
 */
@Configuration
public class LoggingMailSenderConfig {

    /** 开发态实现：只记日志。 */
    public static final class LoggingMailSender implements MailSender {

        private static final Logger log = LoggerFactory.getLogger(LoggingMailSender.class);

        @Override
        public SendResult send(MailMessage message) {
            // 只记元信息（收件人、类型、主题长度），不记正文
            log.info("邮件未真实投递（TBD-06 SMTP 未接入）：to={} type={} subject={}",
                    mask(message.toEmail()), message.mailType(), message.subject());
            return new SendResult("LOG", "SKIPPED", null, "SMTP 通道未接入（TBD-06）");
        }

        @Override
        public boolean isDeliverable() {
            return false;
        }

        /** 邮箱脱敏，避免日志里出现完整地址。 */
        private static String mask(String email) {
            if (email == null || email.isEmpty()) {
                return "";
            }
            int at = email.indexOf('@');
            if (at <= 0) {
                return "***";
            }
            return email.charAt(0) + "***" + email.substring(at);
        }
    }

    /**
     * 装配开发态实现。
     *
     * <p>{@code @ConditionalOnMissingBean} 是这里的关键：将来加了真实 SMTP 实现，
     * 只要它是一个 {@link MailSender} 的 Bean，本方法就自动让位，
     * 不需要回头改这个配置文件（也就不会出现「两个实现同时存在、注入点随机挑一个」）。
     *
     * @return 日志版发信器
     */
    @Bean
    @ConditionalOnMissingBean(MailSender.class)
    public MailSender loggingMailSender() {
        return new LoggingMailSender();
    }
}
