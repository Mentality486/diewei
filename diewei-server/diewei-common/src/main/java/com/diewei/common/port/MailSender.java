package com.diewei.common.port;

/**
 * 邮件发送端口。
 *
 * <p><b>为什么放在 {@code common} 而不是 {@code application}</b>：实现落在
 * {@code application}（它与「什么时候该发信」同属用例侧），而 {@code application}
 * 依赖 {@code common}。若接口放在 {@code application}，实现和接口就成了同模块内的自循环，
 * 单测里也没法用别的模块的实现替换。放在 {@code common} 后方向是
 * {@code application → common ← 实现}，两边都不反向。
 *
 * <p><b>为什么是端口而不是直接依赖具体实现</b>：TBD-06（SMTP 通道）未选型，
 * 开发态只能把内容打进日志。若用例直接 {@code new JavaMailSender()}，
 * 「未选型」这件事就被一个具体实现掩盖了；抽成端口后，用哪种实现由装配决定，一眼可见。
 */
public interface MailSender {

    /**
     * 发送一封验证码/重置类邮件。
     *
     * <p><b>不抛异常</b>：发信失败不应该让「注册」回滚——用户已经写进库了，
     * 重发一次邮件比让用户重填表单更合理。失败会落 {@code mail_send_log.send_status=FAILED}
     * 并记 warn 日志。
     *
     * @param message 邮件内容
     * @return 投递结果，调用方据此落库
     */
    SendResult send(MailMessage message);

    /**
     * 当前实现是否真的能投递。
     *
     * <p>生产环境若返回 {@code false}，启动期应直接失败（D-010：未接入 SMTP 则阻断上线）。
     * 开发态返回 {@code false} 是正常的。
     *
     * @return 能否真实投递
     */
    boolean isDeliverable();

    /**
     * 邮件内容。
     *
     * @param toEmail  收件人
     * @param mailType 见 {@code MailSendLog.TYPE_*} 常量
     * @param subject  主题
     * @param body     纯文本正文
     */
    record MailMessage(String toEmail, String mailType, String subject, String body) {
    }

    /**
     * 投递结果。
     *
     * @param provider   LOG / SMTP
     * @param sendStatus SENT / FAILED / SKIPPED
     * @param messageId  上游返回的消息 ID，可能为 {@code null}
     * @param failReason 失败原因，成功时为 {@code null}
     */
    record SendResult(String provider, String sendStatus, String messageId, String failReason) {
    }
}
