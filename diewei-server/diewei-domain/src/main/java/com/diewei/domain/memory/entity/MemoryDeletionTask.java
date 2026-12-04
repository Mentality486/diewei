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
 * 记忆/历史删除任务（{@code memory_deletion_task}，V3:264）。
 *
 * <p><b>为什么删除要变成异步任务而不是同步删</b>：一次 MESSAGE_RANGE 删除要级联
 * 记忆、来源、版本、冲突、向量、摘要，可能几千行；同步做会让接口超时，
 * 而且失败回滚意味着用户点了删除却什么都没发生。落任务表 + 三个计数器
 * 让「删了多少」可被用户看到（契约 {@code DeletionTaskDto}）。
 *
 * <p>{@code deletedVectorCount} 的注释（V3:295）说「为 0 表示未清向量，验收时必须核对」——
 * 所以本批必须真的去清向量列，不能只把计数填 0 蒙过去。
 */
@Getter
@Setter
@TableName("memory_deletion_task")
public class MemoryDeletionTask {

    /** 单条结构化记忆。 */
    public static final String SCOPE_SINGLE_MEMORY = "SINGLE_MEMORY";
    /** 一段聊天历史（区间）。 */
    public static final String SCOPE_MESSAGE_RANGE = "MESSAGE_RANGE";
    /** 全账号（V1.1，本批只建任务不执行）。 */
    public static final String SCOPE_FULL_ACCOUNT = "FULL_ACCOUNT";

    /** 等待执行。 */
    public static final String STATUS_PENDING = "PENDING";
    /** 执行中。 */
    public static final String STATUS_RUNNING = "RUNNING";
    /** 成功（终态）。 */
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";
    /** 失败（可重试）。 */
    public static final String STATUS_FAILED = "FAILED";
    /** 取消（终态）。 */
    public static final String STATUS_CANCELLED = "CANCELLED";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private Long userId;

    private Long agentId;

    private String scopeType;

    private Long targetId;

    private Long rangeFromSeq;

    private Long rangeToSeq;

    private String status;

    private Integer deletedMemoryCount;

    private Integer deletedMessageCount;

    private Integer deletedVectorCount;

    private Instant executeAt;

    private Instant startedAt;

    private Instant finishedAt;

    private String errorMessage;

    private Integer retryCount;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否已收尾。 */
    public boolean isSettled() {
        return STATUS_SUCCEEDED.equals(status) || STATUS_CANCELLED.equals(status);
    }
}
