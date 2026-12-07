package com.diewei.application.billing;

import java.time.Instant;

/**
 * 额度流水视图（契约 {@code QuotaTransactionDto}）。
 *
 * <p><b>{@code txType} 用的是契约枚举而不是库枚举</b>：库里 {@code tx_type} 有
 * {@code CONSUME} 与 {@code ADJUST}，契约里只有 {@code ADMIN_ADJUST}。映射见
 * {@link BillingMappings#apiTxType(String)}。
 *
 * <p><b>{@code remark} 是脱敏后的</b>：管理员调整时库里存的是运营写的原始说明
 * （可能含工单号、内部昵称），契约明确「不返回管理员备注原文」。
 */
public record QuotaTransactionView(Long id,
                                   String quotaType,
                                   String txType,
                                   long amount,
                                   long balanceAfter,
                                   String refType,
                                   Long refId,
                                   String remark,
                                   Instant createdAt) {
}
