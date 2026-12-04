package com.diewei.domain.agent.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * Agent 聚合根（{@code agent}，V2__agent_and_conversation.sql:24）。
 *
 * <p><b>状态只有三种</b>：{@code ACTIVE} / {@code ARCHIVED} / {@code DELETED}。
 * 归档是「保留数据、禁止使用」，软删是「逻辑上不再存在」，两者的区别在数据保留
 * 与可恢复性上——{@code ARCHIVED} 可 {@code restore} 回 {@code ACTIVE}，
 * {@code DELETED} 不可恢复（契约 API_SPEC.md:547 原文「不可恢复」）。
 *
 * <p><b>为什么 {@code isDefault} 需要单独标记</b>：V1 虽然只允许 1 个活跃 Agent，
 * 但表结构按 N 设计（表注释原文），一旦套餐放开，客户端需要一个确定的「默认打开哪个」。
 * 库上 {@code ux_agent_user_default} 保证同一用户最多一个 {@code is_default=true}，
 * 但如果直接把新 Agent 插成 default，老 Agent 的 default 会撞索引——所以设置默认
 * 必须先清旧再设新，这是应用层的责任，不是数据库的。
 */
@Getter
@Setter
@TableName("agent")
public class Agent {

    public static final String STATUS_ACTIVE = "ACTIVE";

    /** 保留数据、禁止对话与改人格，可恢复。 */
    public static final String STATUS_ARCHIVED = "ARCHIVED";

    /** 逻辑删除，不可恢复。 */
    public static final String STATUS_DELETED = "DELETED";

    @TableId
    private Long id;

    private Long tenantId;

    private Long userId;

    /** 显示名，1~32 字符（契约），库里给到 64。 */
    private String name;

    /** 跨域引用 {@code media_asset(id)}，不建外键。 */
    private Long avatarMediaId;

    /** 简介，契约上限 200，库里 255。 */
    private String shortIntro;

    private String status;

    private Boolean isDefault;

    /** 累计消息数，冗余计数，仅供列表展示。 */
    private Long totalMessages;

    private Instant lastActiveAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否处于可用状态（能对话、能改人格）。 */
    public boolean isActive() {
        return STATUS_ACTIVE.equals(status);
    }

    /** 是否已归档。归档后禁止对话/改人格/换模型，但数据保留。 */
    public boolean isArchived() {
        return STATUS_ARCHIVED.equals(status);
    }
}
