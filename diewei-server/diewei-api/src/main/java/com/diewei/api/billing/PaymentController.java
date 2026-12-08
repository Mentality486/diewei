package com.diewei.api.billing;

import com.diewei.api.billing.dto.PaymentCreateRequest;
import com.diewei.api.common.Identity;
import com.diewei.application.billing.PaymentOrderService;
import com.diewei.application.billing.PaymentViews;
import com.diewei.common.api.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 支付订单（契约 §subscription/orders）：下单、我的订单、查单。
 *
 * <p>回调不在这里——它在 {@link PaymentNotifyController}，因为那是 {@code auth=NONE}
 * 的公开端点，需要在 {@code PUBLIC_PATHS} 白名单里，与本控制器的「必须登录」语义不同。
 *
 * <p><b>为什么下单必须带 {@code Idempotency-Key}</b>：下单会向上游创建真实交易单，
 * 用户重复点击 / 网络重试不应产生两笔。幂等键与 {@code (tenant_id,user_id)} 组成唯一索引。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentOrderService paymentOrderService;

    /** 创建支付订单（契约 {@code POST /subscription/orders}）。 */
    @PostMapping("/subscription/orders")
    public ApiResponse<PaymentViews.PaymentOrderView> create(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody PaymentCreateRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(paymentOrderService.create(
                Identity.tenantId(), Identity.userId(),
                request.planCode(), request.billingCycle(), request.channel(),
                idempotencyKey, clientIp(httpRequest)));
    }

    /** 我的支付订单（契约 {@code GET /subscription/orders}）。 */
    @GetMapping("/subscription/orders")
    public ApiResponse<PaymentViews.PaymentOrderList> list(
            @RequestParam(value = "limit", required = false, defaultValue = "20") int limit,
            @RequestParam(value = "offset", required = false, defaultValue = "0") int offset) {
        return ApiResponse.ok(paymentOrderService.listMine(
                Identity.tenantId(), Identity.userId(), limit, offset));
    }

    /** 查单（契约 {@code GET /subscription/orders/{orderNo}}）。 */
    @GetMapping("/subscription/orders/{orderNo}")
    public ApiResponse<PaymentViews.PaymentOrderView> get(@PathVariable String orderNo) {
        return ApiResponse.ok(paymentOrderService.getMine(
                Identity.tenantId(), Identity.userId(), orderNo));
    }

    /** 取客户端 IP（优先 X-Forwarded-For 首段）。 */
    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        return request.getRemoteAddr();
    }
}
