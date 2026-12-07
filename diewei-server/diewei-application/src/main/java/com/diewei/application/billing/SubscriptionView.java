package com.diewei.application.billing;

import java.time.Instant;
import java.util.Map;

/**
 * 订阅视图（契约 {@code SubscriptionDto}）。
 *
 * <p>只暴露契约里写明的字段；{@code paymentChannel}/{@code externalOrderId} 是支付回调的对账依据，
 * 不属于客户端需要知道的信息。
 *
 * <p><b>{@code entitlements} 是第 8 批补的</b>：契约把它定义成「生效权益」对象，
 * 客户端拿它决定要不要显示「导出」「优先队列」这些入口。数据源是套餐的 {@code features}
 * （JSONB），而不是 {@code entitlement} 表——后者是「单独授予」用的（促销、补偿），
 * 至今 0 行；从套餐派生才是所有用户的真实情况。
 */
public record SubscriptionView(Long id,
                               String planCode,
                               String planName,
                               String status,
                               String billingCycle,
                               Instant currentPeriodStart,
                               Instant currentPeriodEnd,
                               boolean autoRenew,
                               Instant cancelledAt,
                               Map<String, Object> entitlements) {
}
