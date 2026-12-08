package com.diewei.application.admin.rbac;

import com.diewei.common.api.OffsetPage;
import com.diewei.common.api.PageQuery;
import com.diewei.domain.rbac.entity.Permission;
import com.diewei.domain.rbac.entity.Role;
import com.diewei.domain.rbac.mapper.PermissionMapper;
import com.diewei.domain.rbac.mapper.RoleMapper;
import com.diewei.domain.rbac.mapper.RolePermissionMapper;
import com.diewei.domain.rbac.model.RolePermissionCodeRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 角色与权限目录（第 9 批，{@code GET /admin/roles} 与 {@code GET /admin/permissions}）。
 *
 * <p><b>为什么角色列表也走「服务端分页」却仍然一次性查全量：</b>
 * 契约把这两个接口都定义成 offset 分页（{@code page}/{@code size}），前端表格组件
 * 按同一套参数发请求即可。但角色表是平台级配置，行数等于「内置 6 个 + 少量自定义」，
 * 永远在几十行以内；为它加 {@code LIMIT/OFFSET} 只会带来一个问题：
 * 「第 2 页该显示什么」取决于「谁在第 1 页之后删了一个角色」，翻页会丢行。
 * 所以这里查全量、在内存里切页，{@code total} 是全量行数。
 * 这不是偷懒——真正的分页代价（COUNT 全表 + OFFSET 深翻）在这里都不存在，
 * 而正确性（翻页不抖动）反而更好。行数破千时再改成 SQL 分页。
 *
 * <p><b>为什么权限码要批量查而不是每个角色查一次：</b>6 个角色 = 6 条 join；
 * {@code listPermissionCodesByRoleIds} 是一条带 {@code role_id IN (...)} 的查询，
 * 回来在内存里按 {@code role_id} 分组。后台首页会同时请求角色列表与权限目录，
 * 这类「一次请求里 N+1」是最容易在压测里才暴露的。
 *
 * <p><b>为什么这里没有任何写方法：</b>本批的 51 个端点里没有「新建/修改角色」——
 * 角色与权限码是配置项，靠迁移种子维护（改角色权限 = 改 {@code role_permission} 的种子，
 * 走版本控制）。开放运行时改角色等于让「谁能干什么」脱离代码审查，
 * 与本项目的权限模型冲突。管理员身上「挂哪些角色」才是可运行时改的，那在
 * {@code AdminAccountService}（分片 AUTH）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminRoleService {

    private final RoleMapper roleMapper;

    private final PermissionMapper permissionMapper;

    private final RolePermissionMapper rolePermissionMapper;

    /**
     * 角色分页列表，每个角色带自己的权限码集合（契约 {@code RoleDto}）。
     *
     * <p>切页发生在「权限码已经拼好之后」：先把每个角色的权限集算全，
     * 再按页取切片。若反过来（先切角色、再只查这一页的权限），
     * 逻辑上更省，但会在角色数少于 {@code size} 时多一次无用的空集合查询——
     * 而 6 行的表上这点差别没有意义，代码少一层分支更重要。
     */
    public OffsetPage<AdminRbacViews.RoleView> listRoles(PageQuery page) {
        List<Role> roles = roleMapper.listAll();
        if (roles.isEmpty()) {
            return OffsetPage.empty(page.page(), page.size());
        }

        Map<Long, List<String>> permissionsByRole = permissionsOfRoles(roles);
        List<AdminRbacViews.RoleView> views = new ArrayList<>(roles.size());
        for (Role role : roles) {
            views.add(AdminRbacViews.RoleView.of(
                    role, permissionsByRole.getOrDefault(role.getId(), List.of())));
        }

        int from = (int) Math.min(page.offset(), views.size());
        int to = Math.min(from + page.size(), views.size());
        return OffsetPage.of(views.subList(from, to), views.size(), page.page(), page.size());
    }

    /**
     * 权限目录（契约 {@code PermissionDto}），按模块 + 动作排序。
     *
     * <p>同样查全量再切页：权限码是编译期常量（21 个），
     * 行数由代码决定而不是由运营决定，不存在增长风险。
     */
    public OffsetPage<AdminRbacViews.PermissionView> listPermissions(PageQuery page) {
        List<Permission> permissions = permissionMapper.listAll();
        if (permissions.isEmpty()) {
            return OffsetPage.empty(page.page(), page.size());
        }
        List<AdminRbacViews.PermissionView> views = new ArrayList<>(permissions.size());
        for (Permission permission : permissions) {
            views.add(AdminRbacViews.PermissionView.of(permission));
        }
        int from = (int) Math.min(page.offset(), views.size());
        int to = Math.min(from + page.size(), views.size());
        return OffsetPage.of(views.subList(from, to), views.size(), page.page(), page.size());
    }

    /**
     * 批量取「角色 → 权限码列表」。
     *
     * <p>一次查询 + 内存分组，避免 N+1。
     *
     * <p>分组用 {@link HashMap} 作外层（取用总是按 roleId 查，外层顺序无关），
     * 内层用 {@link ArrayList} 保序追加：{@code listPermissionCodesByRoleIds} 的 SQL
     * 带 {@code ORDER BY rp.role_id, p.code}，按插入顺序累积即保证每个角色内部的
     * 权限码是升序的——省掉每个角色各一次 {@code sort}。
     */
    private Map<Long, List<String>> permissionsOfRoles(List<Role> roles) {
        List<Long> roleIds = new ArrayList<>(roles.size());
        for (Role role : roles) {
            roleIds.add(role.getId());
        }
        List<RolePermissionCodeRow> rows = rolePermissionMapper.listPermissionCodesByRoleIds(roleIds);
        Map<Long, List<String>> grouped = new HashMap<>();
        for (RolePermissionCodeRow row : rows) {
            grouped.computeIfAbsent(row.getRoleId(), k -> new ArrayList<>()).add(row.getCode());
        }
        return grouped;
    }
}
