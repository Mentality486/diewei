package com.diewei.domain.billing.model;

import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 后台订阅列表的联合投影行。
 *
 * <p><b>为什么不用 {@code Subscription} 实体</b>：契约
 * {@code SubscriptionDto} 要求 {@code planName}，而 {@code subscription} 表里只有
 * {@code plan_code} 快照（套餐改名后历史订阅仍显示当时的 code，这是刻意的：
 * 订阅是合同，不能因为运营改了套餐名就悄悄变）。所以 {@code planName} 必须
 * 从 {@code subscription_plan} join 出来，实体装不下这个字段。
 *
 * <p>别名一律 snake_case（{@code plan_name}）由 MyBatis 映射到驼峰字段，
 * 这样 SQL 与 Java 两侧都不用写 {@code AS "planName"} 这种带引号的别名。
 *
 * <p>table 式的「运营总览」还要看金额，故带上 {@code price_monthly}：
 * <b>注意这是套餐当前挂牌价，不是这单实际成交价</b>——本期没有支付通道，
 * 实际收退款不存在，用挂牌价做「预期 MRR」是可以的，但不能当营收报表读。
 */
@Getter
@Setter
public class SubscriptionAdminRow {

    private Long id;

    private Long tenantId;

    private Long userId;

    private String planCode;

    private String planName;

    private String status;

    private String billingCycle;

    private Instant currentPeriodStart;

    private Instant currentPeriodEnd;

    private Boolean autoRenew;

    private Instant cancelledAt;

    /** 套餐当前挂牌月价，仅用于后台列表展示；非本单成交价。 */
    private BigDecimal priceMonthly;

    private Instant createdAt;
}
