package com.diewei.domain.system.model;

import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/**
 * 某用户某时间窗的用量合计（{@code GET /usage/summary} 的投影）。
 *
 * <p><b>为什么用类型化行而不是 {@code Map<String,Object>}</b>：Map 的键随 JDBC 驱动与
 * MyBatis 的列名折叠策略变化（{@code AS promptTokens} 不带引号会被 PG 折成小写，
 * 取键时就变成 {@code prompttokens}），一旦上游改了别名，编译期毫无提示、
 * 只会在运行期变成 {@code null}。类型化行把这些错误提前到编译期。
 *
 * <p>{@code cost} 是按 {@code model_definition} 的 per-1K 单价现场算的估算值，
 * 不是账单：{@code model_usage.amount} 至今恒为 0（本批只记用量不记钱），
 * 所以这里明确叫 {@code estimatedCost}，契约里也是这个名字。
 */
@Getter
@Setter
public class UsageSummaryRow {

    private Long calls;

    /** {@code status='SUCCESS'} 的调用数，用来算失败率。 */
    private Long successCalls;

    private Long promptTokens;

    private Long completionTokens;

    private Long totalTokens;

    /** 估算成本（CNY）：{@code prompt/1000*input_price + completion/1000*output_price}。 */
    private BigDecimal cost;
}
