package com.diewei.api.memory.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 手动新增记忆（契约 {@code MemoryCreateRequest}）。
 *
 * <p>{@code agentId} 在契约里是请求体字段，但路径上已经有 {@code /agents/{id}/memories}。
 * 两者都在时由 {@code MemoryController} 校验一致性：让「路径说 A、体里说 B」静默取其一
 * 是数据错落的高发点（用户会以为自己写进了 A）。
 *
 * <p>{@code layerType} 不给默认值：默认值属于业务语义（LONG_TERM），
 * 放在服务层一处，避免注解与服务层两处出现不同默认。
 */
public record MemoryCreateRequest(
        Long agentId,

        @NotBlank(message = "memoryType 不能为空")
        String memoryType,

        @Size(max = 64, message = "memoryKey 最多 64 个字符")
        String memoryKey,

        @NotBlank(message = "memoryContent 不能为空")
        @Size(max = 1000, message = "memoryContent 最多 1000 字")
        String memoryContent,

        String layerType,

        Boolean isSensitive) {
}
