package com.diewei.api.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 新建用户自定义模型（契约 {@code UserModelCreateRequest}，D-168）。
 *
 * <p>{@code code} 是客户端看到的标识（只在该用户内唯一）；{@code upstreamName}
 * 是发给上游的真实模型名，留空则用 {@code code}。
 */
public record UserModelCreateRequest(
        @NotBlank(message = "模型标识不能为空")
        @Size(max = 64, message = "模型标识不能超过 64 个字符")
        String code,

        @NotBlank(message = "显示名称不能为空")
        @Size(max = 100, message = "显示名称不能超过 100 个字符")
        String displayName,

        @NotBlank(message = "模型类型不能为空")
        String modelType,

        @Size(max = 128, message = "上游模型名不能超过 128 个字符")
        String upstreamName) {
}
