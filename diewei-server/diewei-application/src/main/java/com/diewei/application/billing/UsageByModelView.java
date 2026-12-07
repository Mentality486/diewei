package com.diewei.application.billing;

import java.math.BigDecimal;
import java.util.List;

/**
 * 按模型的用量视图（契约 {@code UsageByModelDto} / {@code UsageByModelList}）。
 *
 * <p><b>{@code modelName} 可能是「已下线模型」</b>：{@code model_usage.model_id}
 * 指向的模型被删或停用后，聚合仍要能显示历史用量，否则用户会发现「上个月明明
 * 用过，这个月按模型看的列表里少了三百次调用」。
 *
 * <p><b>{@code estimatedCost} 同样是估算</b>，口径见 {@link UsageSummaryView}。
 */
public record UsageByModelView(
        String modelCode,
        String modelName,
        long requestCount,
        long totalTokens,
        BigDecimal estimatedCost
) {

    /** 按模型用量列表（契约 {@code UsageByModelList}）。 */
    public record UsageByModelListView(List<UsageByModelView> items) {
    }
}
