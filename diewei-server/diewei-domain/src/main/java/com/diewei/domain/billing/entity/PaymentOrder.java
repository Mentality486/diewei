package com.diewei.domain.billing.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.diewei.domain.system.typehandler.JsonbStringTypeHandler;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 支付订单（{@code payment_order}，V14__payment_order.sql）。
 *
 * <p>状态机 {@code CREATED → PAID / CLOSED / FAILED}，<b>只允许自 CREATED 迁移</b>，
 * 由 Mapper 里的条件更新（{@code WHERE status='CREATED'}）保证幂等——重复回调第二次
 * 影响 0 行，据此判定「已处理过」。
 *
 * <p>{@code rawNotify} 是 JSONB，必须 {@code @TableName(autoResultMap = true)} +
 * {@code @TableField(typeHandler = JsonbStringTypeHandler.class)}，否则读写会按字符串
 * 直接进出 PG 的 jsonb 列而报类型错（AGENTS §ORM 三个必踩坑②）。
 */
@Getter
@Setter
@TableName(value = "payment_order", autoResultMap = true)
public class PaymentOrder {

    public static final String STATUS_CREATED = "CREATED";

    public static final String STATUS_PAID = "PAID";

    public static final String STATUS_CLOSED = "CLOSED";

    public static final String STATUS_FAILED = "FAILED";

    public static final String CHANNEL_WECHAT = "WECHAT";

    public static final String CHANNEL_ALIPAY = "ALIPAY";

    public static final String CYCLE_MONTHLY = "MONTHLY";

    public static final String CYCLE_YEARLY = "YEARLY";

    @TableId
    private Long id;

    private Long tenantId;

    private Long userId;

    private String orderNo;

    private String channel;

    private String status;

    private Long planId;

    private String planCode;

    private String billingCycle;

    private Long amountCents;

    private String currency;

    private String subject;

    /** 给客户端的支付凭据：微信 code_url / 支付宝 qr_code。 */
    private String payPayload;

    /** 上游下单响应原文，排障用。 */
    private String channelResponse;

    private String externalTradeNo;

    private String idempotencyKey;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String rawNotify;

    private String failReason;

    private Instant notifiedAt;

    private Instant expiresAt;

    private Instant paidAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;
}
