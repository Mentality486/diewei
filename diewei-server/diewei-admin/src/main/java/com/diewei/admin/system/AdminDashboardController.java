package com.diewei.admin.system;

import com.diewei.application.admin.system.AdminDashboardService;
import com.diewei.application.admin.system.AdminSystemViews;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台「数据总览」与「健康检查」接口（第 9 批）。
 *
 * <p>controller 只做「请求 → 应用层 → 统一响应」，不含业务判断。
 *
 * <p><b>两个端点的权限码不同，这不是笔误</b>：总览是运营看板
 * （{@code dashboard:read}），健康检查暴露的是「数据库/缓存/对象存储/模型网关
 * 通不通」这类基础设施事实（{@code system:read}）。把它们合成一个权限会让
 * 「只想看用户数」的运营账号顺便拿到基础设施拓扑与故障细节。
 */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminDashboardController {

    private final AdminDashboardService dashboardService;

    /**
     * 数据总览（{@code GET /admin/dashboard/overview}）。
     *
     * <p>八个数字全部真查库，没有一条是常量或估算：后台首屏如果显示假数字，
     * 那么「打开后台确认一下」这个动作就失去了意义。
     */
    @GetMapping("/dashboard/overview")
    @RequirePermission(PermissionCode.DASHBOARD_READ)
    public ApiResponse<AdminSystemViews.DashboardOverviewView> overview() {
        return ApiResponse.ok(dashboardService.overview());
    }

    /**
     * 健康检查（{@code GET /admin/dashboard/health}）。
     *
     * <p>四个组件每个都真探一次：任一失败即该组件 DOWN、整体 DEGRADED；
     * 四个全失败才整体 DOWN。探活有超时上限（模型网关在虚拟线程里跑，
     * 5 秒拿不到结果就判定 DOWN），不会因为一个上游卡住把整个后台请求也卡住。
     */
    @GetMapping("/dashboard/health")
    @RequirePermission(PermissionCode.SYSTEM_READ)
    public ApiResponse<AdminSystemViews.HealthView> health() {
        return ApiResponse.ok(dashboardService.health());
    }
}
