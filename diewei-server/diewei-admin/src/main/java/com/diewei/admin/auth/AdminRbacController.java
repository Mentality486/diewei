package com.diewei.admin.auth;

import com.diewei.application.admin.rbac.AdminRbacViews;
import com.diewei.application.admin.rbac.AdminRoleService;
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
 * 角色与权限码目录（契约 §A-101，{@code /api/v1/admin/roles} 与 {@code /api/v1/admin/permissions}）。
 *
 * <p><b>为什么只读</b>：角色与权限码由 V6 种子数据定义，是平台的静态目录，
 * 与代码里的 {@code PermissionCode} 常量一一对应。允许后台新增权限码等于允许
 * 「给一个还没有任何接口实现的权限」——那种数据没有任何意义，只会让审计看不懂。
 * 真正可变的是「谁拥有哪些角色」，那是 {@code /admin/admins} 的职责。
 *
 * <p><b>为什么本类只依赖 {@code AdminRoleService} 却同时有写权限的概念</b>：
 * 前端要靠这两个接口渲染「分配角色」对话框（勾选项来自这里），所以它们只需要
 * {@code admin:read}；用它们的人不需要 {@code admin:write} 就能看到目录。
 */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminRbacController {

    private final AdminRoleService adminRoleService;

    /** 角色列表（含每个角色挂的权限码，供前端展示「这个角色能做什么」）。 */
    @GetMapping("/roles")
    @RequirePermission(PermissionCode.ADMIN_READ)
    public ApiResponse<OffsetPage<AdminRbacViews.RoleView>> roles(
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(adminRoleService.listRoles(PageQuery.of(page, size)));
    }

    /** 权限码目录（前端用它把 {@code admin:read} 渲染成「管理员查看」）。 */
    @GetMapping("/permissions")
    @RequirePermission(PermissionCode.ADMIN_READ)
    public ApiResponse<OffsetPage<AdminRbacViews.PermissionView>> permissions(
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(adminRoleService.listPermissions(PageQuery.of(page, size)));
    }
}
