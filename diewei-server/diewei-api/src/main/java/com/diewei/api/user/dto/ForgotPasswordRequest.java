package com.diewei.api.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * 找回密码请求（契约 {@code ForgotPasswordRequest}，{@code tools/api/api_schemas.py:308}）。
 */
public record ForgotPasswordRequest(
        @NotBlank(message = "邮箱不能为空")
        @Email(message = "邮箱格式不正确")
        String email) {
}
