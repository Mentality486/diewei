package com.diewei.common.enums;

/**
 * 异步任务状态。取值与 {@code async_job.status} 的 {@code ck_async_job_status} 约束严格一致。
 *
 * <p>状态迁移：
 * <pre>
 * PENDING -> RUNNING -> SUCCEEDED
 *                    -> FAILED -> （重试）PENDING
 *                              -> （超次数）DEAD_LETTER
 * PENDING / RUNNING -> CANCELLED（人工取消）
 * </pre>
 */
public enum JobStatus {

    /** 已入队待执行。 */
    PENDING,

    /** 执行中。 */
    RUNNING,

    /** 成功（终态）。 */
    SUCCEEDED,

    /** 失败但可重试。 */
    FAILED,

    /** 超过最大尝试次数，进死信（终态，需人工介入）。 */
    DEAD_LETTER,

    /** 人工取消（终态）。 */
    CANCELLED;

    /** 是否为终态。 */
    public boolean isTerminal() {
        return this == SUCCEEDED || this == DEAD_LETTER || this == CANCELLED;
    }

    /** 该状态下 Stream 消息可以直接 ACK 丢弃（成功或已放弃）。 */
    public boolean shouldAck() {
        return this == SUCCEEDED || this == CANCELLED;
    }
}
