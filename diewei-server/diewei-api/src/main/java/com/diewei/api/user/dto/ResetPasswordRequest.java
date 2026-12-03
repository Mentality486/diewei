package com.diewei.api.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 重置密码请求（契约 {@code ResetPasswordRequest}，{@code tools/api/api_schemas.py:311}）。
 *
 * <p>{@code token} 是邮件里的一次性令牌，不是验证码。
 */
public record ResetPasswordRequest(
        @NotBlank(message = "token 不能为空")
        String token,

        @NotBlank(message = "新密码不能为空")
        @Size(min = 10, max = 128, message = "密码长度须在 10~128 之间")
        String newPassword) {
}
