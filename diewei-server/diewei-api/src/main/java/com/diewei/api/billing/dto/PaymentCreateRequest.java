package com.diewei.api.billing.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 创建支付订单请求（契约 {@code PaymentCreateRequest}）。
 *
 * <p>不含金额：金额由服务端按套餐价计算，客户端传入一律忽略——这是防止
 * 「1 分钱买 PRO」的最低要求。
 */
public record PaymentCreateRequest(
        @NotBlank(message = "套餐 code 不能为空") String planCode,
        @NotBlank(message = "计费周期不能为空") String billingCycle,
        @NotBlank(message = "支付渠道不能为空") String channel
) {
}
