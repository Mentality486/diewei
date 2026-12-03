package com.diewei.api.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 邮箱验证请求（契约 {@code VerifyEmailRequest}，{@code tools/api/api_schemas.py:263}）。
 *
 * <p>验证码是 6 位数字，这里只校验长度：格式不对应与「码错」落到同一个错误（1108），
 * 而不是给客户端一条「长度不合法」的明文提示——后者等于告诉枚举者「你猜对了长度」。
 */
public record VerifyEmailRequest(
        @NotBlank(message = "邮箱不能为空")
        @Email(message = "邮箱格式不正确")
        String email,

        @NotBlank(message = "验证码不能为空")
        @Size(min = 6, max = 6, message = "验证码为 6 位数字")
        String code) {
}
