package com.diewei.application.me;

import java.time.Instant;

/**
 * 订阅视图（对应契约 {@code SubscriptionDto}）。
 *
 * <p>只暴露契约里写明的字段；{@code paymentChannel}/{@code externalOrderId} 是支付回调的对账依据，
 * 不属于客户端需要知道的信息。
 */
public record SubscriptionView(Long id,
                               String planCode,
                               String planName,
                               String status,
                               String billingCycle,
                               Instant currentPeriodStart,
                               Instant currentPeriodEnd,
                               boolean autoRenew,
                               Instant cancelledAt) {
}
