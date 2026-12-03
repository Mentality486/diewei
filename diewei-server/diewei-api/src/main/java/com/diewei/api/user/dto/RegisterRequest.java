package com.diewei.api.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 注册请求（契约 {@code RegisterRequest}，{@code tools/api/api_schemas.py:250}）。
 *
 * <p>字段一律照抄契约，不多不少：多一个字段前端传了没人读，少一个则契约里的能力没人实现。
 *
 * <p>{@code @Email} 之外还有服务端规范化与二次判定（{@code Emails.isAcceptable}）：
 * 注解用的正则比 RFC 宽松，且客户端可能传大写，判重必须落在 {@code email_normalized} 上。
 */
public record RegisterRequest(
        @NotBlank(message = "邮箱不能为空")
        @Email(message = "邮箱格式不正确")
        @Size(max = 255, message = "邮箱长度不能超过 255")
        String email,

        @NotBlank(message = "密码不能为空")
        @Size(min = 10, max = 128, message = "密码长度须在 10~128 之间")
        String password,

        @NotBlank(message = "昵称不能为空")
        @Size(min = 1, max = 32, message = "昵称长度须在 1~32 之间")
        String displayName,

        @Size(max = 64, message = "设备名称长度不能超过 64")
        String deviceName,

        String platform) {
}
