package com.diewei.admin.billing;

import com.diewei.application.admin.billing.AdminBillingViews;
import com.diewei.application.admin.billing.AdminPlanAdminService;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.context.TenantContext;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台「订阅套餐」接口（第 9 批）：列表、新建、局部更新。
 *
 * <p><b>三个端点都不删套餐</b>：套餐被 {@code subscription.plan_code} 以字符串引用，
 * 删除会让历史订阅指向不存在的档位。下架 = 把 {@code status} 改成
 * {@code DISABLED}（落库 {@code ARCHIVED}），已订阅的用户不受影响。
 *
 * <p><b>{@code PATCH} 不是 {@code PUT}</b>：契约的 {@code PlanUpsertRequest}
 * 除 {@code reason} 外全部可选，语义是「只改我给的字段」。用 {@code PUT}
 * 会让「只想改个价格」的请求把未传字段重置成默认值。
 */
@RestController
@RequestMapping("/api/v1/admin/subscription-plans")
@RequiredArgsConstructor
public class AdminPlanAdminController {

    private final AdminPlanAdminService planAdminService;

    /**
     * 套餐列表（契约 {@code GET /admin/subscription-plans}）。
     *
     * <p>{@code status} 可选；不传则连归档档位一起返回，否则运营把档位下架后
     * 就再也看不到它、也改不回来。
     */
    @GetMapping
    @RequirePermission(PermissionCode.SUBSCRIPTION_READ)
    public ApiResponse<AdminBillingViews.PlanListView> list(
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(planAdminService.list(status));
    }

    /**
     * 新建套餐（契约 {@code POST /admin/subscription-plans}）。
     *
     * <p><b>201 而不是 200</b>：契约明确要求，且语义上「创建了一个新资源」。
     * {@code code} 撞唯一索引抛 1006（不是 500）：这是运营能自己修的错误。
     */
    @PostMapping
    @RequirePermission(PermissionCode.SUBSCRIPTION_WRITE)
    public ResponseEntity<ApiResponse<AdminBillingViews.AdminPlanView>> create(
            @RequestBody AdminBillingViews.PlanUpsertRequest request) {
        AdminBillingViews.AdminPlanView view =
                planAdminService.create(request, TenantContext.require().userId());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    /**
     * 局部更新套餐（契约 {@code PATCH /admin/subscription-plans/{id}}）。
     *
     * <p>{@code code} 传入即忽略（契约：创建后不可改），因为改 code 会让所有
     * 引用它的订阅与流水变成孤儿。不存在的 id 抛 1004。
     */
    @PatchMapping("/{id}")
    @RequirePermission(PermissionCode.SUBSCRIPTION_WRITE)
    public ApiResponse<AdminBillingViews.AdminPlanView> patch(
            @PathVariable Long id,
            @RequestBody AdminBillingViews.PlanUpsertRequest request) {
        return ApiResponse.ok(planAdminService.patch(id, request, TenantContext.require().userId()));
    }
}
