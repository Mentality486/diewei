package com.diewei.application.billing;

import com.diewei.domain.billing.entity.PaymentOrder;
import com.diewei.domain.billing.model.PaymentOrderAdminRow;

import java.time.Instant;
import java.util.List;

/**
 * 支付订单视图（application 层出参，Entity 不出 controller）。
 */
public final class PaymentViews {

    private PaymentViews() {
    }

    /** 用户侧订单视图（契约 {@code PaymentOrderDto}）。 */
    public record PaymentOrderView(
            String orderNo,
            String channel,
            String status,
            long amountCents,
            String currency,
            String planCode,
            String billingCycle,
            String subject,
            String payPayload,
            Instant expiresAt,
            Instant createdAt,
            Instant paidAt
    ) {
        public static PaymentOrderView of(PaymentOrder o) {
            return new PaymentOrderView(
                    o.getOrderNo(), o.getChannel(), o.getStatus(),
                    o.getAmountCents() == null ? 0L : o.getAmountCents(),
                    o.getCurrency(), o.getPlanCode(), o.getBillingCycle(), o.getSubject(),
                    o.getPayPayload(), o.getExpiresAt(), o.getCreatedAt(), o.getPaidAt());
        }
    }

    /** 用户订单分页。 */
    public record PaymentOrderList(List<PaymentOrderView> items, long total) {
    }

    /** 后台订单视图（契约 {@code AdminPaymentOrderDto}）。 */
    public record AdminPaymentOrderDto(
            String orderNo,
            String channel,
            String status,
            long amountCents,
            String currency,
            String planCode,
            String billingCycle,
            Long userId,
            String username,
            String externalTradeNo,
            String failReason,
            Instant createdAt,
            Instant paidAt
    ) {
        public static AdminPaymentOrderDto of(PaymentOrderAdminRow r) {
            return new AdminPaymentOrderDto(
                    r.getOrderNo(), r.getChannel(), r.getStatus(),
                    r.getAmountCents() == null ? 0L : r.getAmountCents(),
                    r.getCurrency(), r.getPlanCode(), r.getBillingCycle(),
                    r.getUserId(), r.getUsername(), r.getExternalTradeNo(), r.getFailReason(),
                    r.getCreatedAt(), r.getPaidAt());
        }
    }

    /** 后台订单分页。 */
    public record AdminPaymentOrderList(List<AdminPaymentOrderDto> items, long total) {
    }
}
