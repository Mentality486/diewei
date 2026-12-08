package com.diewei.admin.billing;

import com.diewei.application.admin.billing.AdminBillingViews;
import com.diewei.application.admin.billing.AdminUsageService;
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
 * 后台「用量统计」接口（第 9 批）。
 *
 * <p><b>权限码是 {@code model:read} 而不是 {@code quota:read}</b>（契约规定）：
 * 用量聚合看的是「模型被用了多少」，成本是从 {@code model_usage} 与
 * {@code model_definition} 的价格现算出来的<b>参考值</b>，
 * 与额度账户上的真实扣减是两条线。给运营「看用量」的权限不应该顺带
 * 给他「改额度」的能力。
 */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminUsageController {

    private final AdminUsageService usageService;

    /**
     * 用量聚合（契约 {@code GET /admin/model-usage}）。
     *
     * <p>{@code groupBy} 为空时返回一行总计；{@code DAY}/{@code MODEL}/{@code USER}
     * 分别按日、按模型、按用户分组。三个维度不合并成一个 {@code groupBy} 参数多值，
     * 因为它们的行数规模差一个数量级（天数几百、模型几十、用户数万），
     * 同一个 {@code size} 上限对三者意义不同。
     *
     * <p>时间范围必须给（缺省 30 天）：{@code model_usage} 是按月分区的表，
     * 不带 {@code created_at} 条件就会扫全部分区。
     */
    @GetMapping("/model-usage")
    @RequirePermission(PermissionCode.MODEL_READ)
    public ApiResponse<OffsetPage<AdminBillingViews.AdminUsageAggregateView>> modelUsage(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String modelCode,
            @RequestParam(required = false) String groupBy,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(usageService.aggregate(
                from, to, modelCode, groupBy, PageQuery.of(page, size)));
    }
}
