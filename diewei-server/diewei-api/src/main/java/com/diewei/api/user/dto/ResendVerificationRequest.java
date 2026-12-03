package com.diewei.api.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * 重发验证码请求（契约 {@code ResendVerificationRequest}，{@code tools/api/api_schemas.py:267}）。
 *
 * <p>接口对外的响应与邮箱是否存在无关（防枚举），所以这个 DTO 只需要保证邮箱「看起来像邮箱」。
 */
public record ResendVerificationRequest(
        @NotBlank(message = "邮箱不能为空")
        @Email(message = "邮箱格式不正确")
        String email) {
}
