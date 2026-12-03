package com.diewei.api.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 修改密码请求（契约 {@code ChangePasswordRequest}，{@code tools/api/api_schemas.py:315}）。
 *
 * <p><b>字段名是 {@code oldPassword}</b>，不是 {@code currentPassword}。
 * 契约用的是前者，照着改名会让前端在运行时才收到 400「oldPassword 不能为空」。
 */
public record ChangePasswordRequest(
        @NotBlank(message = "原密码不能为空")
        String oldPassword,

        @NotBlank(message = "新密码不能为空")
        @Size(min = 10, max = 128, message = "密码长度须在 10~128 之间")
        String newPassword) {
}
