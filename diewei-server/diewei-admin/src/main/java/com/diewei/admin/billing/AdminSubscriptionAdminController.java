package com.diewei.admin.billing;

import com.diewei.application.admin.billing.AdminBillingViews;
import com.diewei.application.admin.billing.AdminSubscriptionAdminService;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.OffsetPage;
import com.diewei.common.api.PageQuery;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台「订阅」查询接口（第 9 批）：全量订阅、即将到期。
 *
 * <p><b>只读</b>：后台替用户改套餐/延期/退款都会真实改变计费状态与支付对账，
 * 契约里没有对应端点。运营需要这类操作时走工单，由人工在库里处理并写审计。
 *
 * <p>两个端点共用 {@code subscription:read}，所以放同一个控制器；
 * 幂等性天然成立（只读），不需要幂等键。
 */
@RestController
@RequestMapping("/api/v1/admin/subscriptions")
@RequiredArgsConstructor
public class AdminSubscriptionAdminController {

    private final AdminSubscriptionAdminService subscriptionAdminService;

    /**
     * 订阅列表（契约 {@code GET /admin/subscriptions}）。
     *
     * <p>契约描述提到「按套餐/状态/到期时间筛选」，但只有 {@code planCode} 与
     * {@code status} 两个查询参数——到期时间筛选由 {@code /expiring} 承担，
     * 不在这里再开一个重复的日期区间参数。
     */
    @GetMapping
    @RequirePermission(PermissionCode.SUBSCRIPTION_READ)
    public ApiResponse<OffsetPage<AdminBillingViews.AdminSubscriptionView>> list(
            @RequestParam(required = false) String planCode,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(subscriptionAdminService.list(planCode, status, PageQuery.of(page, size)));
    }

    /**
     * 即将到期订阅（契约 {@code GET /admin/subscriptions/expiring}）。
     *
     * <p>{@code days} 缺省 7；非正数或超过 366 抛 1001 而不是静默用默认值——
     * 否则运营会以为看到的是自己填的窗口。
     *
     * <p><b>路径顺序</b>：本方法与 {@code /{id}} 不共存，所以不存在
     * {@code expiring} 被当成 id 匹配的风险。
     */
    @GetMapping("/expiring")
    @RequirePermission(PermissionCode.SUBSCRIPTION_READ)
    public ApiResponse<OffsetPage<AdminBillingViews.AdminSubscriptionView>> expiring(
            @RequestParam(required = false) Integer days,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(subscriptionAdminService.listExpiring(days, PageQuery.of(page, size)));
    }
}
