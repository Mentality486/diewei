package com.diewei.admin.system;

import com.diewei.application.admin.system.AdminConfigService;
import com.diewei.application.admin.system.AdminSystemViews;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.context.TenantContext;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * 后台「系统配置」接口（第 9 批）。
 *
 * <p>三个端点：列表（按组筛选）、批量更新、变更历史。
 *
 * <p><b>管理员 id 只从 {@code TenantContext} 取</b>：管理员身份没有租户，
 * 所以这里只取 {@code userId} 用于审计，绝不调 {@code TenantContext.tenantId()}
 * ——那一列对管理员会抛 403。
 *
 * <p><b>本控制器不新增配置键</b>：{@code PUT} 只能改迁移里已有的项。
 * 让后台凭空插键会让「哪些键有效」失去唯一定义，而改错键名不会有任何报错。
 */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminConfigController {

    private final AdminConfigService configService;

    /**
     * 配置列表（{@code GET /admin/system-config}）。
     *
     * <p>{@code groupName} 为空返回全部组；{@code is_secret=TRUE} 的项值返回 {@code ***}。
     * 不分页：配置项总量是几十条量级，前端本地筛选比翻页更顺手。
     */
    @GetMapping("/system-config")
    @RequirePermission(PermissionCode.CONFIG_READ)
    public ApiResponse<AdminSystemViews.ConfigList> list(
            @RequestParam(required = false) String groupName) {
        return ApiResponse.ok(configService.list(groupName));
    }

    /**
     * 批量更新配置（{@code PUT /admin/system-config}）。
     *
     * <p>整批要么全成、要么全不成：任何一项不可编辑（2008）或类型不符（2009）
     * 都在写库之前抛出，不会出现「前三条改了、第四条失败」的半套状态。
     * 每条真的发生变化的项都会写一行 {@code system_config_history}。
     *
     * <p>返回更新后的全量列表，前端不必再发一次 GET。
     */
    @PutMapping("/system-config")
    @RequirePermission(PermissionCode.CONFIG_WRITE)
    public ApiResponse<AdminSystemViews.ConfigList> update(
            @RequestBody(required = false) AdminSystemViews.ConfigUpdateCommand command) {
        if (command == null) {
            // 空请求体是调用方的问题，交给统一的业务错误码报 1001；
            // 不在这里放行成 NullPointerException（那会变成 500，前端看不出是自己少传了东西）。
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        return ApiResponse.ok(configService.update(command.items(), command.reason(),
                TenantContext.require().userId()));
    }

    /**
     * 配置变更历史（{@code GET /admin/system-config/history}）。
     *
     * <p>历史表是 append-only（库上有触发器禁止 UPDATE/DELETE），它存在的唯一目的
     * 就是「谁在什么时候把哪个配置从什么改成了什么」。敏感键的旧值与新值
     * 在下发时遮成 {@code ***}，与配置列表口径一致——否则历史页就是读密钥的后门。
     */
    @GetMapping("/system-config/history")
    @RequirePermission(PermissionCode.CONFIG_READ)
    public ApiResponse<AdminSystemViews.ConfigHistoryList> history(
            @RequestParam(required = false) String configKey,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(configService.history(configKey, from, to, page, size));
    }
}
