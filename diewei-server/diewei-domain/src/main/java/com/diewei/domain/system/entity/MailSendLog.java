package com.diewei.domain.system.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 出站邮件记录（{@code mail_send_log}，V7__auth_slice_support.sql）。
 *
 * <p>存在理由：TBD-06 的 SMTP 通道未选型，开发态把验证码写进日志只是权宜。
 * 日志会被轮转、被采集、也不进库，所以「用户说没收到验证码」时没有第一现场可查。
 * RISK R-EXT-05 的应对明确要求这张表。
 *
 * <p><b>刻意不存验证码与重置链接明文</b>：本表的读者是客服与运维，
 * 他们不该拿到能接管账号的凭证。要查「验证码对不对」只有一条合法路径——让用户重发。
 */
@Getter
@Setter
@TableName("mail_send_log")
public class MailSendLog {

    /** 开发态只打日志、无真实投递。 */
    public static final String PROVIDER_LOG = "LOG";

    /** 真实 SMTP 投递。 */
    public static final String PROVIDER_SMTP = "SMTP";

    public static final String TYPE_VERIFY_EMAIL = "VERIFY_EMAIL";

    public static final String TYPE_RESEND_VERIFICATION = "RESEND_VERIFICATION";

    public static final String TYPE_RESET_PASSWORD = "RESET_PASSWORD";

    @TableId
    private Long id;

    private Long tenantId;

    private Long userId;

    private String toEmail;

    private String mailType;

    private String subject;

    private String provider;

    private String messageId;

    /** SENT / FAILED / SKIPPED。 */
    private String sendStatus;

    private String failReason;

    private String requestId;

    private Instant createdAt;
}
