package com.diewei.application.me;

/**
 * 额度摘要视图（对应契约 {@code QuotaSummaryDto}）。
 *
 * <p>契约里 {@code token} 与 {@code storage} 是<b>两个具名对象</b>而不是数组
 * （{@code api_schemas.py:985}）：客户端「还有多少 token」是高频路径，
 * 让每个前端自己从数组里筛 TOKEN 是把稳定成本转嫁给每一处调用。
 *
 * <p>{@code resetAt} 目前恒为 {@code null}：额度周期重置要等定时任务批（阶段 6 第 8 批）
 * 才有 {@code period_end} 的实际写入，现在编一个日期等于假装功能已实现。
 */
public record QuotaSummaryView(QuotaAccountView token,
                               QuotaAccountView storage,
                               String planCode,
                               String resetAt,
                               boolean canUseBYOK) {
}
