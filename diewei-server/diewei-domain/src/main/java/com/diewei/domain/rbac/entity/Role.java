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
 * 角色（{@code role}，V1__extensions_and_identity.sql:254）。
 *
 * <p><b>平台级、不带租户</b>：管理员是平台员工，不属于任何租户（{@code ck_app_user_tenant}
 * 要求 {@code user_type='ADMIN'} 时 {@code tenant_id IS NULL}）。所以角色表没有
 * {@code tenant_id}——这一点与「租户内自定义角色」的产品形态不同，V1 不做后者。
 *
 * <p><b>{@code builtin=TRUE} 的角色不允许删改</b>：六个内置角色（超级管理员 / 平台管理员 /
 * 运营 / 财务 / 客服 / 审计员）是权限矩阵的骨架，允许改名会让审计日志里的
 * {@code role=OPERATOR} 指代不明。接口层只允许改「哪些权限」，不允许改 code。
 */
@Getter
@Setter
@TableName("role")
public class Role {

    @TableId
    private Long id;

    /** 角色编码，如 {@code SUPER_ADMIN}。内置角色不可改。 */
    private String code;

    private String name;

    private String description;

    /** 是否内置。 */
    private Boolean builtin;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 超级管理员编码。删改自身角色、保住最后一个超管都要用到。 */
    public static final String CODE_SUPER_ADMIN = "SUPER_ADMIN";
}
