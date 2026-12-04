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
 * 记忆冲突（{@code memory_conflict}，V3:144）。
 *
 * <p><b>冲突不直接覆盖</b>：新值与既有值矛盾时先落这里，等用户裁决。
 * 这就是「宁可少记，不可错记」的具体形态。
 *
 * <p>{@code existingMemoryId} 非空、{@code incomingMemoryId} 可空：
 * 「新值已入库」时指向它，未入库时内容只存在 {@code incomingContent} 里。
 * 契约 {@code ResolveConflictRequest.winnerMemoryId} 的「采用新值且新值未入库时用 0」
 * 正是因为这个可为空。
 */
@Getter
@Setter
@TableName("memory_conflict")
public class MemoryConflict {

    /** 待裁决。 */
    public static final String RES_PENDING = "PENDING";
    /** 保留既有。 */
    public static final String RES_KEEP_EXISTING = "KEEP_EXISTING";
    /** 采用新值。 */
    public static final String RES_TAKE_INCOMING = "TAKE_INCOMING";
    /** 合并。 */
    public static final String RES_MERGE = "MERGE";
    /** 用户裁决（最终状态，裁决后双方都已确定）。 */
    public static final String RES_USER_DECIDED = "USER_DECIDED";

    /** 值不同。 */
    public static final String TYPE_VALUE_DIFF = "VALUE_DIFF";
    /** 否定关系。 */
    public static final String TYPE_NEGATION = "NEGATION";
    /** 时态变化。 */
    public static final String TYPE_TEMPORAL_CHANGE = "TEMPORAL_CHANGE";
    /** 重复。 */
    public static final String TYPE_DUPLICATE = "DUPLICATE";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private Long agentId;

    private Long existingMemoryId;

    private Long incomingMemoryId;

    private String conflictType;

    private String existingContent;

    private String incomingContent;

    private String resolution;

    private Long resolvedBy;

    private Instant resolvedAt;

    private Long sourceMessageId;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    public boolean isPending() {
        return RES_PENDING.equals(resolution);
    }
}
