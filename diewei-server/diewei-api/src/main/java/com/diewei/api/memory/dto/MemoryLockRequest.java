package com.diewei.api.memory.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 锁定/解锁记忆（契约 {@code MemoryLockRequest}）。
 *
 * <p>单次 1~50 条（契约 desc）。上限不是性能考虑，而是语义：一次「锁定」应当是
 * 用户能一眼看清的一批；上百条的点选更像批量数据修复，该走后台而不是用户端。
 *
 * <p>{@code locked} 必须显式传：给它默认 {@code true} 会让「解锁」请求因为漏传字段
 * 而静默变成「再锁一次」，用户看到的结果与意图相反且没有任何报错。
 */
public record MemoryLockRequest(
        @NotNull(message = "memoryIds 不能为空")
        @Size(min = 1, max = 50, message = "memoryIds 需 1~50 条")
        List<@NotNull @Min(1) Long> memoryIds,

        @NotNull(message = "locked 不能为空")
        Boolean locked) {
}
