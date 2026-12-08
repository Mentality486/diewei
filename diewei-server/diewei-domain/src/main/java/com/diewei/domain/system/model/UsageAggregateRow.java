package com.diewei.domain.system.model;

import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 后台用量的聚合行（{@code GET /api/v1/admin/model-usage?groupBy=DAY|MODEL|USER}）。
 *
 * <p><b>一个类承载四种聚合口径</b>，靠哪个字段有值来区分：
 * <ul>
 *   <li>总计（不带 {@code groupBy}）：{@code key}={@code null}，{@code day}/{@code modelCode}/{@code userId} 全 {@code null}</li>
 *   <li>{@code groupBy=DAY}：{@code key} 是 {@code "2026-12-07"} 形态，{@code day} 同时有值</li>
 *   <li>{@code groupBy=MODEL}：{@code key} 是模型 code</li>
 *   <li>{@code groupBy=USER}：{@code key} 是 userId 的字符串形态</li>
 * </ul>
 *
 * <p><b>为什么要多一个 {@code key}</b>：契约 {@code UsageAggregateDto} 是「一组按维度
 * 聚合并带通用键」的形状，前端不想为三种分组写三套渲染逻辑。让 SQL 直接把
 * 「这一行的分组名」算成一个列返回，比让每个调用方各自拼字符串更不容易写歪
 * （尤其是 {@code userId} 转字符串与日期格式化这两处）。
 *
 * <p><b>{@code estimatedCost} 而不是 {@code cost}</b>：这个数是按
 * {@code model_definition} 的<b>当前</b>挂牌单价现算的，不是实际扣费。
 * {@code model_usage.amount} 全仓恒为 0（真实扣费落在 {@code quota_transaction}），
 * 所以后台报表只能是「按当前价估算的成本」，字段名里保留 {@code estimated}
 * 是为了避免有人把它当营收数字读。
 *
 * <p>{@code currency} 全部来自 {@code model_definition.currency}（默认 CNY）：
 * 平台目前只有一个币种，但仍然把它返出来，因为将来若引入按供应商分币种结算，
 * 聚合结果必须能按币种分开，否则把人民币和美元加在一起是错的。
 */
@Getter
@Setter
public class UsageAggregateRow {

    /** 分组键；总计口径下为 {@code null}。 */
    private String key;

    /** 仅 {@code groupBy=DAY} 时有值（UTC 日期）。 */
    private LocalDate day;

    /** 仅 {@code groupBy=MODEL} 时有值。 */
    private String modelCode;

    /** 模型展示名，便于前端直接渲染，免去二次查目录。 */
    private String modelName;

    /** 仅 {@code groupBy=USER} 时有值。 */
    private Long userId;

    private Long requestCount;

    private Long promptTokens;

    private Long completionTokens;

    private Long totalTokens;

    /** 非 {@code SUCCESS} 的调用数（含 FAILED 与 CANCELLED）。 */
    private Long failureCount;

    private BigDecimal estimatedCost;

    private String currency;
}
