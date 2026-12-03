package com.diewei.api.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 登录请求（契约 {@code LoginRequest}，{@code tools/api/api_schemas.py:270}）。
 *
 * <p>密码这里<b>不</b>校验强度：登录只做「对不对」，不合适的密码应当得到统一的 1002，
 * 而不是一条「密码需同时包含字母与数字」——那会泄露服务端对存量密码的认知，
 * 也让错误提示在登录页变得毫无意义。
 *
 * <p>{@code deviceId} 是客户端生成的设备指纹（8~64 字符）。它决定会话挂在哪个设备上，
 * 登录后吊销设备时按它匹配。
 */
public record LoginRequest(
        @NotBlank(message = "邮箱不能为空")
        @Email(message = "邮箱格式不正确")
        String email,

        @NotBlank(message = "密码不能为空")
        String password,

        @Size(max = 64, message = "设备名称长度不能超过 64")
        String deviceName,

        @Pattern(regexp = "ANDROID|IOS|WEB|DESKTOP", message = "platform 取值须为 ANDROID/IOS/WEB/DESKTOP")
        String platform,

        @Size(min = 8, max = 64, message = "deviceId 长度须在 8~64 之间")
        String deviceId) {
}
