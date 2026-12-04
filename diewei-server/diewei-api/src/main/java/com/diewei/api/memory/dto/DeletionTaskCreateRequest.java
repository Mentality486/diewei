package com.diewei.api.memory.dto;

/**
 * 发起记忆删除任务（契约 {@code DeletionTaskCreateRequest}）。
 *
 * <p>两种范围互斥，服务层按 {@code scopeType} 校验必填字段：
 * {@code SINGLE_MEMORY} 要 {@code targetId}；{@code MESSAGE_RANGE} 要
 * {@code rangeFromSeq} 与 {@code rangeToSeq}。这里不用
 * {@code @NotNull} 组合校验，是因为「哪个字段必填取决于另一个字段」这种约束
 * 写在 DTO 上只能靠自定义校验器，而错误码要精确到 1001 + 具体字段，
 * 服务层一处判断反而更清楚。
 *
 * <p>{@code scopeType} 只接受两种：契约把 {@code FULL_ACCOUNT} 留给账号注销流程
 * （第 8 批），从记忆页发起全账号删除等于给了一个没有二次确认的核弹按钮。
 */
public record DeletionTaskCreateRequest(
        Long agentId,

        String scopeType,

        Long targetId,

        Integer rangeFromSeq,

        Integer rangeToSeq) {
}
