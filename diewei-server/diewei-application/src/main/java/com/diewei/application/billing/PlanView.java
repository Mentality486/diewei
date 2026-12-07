package com.diewei.application.billing;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 套餐对外视图（契约 {@code PlanDto} / {@code PlanList}）。
 *
 * <p><b>{@code tier} 在库里是 int、契约里要 string</b>：契约把它定义成
 * {@code tier: string}（前端按字符串展示、将来可能改成 {@code "PRO_PLUS"}），
 * 于是这里统一 {@link String#valueOf}。不要反过来把库列改成 varchar——
 * 排序、区间判断都要它是有序的整数。
 *
 * <p><b>{@code features} 直接给对象</b>：库里是 JSONB（实体用 String 承载），
 * 解析成 {@link Map} 后前端不必再 {@code JSON.parse}。解析失败给空 Map 而不是
 * 抛异常——套餐的附加能力是展示性信息，一条坏 JSON 不该让整个套餐页 500。
 *
 * <p><b>{@code priceYearly} 可空</b>：契约允许 null（只支持月付的档位）。
 */
public record PlanView(
        String code,
        String name,
        String tier,
        BigDecimal priceMonthly,
        BigDecimal priceYearly,
        String currency,
        long monthlyTokenQuota,
        long storageQuotaBytes,
        int knowledgeDocLimit,
        int agentLimit,
        Map<String, Object> features
) {

    /** 套餐列表（契约 {@code PlanList}）。 */
    public record PlanListView(List<PlanView> items) {
    }
}
