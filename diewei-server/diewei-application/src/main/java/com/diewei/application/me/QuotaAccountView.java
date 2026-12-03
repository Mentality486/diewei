package com.diewei.application.me;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 额度账户视图（对应契约 {@code QuotaAccountDto}）。
 *
 * <p>{@code availableAmount} 直接读库里的值，<b>不在这里重算</b>：
 * 触发器 {@code trg_quota_account_guard} 是唯一的事实来源，
 * 应用层再算一遍迟早会和触发器对不上（V5__system_and_triggers.sql:383）。
 */
public record QuotaAccountView(String quotaType,
                               long totalGranted,
                               long usedAmount,
                               long reservedAmount,
                               long availableAmount,
                               Instant periodStart,
                               Instant periodEnd,
                               Long storageUsedBytes,
                               Long storageQuotaBytes) {
}
