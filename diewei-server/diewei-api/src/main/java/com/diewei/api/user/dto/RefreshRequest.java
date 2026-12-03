package com.diewei.api.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 刷新令牌请求（契约 {@code RefreshRequest}，{@code tools/api/api_schemas.py:300}）。
 *
 * <p>{@code deviceId} 与签发时不一致会被拒（契约原文）：
 * 一张票被原样搬到另一台设备上使用，是最常见的凭证泄露形态。
 */
public record RefreshRequest(
        @NotBlank(message = "refreshToken 不能为空")
        String refreshToken,

        @Size(max = 64, message = "deviceId 长度不能超过 64")
        String deviceId) {
}
