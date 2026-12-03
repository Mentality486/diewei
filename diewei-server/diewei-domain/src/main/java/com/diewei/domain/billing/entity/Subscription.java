package com.diewei.domain.billing.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 订阅实例（{@code subscription}，V4__model_media_channel_billing.sql:755）。
 *
 * <p>V1 支付通道未定（TBD-04），订阅可由后台手工授予，故 {@code paymentChannel} /
 * {@code externalOrderId} 允许为空。
 *
 * <p>{@code ux_subscription_active} 保证同一用户同时只有一条 {@code status='ACTIVE'}——
 * 应用层不必自己去重，但**新建 ACTIVE 订阅前必须先结束旧的**，否则插入会撞唯一索引。
 */
@Getter
@Setter
@TableName("subscription")
public class Subscription {

    public static final String STATUS_ACTIVE = "ACTIVE";

    public static final String STATUS_PAST_DUE = "PAST_DUE";

    public static final String STATUS_CANCELLED = "CANCELLED";

    public static final String STATUS_EXPIRED = "EXPIRED";

    @TableId
    private Long id;

    private Long tenantId;

    private Long userId;

    private Long planId;

    private String planCode;

    private String status;

    /** {@code MONTHLY} / {@code YEARLY}。 */
    private String billingCycle;

    private Instant currentPeriodStart;

    private Instant currentPeriodEnd;

    private Boolean autoRenew;

    private Instant cancelledAt;

    private String cancelReason;

    private String paymentChannel;

    private String externalOrderId;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 当前是否处于生效状态。 */
    public boolean isActive() {
        return STATUS_ACTIVE.equals(status);
    }
}
