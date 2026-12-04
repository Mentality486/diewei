package com.diewei.api.memory.dto;

import jakarta.validation.constraints.Size;

/**
 * 确认记忆（契约 {@code MemoryConfirmRequest}）。
 *
 * <p>整个请求体可以为空（用户直接点「确认」）。带 {@code editedContent} 时语义是
 * 「先改成我认可的说法，再确认」——契约把它明确定义为修正而不是新建，
 * 所以服务层写的是 {@code USER_CORRECT} 语义的确认版本，而不是再插一条记忆。
 */
public record MemoryConfirmRequest(
        @Size(max = 1000, message = "editedContent 最多 1000 字")
        String editedContent) {
}
