package com.diewei.application.mail;

import com.diewei.common.port.MailSender;
import jakarta.mail.Authenticator;
import jakarta.mail.Message;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Date;
import java.util.Properties;

/**
 * 真实 SMTP 邮件实现（R-OPS-02）。
 *
 * <p><b>装配条件</b>：只有 {@code diewei.mail.enabled=true} 时才装配。未启用时本类不产出 Bean，
 * {@link LoggingMailSenderConfig#loggingMailSender()} 的 {@code @ConditionalOnMissingBean} 自动兜底。
 * 这样「有没有真实通道」完全由配置决定，代码里没有「假装成功」的分支。
 *
 * <p><b>为什么 {@link #send} 不抛异常</b>：见 {@code MailSender} 端口的 javadoc——发信失败不该让
 * 「注册/建管理员」这类业务主流程回滚。失败一律落成 {@code SendResult(provider="SMTP", status="FAILED")}，
 * 由调用方写 {@code mail_send_log} 并记 warn。
 */
@Slf4j
@Configuration
@ConditionalOnProperty(prefix = "diewei.mail", name = "enabled", havingValue = "true")
public class SmtpMailSenderConfig {

    /** 装配真实 SMTP 实现。BOM 已管理 jakarta.mail-api / angus 实现的版本。 */
    @Bean
    public MailSender smtpMailSender(SmtpMailProperties props) {
        return new SmtpMailSender(props);
    }

    /** 基于 Jakarta Mail（Eclipse Angus SMTP 传输实现）的 {@link MailSender}。 */
    static final class SmtpMailSender implements MailSender {

        private final SmtpMailProperties props;

        SmtpMailSender(SmtpMailProperties props) {
            this.props = props;
        }

        @Override
        public SendResult send(MailMessage message) {
            if (!isDeliverable()) {
                // 配置不全时不该走到这里（create 会先拦），但 send 仍要自我保护，绝不假装 SENT。
                return new SendResult("SMTP", "FAILED", null, "SMTP 未启用或缺少 host/from 配置");
            }
            try {
                Session session = Session.getInstance(transportProperties(), authenticator());
                MimeMessage msg = new MimeMessage(session);
                msg.setFrom(new InternetAddress(props.from(), props.fromName(), "UTF-8"));
                msg.setRecipients(Message.RecipientType.TO, InternetAddress.parse(message.toEmail()));
                msg.setSubject(message.subject(), "UTF-8");
                msg.setText(message.body(), "UTF-8");
                msg.setSentDate(new Date());
                // Transport.send 用会话里的 mail.smtp.host 建连接；不显式 connect 以便走完关闭逻辑。
                Transport.send(msg);
                return new SendResult("SMTP", "SENT", msg.getMessageID(), null);
            } catch (Exception e) {
                log.warn("SMTP 投递失败：to={} type={} 原因={}",
                        mask(message.toEmail()), message.mailType(), e.toString());
                return new SendResult("SMTP", "FAILED", null, abbreviate(e));
            }
        }

        @Override
        public boolean isDeliverable() {
            return props.deliverable();
        }

        /**
         * 把 record 配置翻译成 Jakarta Mail 的 {@code Properties}。
         *
         * <p>只用 {@code mail.smtp.*} 这些标准键，不引第三方配置前缀：
         * 这样单元/集成测试可以用同一个实现对接任意 SMTP 服务（含 Python 手写的 sink）。
         */
        private Properties transportProperties() {
            Properties p = new Properties();
            p.put("mail.smtp.host", props.host());
            p.put("mail.smtp.port", String.valueOf(props.port()));
            p.put("mail.smtp.connectiontimeout", String.valueOf(props.connectTimeoutMs()));
            p.put("mail.smtp.timeout", String.valueOf(props.readTimeoutMs()));
            boolean auth = props.username() != null && !props.username().isBlank();
            p.put("mail.smtp.auth", String.valueOf(auth));
            if (props.starttls()) {
                p.put("mail.smtp.starttls.enable", "true");
            }
            if (props.ssl()) {
                p.put("mail.smtp.ssl.enable", "true");
            }
            return p;
        }

        /** 仅在有账号时才提供认证器；内网免认证 relay 不应被塞一个空的 PasswordAuthentication。 */
        private Authenticator authenticator() {
            if (props.username() == null || props.username().isBlank()) {
                return null;
            }
            return new Authenticator() {
                @Override
                protected PasswordAuthentication getPasswordAuthentication() {
                    return new PasswordAuthentication(props.username(), props.password());
                }
            };
        }

        /** 邮箱脱敏，避免日志扩散完整地址（与 LoggingMailSender 同口径）。 */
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

        private static String abbreviate(Exception e) {
            String text = e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ": " + e.getMessage());
            return text.length() <= 200 ? text : text.substring(0, 200);
        }
    }
}
