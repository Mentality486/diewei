package com.diewei.application.billing;

import java.time.Instant;

/**
 * 额度账户视图（契约 {@code QuotaAccountDto}）。
 *
 * <p><b>{@code availableAmount} 直接读库、不在这里重算</b>：不变式
 * {@code available = total - used - reserved} 由数据库触发器
 * {@code trg_quota_account_guard} 维护，是唯一事实源。Java 侧重算一遍会有两个问题：
 * ①两处算法一旦不同步，用户看到的可用额度与扣费时的判定不一致，表现为「显示还有额度却报 1702」；
 * ②重算会掩盖触发器坏掉这件事，而触发器坏掉必须立刻发现。
 *
 * <p>{@code storageUsedBytes} / {@code storageQuotaBytes} 可空：STORAGE 账户行至今不存在
 * （存储用量是从文档与媒体实时聚合的），此时整个 {@code storage} 对象为 null，
 * 而不是填 0——0 会被前端理解成「配额用完了」。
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
