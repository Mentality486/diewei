package com.diewei.admin.billing;

import com.diewei.application.billing.PaymentOrderService;
import com.diewei.application.billing.PaymentViews;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台支付订单（契约 {@code GET /api/v1/admin/payments/orders}）。
 *
 * <p>只读：支付订单是资金凭证，后台不允许改状态/金额，只能查询与排障。
 * 权限复用 {@code subscription:read}——支付订单与订阅是同一业务域，不新增权限码，
 * 避免动 68 行 {@code role_permission} 种子。
 */
@RestController
@RequestMapping("/api/v1/admin/payments/orders")
@RequiredArgsConstructor
public class AdminPaymentController {

    private final PaymentOrderService paymentOrderService;

    /** 订单列表（可按渠道 / 状态 / 单号过滤）。 */
    @GetMapping
    @RequirePermission(PermissionCode.SUBSCRIPTION_READ)
    public ApiResponse<PaymentViews.AdminPaymentOrderList> list(
            @RequestParam(value = "channel", required = false) String channel,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "orderNo", required = false) String orderNo,
            @RequestParam(value = "limit", required = false, defaultValue = "20") int limit,
            @RequestParam(value = "offset", required = false, defaultValue = "0") int offset) {
        return ApiResponse.ok(paymentOrderService.adminList(channel, status, orderNo, limit, offset));
    }

    /** 订单详情。 */
    @GetMapping("/{orderNo}")
    @RequirePermission(PermissionCode.SUBSCRIPTION_READ)
    public ApiResponse<PaymentViews.PaymentOrderView> get(@PathVariable String orderNo) {
        return ApiResponse.ok(paymentOrderService.adminGet(orderNo));
    }
}
