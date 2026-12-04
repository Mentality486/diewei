package com.diewei.domain.system.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.diewei.domain.system.typehandler.JsonbStringTypeHandler;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 异步任务（{@code async_job}，V5__system_and_triggers.sql:72）。
 *
 * <p><b>本表是任务队列的落库侧真相</b>：Redis Stream 只负责「叫醒消费者」，
 * 一旦 Redis 重启丢了 Stream（未开 AOF 时默认丢），任务不会凭空消失——
 * 本表的 {@code PENDING} 行还在，可以被重新投递。
 *
 * <p><b>去重靠唯一索引而不是代码判重</b>：{@code ux_async_job_dedup}
 * 在 {@code (job_type, dedup_key)} 上、且只覆盖 {@code PENDING/RUNNING/SUCCEEDED}。
 * 代码里「先查后插」在并发下必然穿（两个请求同时查不到再一起插），
 * 所以入队用 {@code ON CONFLICT DO NOTHING}，冲突时返回 null 由调用方当作「已入队」。
 * 注意 {@code FAILED} 不在索引里：失败后的重新入队是允许的，这正是重试的入口。
 */
@Getter
@Setter
@TableName(value = "async_job", autoResultMap = true)
public class AsyncJob {

    /** 待执行。 */
    public static final String STATUS_PENDING = "PENDING";
    /** 执行中（已被某个消费者抢占）。 */
    public static final String STATUS_RUNNING = "RUNNING";
    /** 成功。 */
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";
    /** 失败（可重新入队重试；FAILED 不在去重索引里，正是重试的入口）。 */
    public static final String STATUS_FAILED = "FAILED";
    /** 死信。 */
    public static final String STATUS_DEAD_LETTER = "DEAD_LETTER";
    /** 已取消。 */
    public static final String STATUS_CANCELLED = "CANCELLED";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private String jobType;

    /** 去重键，如 {@code memory_extract:12345}；可空。 */
    private String dedupKey;

    /** JSON 文本，任务业务载荷。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String payload;

    private String status;

    private Integer priority;

    private Integer attempts;

    private Integer maxAttempts;

    private Instant scheduledAt;

    private Instant startedAt;

    private Instant finishedAt;

    private String errorMessage;

    /** Redis Stream 消息 id，用于与队列侧对账。 */
    private String streamId;

    /** JSON 文本，任务结果（成功时的计数等）。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String result;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    public boolean isTerminal() {
        return "SUCCEEDED".equals(status) || "CANCELLED".equals(status) || "DEAD_LETTER".equals(status);
    }
}
