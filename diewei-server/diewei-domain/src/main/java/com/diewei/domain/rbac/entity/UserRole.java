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
 * 用户-角色关联（{@code user_role}，V1__extensions_and_identity.sql:314）。
 *
 * <p><b>{@code tenant_id} 对管理员恒为 {@code NULL}</b>：管理员是平台员工，没有租户。
 * 这个列之所以存在，是给「V1.1 租户内自定义角色」留的位置；当下写入一律 {@code null}，
 * 而查询也**不要**用它过滤——若按 {@code tenant_id IS NULL} 过滤，
 * 将来一旦真有租户内角色，后台的「我的角色」查询会突然少一半。
 *
 * <p><b>{@code ux_user_role (user_id, role_id)} 是部分唯一索引</b>（只对
 * {@code deleted_at IS NULL} 的行生效）。所以「给某人换角色」必须走
 * 「先软删旧的、再插新的」：已软删的行不占唯一键，重复插同一对也不会撞。
 * 硬删也没有问题（{@code user_id} 外键 {@code ON DELETE CASCADE}），但软删保留
 * 「这个角色是谁在什么时候授予的」这一线索，改角色属于敏感操作，值得留痕。
 */
@Getter
@Setter
@TableName("user_role")
public class UserRole {

    @TableId
    private Long id;

    /** 租户 ID。管理员恒为 {@code null}。 */
    private Long tenantId;

    private Long userId;

    private Long roleId;

    /** 授予人（管理员 ID）。审计追溯用。 */
    private Long grantedBy;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
