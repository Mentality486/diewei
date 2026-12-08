package com.diewei.domain.billing.model;

import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 后台额度异常行（{@code GET /api/v1/admin/quota/anomalies}）。
 *
 * <p>异常是「算出来的」，不是「存下来的」——库里没有异常表，每次都是拿
 * {@code quota_account} 的三列现算。这么做的好处是不会出现「异常表与账户表
 * 不同步」的第二类问题；代价是每次查询要走一遍全表条件判断，
 * 所以只给后台按页拉，不放进用户侧任何同步路径。
 *
 * <p>{@code balance} / {@code expected} / {@code diff} 三个数一起返回，
 * 是因为单看「有异常」运营没法判断严重程度：差 1 个 token 与差 20 万 token
 * 处理方式完全不同。{@code diff} 由 SQL 算好而不是让前端减，
 * 避免两侧对「expected」的口径理解不一致（余额口径有 reserved 参与与否两种）。
 */
@Getter
@Setter
public class QuotaAnomalyRow {

    private Long accountId;

    private Long tenantId;

    private Long userId;

    private String quotaType;

    /** NEGATIVE_BALANCE / OVER_GRANT / SETTLE_MISMATCH。 */
    private String anomalyType;

    /** 当前 {@code available_amount}。 */
    private Long balance;

    /** 按不变式算出的应有余额：{@code total_granted - used_amount - reserved_amount}。 */
    private Long expected;

    /** {@code balance - expected}，正负都算异常。 */
    private Long diff;

    /** 该账户最后一次变更时间，用作「异常发现时间」的近似值。 */
    private Instant detectedAt;
}
