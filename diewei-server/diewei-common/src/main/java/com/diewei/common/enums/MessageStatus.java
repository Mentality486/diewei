package com.diewei.common.enums;

/**
 * 消息状态。取值与 {@code message.status} 的 {@code ck_message_status} 约束严格一致。
 *
 * <p>状态迁移由 {@code MessageStateMachine} 校验（MODULE_DESIGN §3.2.1）：
 * <pre>
 * PENDING    -> STREAMING / COMPLETED / FAILED / CANCELLED
 * STREAMING  -> COMPLETED / FAILED / CANCELLED
 * COMPLETED  -> （终态）
 * FAILED     -> （终态，重试创建新记录不复用）
 * CANCELLED  -> （终态）
 * </pre>
 */
public enum MessageStatus {

    /** 已落库、尚未开始生成。 */
    PENDING,

    /** 流式生成中。 */
    STREAMING,

    /** 正常结束。 */
    COMPLETED,

    /** 上游失败或超时，原文仍在库（AC-CONV-06）。 */
    FAILED,

    /** 用户主动中止。 */
    CANCELLED;

    /** 是否为终态（终态不可再迁移）。 */
    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }
}
