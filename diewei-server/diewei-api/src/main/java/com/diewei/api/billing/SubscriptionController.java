package com.diewei.api.billing;

import com.diewei.api.billing.dto.SubscriptionChangeRequest;
import com.diewei.api.common.Identity;
import com.diewei.application.billing.SubscriptionService;
import com.diewei.application.billing.SubscriptionView;
import com.diewei.common.api.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 订阅（契约 §subscription）：查看、变更、取消续费。
 *
 * <p><b>{@code GET /subscription} 没有订阅时返回 {@code data: null}</b>，不抛 1705。
 * 契约在 errors 里列了 1705，那是留给「按 id 查某个明确不存在的订阅」的语义；
 * 而「我的订阅」在「我还没买」时的正确答案是空，不是错误——App 的「我的」页
 * 会无条件拉一次，报错会让每个新用户首屏就弹一个红框。
 *
 * <p><b>变更订阅的两个 PENDING_CONFIRM 事实</b>（已写进 D-126 与 TODO）：
 * ① 支付通道未接入，目标为付费套餐时接口返回 1706 并记录意向，不伪造成功；
 * ② 降级到 FREE 只关自动续费（周期末生效），不立刻收回权益——
 *    用户已付的这一个周期应当用完。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class SubscriptionController {

    private final SubscriptionService subscriptionService;

    /** 我的订阅（契约 {@code GET /subscription}）。 */
    @GetMapping("/subscription")
    public ApiResponse<SubscriptionView> subscription() {
        return ApiResponse.ok(subscriptionService.subscription(Identity.tenantId(), Identity.userId()));
    }

    /**
     * 变更订阅（契约 {@code POST /subscription/change}）。
     *
     * <p>{@code Idempotency-Key} 头与 body 的 {@code idempotencyKey} 都收，头优先。
     * 契约把这一条标成「必填」——变更会真实改变计费状态，重复提交不得产生两笔。
     */
    @PostMapping("/subscription/change")
    public ApiResponse<SubscriptionView> change(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody SubscriptionChangeRequest request) {
        return ApiResponse.ok(subscriptionService.change(
                Identity.tenantId(), Identity.userId(),
                request.planCode(), request.billingCycle(),
                idempotencyKey, request.idempotencyKey()));
    }

    /**
     * 取消自动续费（契约 {@code POST /subscription/cancel}）。
     *
     * <p>幂等：已经关掉续费时返回当前状态而不是报错（契约原文「重复取消返回当前状态」）。
     */
    @PostMapping("/subscription/cancel")
    public ApiResponse<SubscriptionView> cancel() {
        return ApiResponse.ok(subscriptionService.cancel(Identity.tenantId(), Identity.userId()));
    }
}
