package com.diewei.domain.system.model;

import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/**
 * 某用户某时间窗按模型聚合的一行（{@code GET /usage/by-model} 的投影）。
 *
 * <p>{@code modelCode} 兜底成 {@code "unknown"}、{@code modelName} 兜底成
 * 「已下线模型」：模型被下架后 {@code model_definition} 行可能已被软删，
 * {@code LEFT JOIN} 取不到名字，但历史用量必须照旧显示——
 * 让用户看到「这个月用了 12 万 token」却因为模型下架而整块消失，比显示得难看糟糕得多。
 */
@Getter
@Setter
public class UsageByModelRow {

    private String modelCode;

    private String modelName;

    private Long calls;

    private Long totalTokens;

    private BigDecimal cost;
}
