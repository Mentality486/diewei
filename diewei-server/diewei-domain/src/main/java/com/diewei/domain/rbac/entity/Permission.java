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
 * 权限（{@code permission}，V1__extensions_and_identity.sql:274）。
 *
 * <p><b>为什么权限是行而不是枚举</b>：权限码要能出现在后台「角色编辑」页面上供勾选，
 * 前端需要拿到 {@code code/name/module/action} 四项来分组渲染。写死在 Java 枚举里
 * 前端就得硬编码一份同样的表，两边迟早不一致。库里 21 行由 V6 种下，与
 * {@code com.diewei.common.security.PermissionCode} 的 21 个常量一一对应。
 *
 * <p><b>为什么还需要 {@code PermissionCode} 常量</b>：切面与注解必须能在编译期引用
 * 权限码（{@code @RequirePermission(PermissionCode.USER_READ)}），拼字符串迟早打错字，
 * 而打错字的后果是「永远拒绝」或更糟——「永远放行」。库表是给后台展示用的运行时数据，
 * 常量是给代码用的编译期契约，两者由 V6 的种子数据对齐。
 */
@Getter
@Setter
@TableName("permission")
public class Permission {

    @TableId
    private Long id;

    /** 权限码，如 {@code user:read}。唯一。 */
    private String code;

    private String name;

    /** 所属模块，如 {@code user} / {@code quota}。后台按它分组渲染。 */
    private String module;

    /** 动作：READ / WRITE / DELETE / EXECUTE / PUBLISH（库上有 CHECK 约束）。 */
    private String action;

    private String description;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
