package com.diewei.api.apikey.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 添加 API Key（契约 {@code ApiKeyCreateRequest}，api_schemas.py:954）。
 *
 * <p>明文 Key 只在这个字段里出现一次：进 controller、进应用层、进
 * {@code SecretCipher.encrypt()}，之后任何地方都不该再有它。
 * <b>不要给它加 {@code @ToString}、不要打日志、不要在异常里回显。</b>
 */
public record ApiKeyCreateRequest(
        @NotBlank(message = "provider 不能为空")
        String provider,

        @NotBlank(message = "apiKey 不能为空")
        String apiKey,

        @Size(max = 64, message = "别名不能超过 64 个字符")
        String label) {
}
