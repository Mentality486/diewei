package com.diewei.application.billing;

/**
 * 额度摘要视图（契约 {@code QuotaSummaryDto}）。
 *
 * <p>契约里 {@code token} 与 {@code storage} 是两个<b>具名对象</b>而不是数组：客户端
 * 「还有多少 token」是高频路径，让每个前端自己从数组里筛 TOKEN 是把稳定成本转嫁给每一处调用。
 *
 * <p><b>从 {@code application.me} 迁到本包</b>（第 8 批）：额度是 billing 域的聚合根，
 * 之前放在 me 包里是因为只有 {@code GET /me} 需要它；现在 {@code GET /quota} 也要，
 * 而 me 依赖 billing 才是正确方向（否则 billing 要反向依赖 me 的视图类型）。
 *
 * <p>{@code resetAt} 仍然可能为 {@code null}：额度周期重置依赖定时任务写入
 * {@code period_end}，本批只做「读到什么显示什么」，不编日期。
 */
public record QuotaSummaryView(QuotaAccountView token,
                               QuotaAccountView storage,
                               String planCode,
                               String resetAt,
                               boolean canUseBYOK) {
}
