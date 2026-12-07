package com.diewei.application.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 用量视图（契约 {@code UsageSummaryDto} / {@code UsageByModelList}）。
 *
 * <p><b>只给计量，不给内容</b>：这两个接口回答「这个月用了多少 token、花了多少钱」，
 * 不回答「聊了什么」。契约里 {@code GET /usage/*} 的说明明确要求「不返回消息内容」，
 * 这里连标题、摘要都不带，免得将来有人觉得「顺手加个会话标题更好用」——
 * 那会把用量页变成第二条读正文的路（AGENTS §9.3）。
 *
 * <p><b>{@code estimatedCost} 是「估算」而不是「账单」</b>：{@code model_usage.amount}
 * 至今恒为 0（第 5 批起就留的占位），所以成本是按 {@code model_definition} 的
 * 每千 token 单价现算的（{@link com.diewei.domain.system.mapper.ModelUsageMapper}）。
 * 它不包含套餐折扣、赠额抵扣与缓存命中折扣，字段名保留 {@code estimated}
 * 就是为了不让人拿它对账。
 */
public record UsageSummaryView(
        LocalDate from,
        LocalDate to,
        long requestCount,
        long promptTokens,
        long completionTokens,
        long totalTokens,
        BigDecimal estimatedCost,
        String currency,
        BigDecimal failureRate
) {
}

