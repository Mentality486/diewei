package com.diewei.common.api;

import java.time.Instant;

/**
 * 统一响应体。所有对外接口（端用户 API 与后台 API）一律包成此结构。
 *
 * <p>对应 {@code docs/04-api/OPENAPI.yaml} 中的 {@code ApiResponse} schema：
 * {@code {code, message, data, requestId, timestamp}}。
 *
 * @param code      业务码，成功为 {@code "0"}
 * @param message   面向用户的提示，不含内部细节
 * @param data      业务数据，无数据时为 {@code null}
 * @param requestId 请求标识，贯穿日志、{@code model_usage}、{@code audit_log}
 * @param timestamp 服务端时间戳（毫秒）
 * @param <T>       业务数据类型
 */
public record ApiResponse<T>(
        String code,
        String message,
        T data,
        String requestId,
        long timestamp
) {

    /** 成功响应，带回请求标识。 */
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(
                ErrorCode.OK.code(),
                ErrorCode.OK.message(),
                data,
                RequestIdHolder.current(),
                Instant.now().toEpochMilli()
        );
    }

    /** 成功但无数据（对应 HTTP 204 语义接口，实际仍返回 200 + {@code data:null}）。 */
    public static ApiResponse<Void> ok() {
        return ok(null);
    }

    /** 失败响应，使用错误码自带的提示。 */
    public static <T> ApiResponse<T> fail(ErrorCode errorCode) {
        return fail(errorCode, errorCode.message());
    }

    /** 失败响应，覆盖提示文案（用于带上字段级细节，但不得泄露堆栈）。 */
    public static <T> ApiResponse<T> fail(ErrorCode errorCode, String detail) {
        return new ApiResponse<>(
                errorCode.code(),
                detail == null ? errorCode.message() : detail,
                null,
                RequestIdHolder.current(),
                Instant.now().toEpochMilli()
        );
    }

    /** 是否为成功响应。 */
    public boolean isSuccess() {
        return ErrorCode.OK.code().equals(code);
    }
}
