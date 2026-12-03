package com.diewei.domain.tenant.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 租户（{@code tenant}，V1__extensions_and_identity.sql:59）。
 *
 * <p>第一阶段 1 用户 1 个人租户（{@code PERSONAL}），结构上预留组织租户。
 */
@Getter
@Setter
@TableName("tenant")
public class Tenant {

    @TableId
    private Long id;

    /** 唯一编码，注册时生成。 */
    private String code;

    private String name;

    /** PERSONAL / ORGANIZATION。 */
    private String type;

    /** ACTIVE / SUSPENDED / DISABLED。 */
    private String status;

    /** 冗余的套餐编码，便于鉴权快路径；真值以 subscription 为准。 */
    private String planCode;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
