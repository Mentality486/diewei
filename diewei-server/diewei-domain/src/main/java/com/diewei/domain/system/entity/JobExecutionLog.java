package com.diewei.domain.system.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 任务执行明细（{@code job_execution_log}，V5__system_and_triggers.sql:116）。
 *
 * <p><b>每次重试一行，靠 {@code attempt_no} 区分</b>：{@code ux_job_exec_attempt (job_id, attempt_no)}
 * 保证同一任务的同一次尝试不会重复记录。后台的 {@code JobDetailDto.executions}
 * 就是从这里读的，让运维能看到「第 2 次才成功」而不是只知道最终状态。
 *
 * <p><b>{@code stack_digest} 只有 512 字节的摘要</b>：设计上只存异常类型 +
 * 首行消息的哈希/截断，<b>不存堆栈原文</b>。原因是堆栈里常带用户输入片段
 * （例如 SQL 参数里的正文），而后台按安全红线不该读用户正文。
 */
@Getter
@Setter
@TableName("job_execution_log")
public class JobExecutionLog {

    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_TIMEOUT = "TIMEOUT";

    @TableId
    private Long id;

    /** 可空：平台级任务没有租户。 */
    private Long tenantId;

    private Long jobId;

    private Integer attemptNo;

    private String workerId;

    private String status;

    private Instant startedAt;

    private Instant finishedAt;

    private Integer durationMs;

    private String errorMessage;

    /** 异常摘要（≤512 字节，不含堆栈原文）。 */
    private String stackDigest;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
