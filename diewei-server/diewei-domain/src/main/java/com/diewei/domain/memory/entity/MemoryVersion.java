package com.diewei.domain.memory.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 记忆变更历史（{@code memory_version}，V3:119）。<b>只追加</b>。
 *
 * <p>表上没有 {@code updated_at} / {@code deleted_at}，且 V5:355 挂了
 * {@code trg_memory_version_append_only} —— UPDATE/DELETE 会被库直接拒绝。
 * 所以本实体<b>不标</b> {@code @TableLogic}，也永远不会有「改历史」的代码路径。
 *
 * <p>{@code changeType} 的八个取值是库词表（{@code ck_memory_version_change}）。
 * 契约里人格版本有另一套词表，两者不一致时以库为准、出口做映射（D-068 的同类问题）。
 */
@Getter
@Setter
@TableName("memory_version")
public class MemoryVersion {

    /** 新建。 */
    public static final String CHANGE_CREATE = "CREATE";
    /** 自动更新（同槽位强化或覆盖）。 */
    public static final String CHANGE_AUTO_UPDATE = "AUTO_UPDATE";
    /** 用户编辑。 */
    public static final String CHANGE_USER_EDIT = "USER_EDIT";
    /** 用户纠正（裁决冲突时对胜方与败方都用它）。 */
    public static final String CHANGE_USER_CORRECT = "USER_CORRECT";
    /** 用户确认。 */
    public static final String CHANGE_CONFIRM = "CONFIRM";
    /** 用户拒绝。 */
    public static final String CHANGE_REJECT = "REJECT";
    /** 过期。 */
    public static final String CHANGE_EXPIRE = "EXPIRE";
    /** 合并。 */
    public static final String CHANGE_MERGE = "MERGE";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private Long memoryId;

    private Integer versionNo;

    private String contentSnapshot;

    private BigDecimal confidence;

    private String changeType;

    private Long changedBy;

    private String changeReason;

    @TableField(insertStrategy = FieldStrategy.NEVER)
    private Instant createdAt;
}
