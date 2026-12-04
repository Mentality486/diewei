package com.diewei.domain.memory.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 记忆来源快照（{@code memory_source}，V3:92）。
 *
 * <p>{@code sourceMessageId} <b>不建外键</b>（V3:113 注释）：消息可以被单独删除，
 * 而记忆的「我为什么记住这个」必须在那之后仍然可读。所以这里存
 * {@code sourceExcerpt}（截断 500 字的原文），它才是证据，消息 id 只是线索。
 */
@Getter
@Setter
@TableName("memory_source")
public class MemorySource {

    /** 原文摘录的截断上限（与列注释一致）。 */
    public static final int EXCERPT_MAX_LENGTH = 500;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private Long memoryId;

    private Long sourceMessageId;

    private String sourceExcerpt;

    private String sourceRole;

    private Instant extractedAt;

    private Long extractModelId;

    private Long extractJobId;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
