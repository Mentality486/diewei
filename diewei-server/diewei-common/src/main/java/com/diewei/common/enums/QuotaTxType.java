package com.diewei.common.enums;

/**
 * 额度流水类型。取值与 {@code quota_transaction.tx_type} 的 {@code ck_quota_tx_type} 严格一致。
 *
 * <p>预扣/结算三件套（MODULE_DESIGN §3.2.3）：
 * {@link #RESERVE} 预扣 → {@link #SETTLE} 按实际用量结算并返还差额；
 * 调用整体失败则 {@link #RELEASE} 全额返还。
 */
public enum QuotaTxType {

    /** 发放（套餐、奖励、后台调整正向）。 */
    GRANT,

    /** 预扣：先占额度，防并发超支。 */
    RESERVE,

    /** 结算：实扣 = min(预扣, 实际)，差额返还。 */
    SETTLE,

    /** 释放：调用失败全额返还。 */
    RELEASE,

    /** 直接消耗（无预扣场景，如一次性调用）。 */
    CONSUME,

    /** 退款。 */
    REFUND,

    /** 后台人工调整（正负皆可，必带原因）。 */
    ADJUST,

    /** 到期清零。 */
    EXPIRE
}
