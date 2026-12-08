package com.diewei.domain.billing.model;

import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 后台支付订单列表的联合投影行（{@code payment_order} LEFT JOIN {@code app_user}）。
 *
 * <p>{@code username} 来自 join，不见于 {@code payment_order} 表，所以不能用实体承载。
 * {@code total} 是 {@code COUNT(*) OVER()} 窗口计数，一次查询同时拿分页总数，
 * 免去第二条 count 语句与两次快照不一致的问题。
 */
@Getter
@Setter
public class PaymentOrderAdminRow {

    private Long id;

    private String orderNo;

    private String channel;

    private String status;

    private Long amountCents;

    private String currency;

    private String planCode;

    private String billingCycle;

    private Long userId;

    private String username;

    private String externalTradeNo;

    private String failReason;

    private Instant createdAt;

    private Instant paidAt;

    private Long total;
}
