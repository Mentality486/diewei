package com.diewei.domain.rbac.model;

import lombok.Getter;
import lombok.Setter;

/**
 * 「管理员 → 角色码」的扁平行。
 *
 * <p>由 {@code UserRoleMapper.listRoleCodesByUserIds} 填充，应用层再按
 * {@link #userId} 分组。用扁平行而不用 {@code Map}，是为了让返回值保持具名类型，
 * 便于阅读与静态检查。
 */
@Getter
@Setter
public class UserRoleCodeRow {

    /** 管理员 id。 */
    private Long userId;

    /** 角色码，形如 {@code SUPER_ADMIN}。 */
    private String code;
}
