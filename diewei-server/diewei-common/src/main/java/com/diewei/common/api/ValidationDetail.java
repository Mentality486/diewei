package com.diewei.common.api;

import java.util.List;

/**
 * 字段级校验错误明细，作为 {@link ErrorCode#INVALID_PARAM} 响应的 {@code data}。
 *
 * <p>对应 {@code docs/04-api/OPENAPI.yaml} 的 {@code ValidationDetail} schema。
 * 客户端可以逐字段就地提示，不需要解析文案。
 *
 * @param fieldErrors 字段错误列表；为空表示无（理论不会出现，此处保留以对齐契约）
 */
public record ValidationDetail(List<FieldError> fieldErrors) {

    /**
     * 单条字段错误。
     *
     * @param field   字段路径，如 {@code email} 或 {@code items[0].amount}
     * @param message 该字段的错误原因（面向用户）
     */
    public record FieldError(String field, String message) {
    }

    /** 由列表构造。 */
    public static ValidationDetail of(List<FieldError> errors) {
        return new ValidationDetail(errors == null ? List.of() : List.copyOf(errors));
    }
}
