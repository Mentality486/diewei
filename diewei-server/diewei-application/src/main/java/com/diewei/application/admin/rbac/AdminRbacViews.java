package com.diewei.application.admin.rbac;

import com.diewei.domain.rbac.entity.Permission;
import com.diewei.domain.rbac.entity.Role;

import java.util.List;

/**
 * RBAC 相关视图（契约 {@code RoleDto} / {@code PermissionDto}，第 9 批）。
 *
 * <p><b>为什么单独一个文件</b>：与 {@code AdminViews} 分开的理由是「改动节奏不同」——
 * 角色与权限的结构是<b>契约里定义死的</b>（权限码只有 21 个、动作只有 5 种），
 * 长期不会加字段；而任务/存储那组视图会随运营需求变化。放在一起时，
 * 每次改 {@code AdminViews} 都要重新审查这个稳定结构，白白增加出事面。
 *
 * <p><b>为什么 {@code RoleView.permissions} 是 {@code List<String>} 而不是对象列表</b>：
 * 契约 {@code RoleDto} 定义的是 {@code permissions: array<string>}。前端拿到角色后
 * 要做的是「勾选框的已选集合」，给对象只会让前端再 map 一次。
 * 完整的权限元数据由 {@code GET /admin/permissions} 一次性提供，
 * 前端自己拼即可——这也是为什么这两个接口要分开设计。
 */
public final class AdminRbacViews {

    private AdminRbacViews() {
    }

    /**
     * 契约 {@code RoleDto}。
     *
     * <p>{@code permissions} 允许为 {@code null} 吗？<b>不允许</b>——
     * 契约里它是可选项，但缺省场景只有一种：「只统计角色数量、不需要权限明细」。
     * 当前只有 {@code GET /admin/roles} 会用到它，而那个接口的说明明确写了
     * 「含每个角色的权限码集合」。所以这里永远给非空列表，
     * 没有权限的角色给空列表而不是 null：前端 {@code v-model} 绑定 null 会直接炸。
     */
    public record RoleView(Long id,
                           String code,
                           String name,
                           String description,
                           Boolean builtin,
                           List<String> permissions) {

        /**
         * 从实体转换。
         *
         * <p>{@code builtin} 用 {@code Boolean.TRUE.equals(...)} 兜 null：DDL 里它是
         * {@code NOT NULL DEFAULT TRUE}，理论上不会有 null，但一旦有（老数据 / 手工插入），
         * 直接拆箱会抛 NPE 把整个列表打挂。这里退化成 {@code false} 而不是 {@code true}，
         * 因为「显示成不可删」比「显示成可删、点了报错」糟糕。
         */
        public static RoleView of(Role role, List<String> permissionCodes) {
            return new RoleView(
                    role.getId(),
                    role.getCode(),
                    role.getName(),
                    role.getDescription(),
                    Boolean.TRUE.equals(role.getBuiltin()),
                    permissionCodes == null ? List.of() : List.copyOf(permissionCodes));
        }
    }

    /**
     * 契约 {@code PermissionDto}。
     *
     * <p>只暴露 {@code code/name/module/action/description} 五项：库表里的
     * {@code id} 刻意不返回——前端从来不需要用权限 id 做任何事
     * （赋权走 role_code + permission_code），多返一个 id 只会诱导有人拿它当外键用，
     * 而那两个 id 是自增的，跨环境不一致。
     */
    public record PermissionView(String code,
                                 String name,
                                 String module,
                                 String action,
                                 String description) {

        public static PermissionView of(Permission permission) {
            return new PermissionView(
                    permission.getCode(),
                    permission.getName(),
                    permission.getModule(),
                    permission.getAction(),
                    permission.getDescription());
        }
    }
}
