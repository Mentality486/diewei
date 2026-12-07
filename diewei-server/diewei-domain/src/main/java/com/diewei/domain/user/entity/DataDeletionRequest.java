package com.diewei.domain.user.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.diewei.domain.system.typehandler.JsonbStringTypeHandler;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 账号级数据删除申请（{@code data_deletion_request}，V5__governance.sql:147）。
 *
 * <p><b>为什么单独一张表而不是复用 {@code memory_deletion_task}</b>：两者的
 * 执行对象与失败语义完全不同。记忆删除任务失败可以原样重试（目标是一批记忆行）；
 * 账号注销失败到一半时，数据已经删了一部分，重试必须「从断点继续」而不是重来。
 * 所以这张表有 {@code step_status}（逐步骤进度）与 {@code started_at}，
 * 而记忆任务表没有。硬塞进一张表会让两套状态机互相污染。
 *
 * <p><b>库里的状态取值与契约不同</b>（契约用 {@code COOLING} 表示冷静期）：
 * 库里是 {@code PENDING/SCHEDULED}，契约是 {@code COOLING}。这不是疏漏——
 * 库要在「申请了但还没排期」和「已排进执行队列」之间区分，而契约只想让用户
 * 看到「冷静期」。映射集中在 {@code AccountDeletionMappings}，两边各自保持自己的语义。
 *
 * <p><b>为什么状态叫 PENDING 而不是 COOLING</b>：{@code ix_deletion_due} 的
 * 部分索引条件就写死了 {@code status IN ('PENDING','SCHEDULED')}，
 * 改成 COOLING 要重建索引，而这条索引是每日扫描器的唯一性能保障。
 */
@Getter
@Setter
@TableName(value = "data_deletion_request", autoResultMap = true)
public class DataDeletionRequest {

    public static final String STATUS_PENDING = "PENDING";

    public static final String STATUS_SCHEDULED = "SCHEDULED";

    public static final String STATUS_RUNNING = "RUNNING";

    public static final String STATUS_SUCCEEDED = "SUCCEEDED";

    public static final String STATUS_FAILED = "FAILED";

    public static final String STATUS_CANCELLED = "CANCELLED";

    public static final String SCOPE_FULL_ACCOUNT = "FULL_ACCOUNT";

    @TableId
    private Long id;

    /** 注销完成后被库置为 NULL（FK {@code ON DELETE SET NULL}）。 */
    private Long tenantId;

    /** 同上。 */
    private Long userId;

    /** 去标识化后的用户指纹（盐只在应用侧），用户行被物理删后仍可对账。 */
    private String subjectHash;

    private String reason;

    /** {@code FULL_ACCOUNT} / {@code MESSAGE_RANGE} / {@code SINGLE_MEMORY}。 */
    private String scopeType;

    private String status;

    private Instant requestedAt;

    /** 计划执行时刻（默认申请后 7 天）。 */
    private Instant executeAt;

    private Instant startedAt;

    private Instant finishedAt;

    private Instant cancelledAt;

    /** 逐步骤进度 JSON，执行器每完成一步写一次（断点续跑用）。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String stepStatus;

    private String errorMessage;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否仍未执行（这三个状态占用 {@code ux_deletion_active} 唯一索引）。 */
    public boolean isInProgress() {
        return STATUS_PENDING.equals(status)
                || STATUS_SCHEDULED.equals(status)
                || STATUS_RUNNING.equals(status);
    }

    /**
     * 是否可撤销。
     *
     * <p>只有「还没开始执行」才可撤：{@code RUNNING} 之后数据已经在删了，
     * 撤销会留下一个半删的账号——比不允许撤销更糟。契约的 1905 就是这个边界。
     */
    public boolean isCancellable() {
        return STATUS_PENDING.equals(status) || STATUS_SCHEDULED.equals(status);
    }
}
