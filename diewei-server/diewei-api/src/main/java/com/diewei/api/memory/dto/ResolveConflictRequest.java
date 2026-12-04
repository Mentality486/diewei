package com.diewei.api.memory.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 裁决记忆冲突（契约 {@code ResolveConflictRequest}）。
 *
 * <p>{@code winnerMemoryId=0} 是契约约定的哨兵，表示「采用还没入库的新值」。
 * 因此这里<b>不加 {@code @Min(0)} 以外的正数约束</b>：0 是合法输入，
 * 而把它当非法会让用户在「采用新说法」这条最自然的路径上撞 1001。
 *
 * <p>{@code correctedValue} 在 {@code decision=MERGE} 时通常要给：
 * 合并的结果不能只靠两边原文拼出来，那是系统的猜测，而裁决本来就是要用户拿主意。
 * 但契约没把它定成必填，所以服务层只在给了它时才覆盖内容。
 */
public record ResolveConflictRequest(
        Long winnerMemoryId,

        @NotBlank(message = "decision 不能为空")
        String decision,

        @Size(max = 1000, message = "correctedValue 最多 1000 字")
        String correctedValue) {
}
