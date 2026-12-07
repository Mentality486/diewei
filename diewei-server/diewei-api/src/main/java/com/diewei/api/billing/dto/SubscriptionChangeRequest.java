package com.diewei.api.billing.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 变更订阅（契约 {@code SubscriptionChangeRequest}）。
 *
 * <p><b>为什么 {@code idempotencyKey} 既在 body 又在 Header</b>：契约把
 * {@code idempotencyKey} 列为 body 的可选字段，同时接口说明要求
 * {@code Idempotency-Key} 头必填。两者都收、Header 优先——App 走 Header（与其它写接口一致），
 * 后台脚本或 Postman 调时常常只填 body。缺了两个都没有才拒（{@code 1013}）。
 *
 * <p><b>为什么不在这里校验 {@code planCode} 是否存在</b>：套餐表会被运营改，
 * 校验的唯一正确位置是查库那一刻（{@code SubscriptionService#change}）。
 * 在 DTO 上做白名单会在运营上架新套餐时把接口卡死。
 */
public record SubscriptionChangeRequest(
        @NotBlank(message = "planCode 不能为空")
        @Size(max = 32, message = "planCode 最多 32 字")
        String planCode,

        @NotBlank(message = "billingCycle 不能为空（MONTHLY / YEARLY）")
        @Size(max = 16, message = "billingCycle 最多 16 字")
        String billingCycle,

        @Size(max = 64, message = "idempotencyKey 最多 64 字")
        String idempotencyKey) {
}
