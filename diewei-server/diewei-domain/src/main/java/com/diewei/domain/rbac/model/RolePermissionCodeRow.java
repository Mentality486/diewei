package com.diewei.domain.rbac.model;

import lombok.Getter;
import lombok.Setter;

/**
 * 「角色 → 权限码」的扁平行。
 *
 * <p>由 {@code RolePermissionMapper.listPermissionCodesByRoleIds} 填充，
 * 应用层再按 {@link #roleId} 分组。之所以不直接用 {@code Map<Long, List<String>>}
 * 装查询结果，是因为 MyBatis 对嵌套集合的自动映射依赖 {@code <resultMap>}，
 * 手写扁平行类 + 应用层分组更直白，也避免 Mapper 里出现 {@code Map} 型返回值。
 */
@Getter
@Setter
public class RolePermissionCodeRow {

    /** 角色 id。 */
    private Long roleId;

    /** 权限码，形如 {@code user:read}。 */
    private String code;
}
