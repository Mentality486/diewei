package com.diewei.api.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 注册设备请求（契约 {@code DeviceRegisterRequest}，{@code tools/api/api_schemas.py:389}）。
 *
 * <p>{@code deviceId} 是客户端生成的指纹串，长度 8~64 且必须长期稳定：
 * 变了就等于换了一台新设备，旧设备会留在列表里等用户手动解绑。
 *
 * <p>{@code pushToken} 允许为空：用户拒绝通知权限时客户端根本没有 token，
 * 强制必填会逼客户端编一个假值。
 */
public record DeviceRegisterRequest(
        @NotBlank(message = "deviceId 不能为空")
        @Size(min = 8, max = 64, message = "deviceId 长度须在 8~64 之间")
        String deviceId,

        @NotBlank(message = "platform 不能为空")
        @Pattern(regexp = "ANDROID|IOS|WEB|DESKTOP", message = "platform 取值须为 ANDROID/IOS/WEB/DESKTOP")
        String platform,

        @Size(max = 64, message = "deviceModel 长度不能超过 64")
        String deviceModel,

        @Size(max = 32, message = "osVersion 长度不能超过 32")
        String osVersion,

        @Size(max = 32, message = "appVersion 长度不能超过 32")
        String appVersion,

        @Size(max = 512, message = "pushToken 长度不能超过 512")
        String pushToken) {
}
