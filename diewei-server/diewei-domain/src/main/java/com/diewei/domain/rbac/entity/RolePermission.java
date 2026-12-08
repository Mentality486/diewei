package com.diewei.domain.rbac.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 角色-权限关联（{@code role_permission}，V1__extensions_and_identity.sql:297）。
 *
 * <p><b>为什么单独建实体而不用 {@code BaseMapper} 的批量删改</b>：这张表有软删列
 * {@code deleted_at}，而 {@code ux_role_permission} 的唯一性只对未删行生效。
 * 「把某个角色的权限换一批」因此不能简单 delete + insert：删了不落 {@code deleted_at}
 * 会撞唯一索引，落了又会话历史数据。实际做法是按差集处理——见
 * {@link com.diewei.domain.rbac.mapper.RolePermissionMapper} 的方法说明。
 *
 * <p><b>两张外键都是 {@code ON DELETE CASCADE}</b>（role 与 permission）：硬删角色或权限
 * 时关联行自动消失，这是对的——关联行本身没有独立语义绝对值。
 */
@Getter
@Setter
@TableName("role_permission")
public class RolePermission {

    @TableId
    private Long id;

    private Long roleId;

    private Long permissionId;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
