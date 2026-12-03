package com.diewei.common.api;

/**
 * 业务异常。所有可预期的失败都抛它，禁止裸 {@code RuntimeException}（AGENTS §6）。
 *
 * <p>携带 {@link ErrorCode}，由 {@code GlobalExceptionHandler} 统一转成
 * {@link ApiResponse} 与对应的 HTTP 状态码。
 *
 * <p><b>不写堆栈</b>：业务异常是预期路径，堆栈对排查无价值且开销明显
 * （高频场景如额度不足、参数不合法）。需要堆栈的属于缺陷，用 {@link RuntimeException} 抛出后被兜底处理器记 ERROR。
 */
public class BizException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ErrorCode errorCode;

    /** 覆盖默认提示的细节文案；{@code null} 表示用错误码自带文案。 */
    private final String detail;

    public BizException(ErrorCode errorCode) {
        this(errorCode, null);
    }

    public BizException(ErrorCode errorCode, String detail) {
        // 业务异常不需要堆栈：用父类构造但重写 fillInStackTrace 见下
        super(errorCode.code() + " " + (detail == null ? errorCode.message() : detail), null, false, false);
        this.errorCode = errorCode;
        this.detail = detail;
    }

    /** 错误码。 */
    public ErrorCode errorCode() {
        return errorCode;
    }

    /** 细节文案；{@code null} 表示用错误码默认文案。 */
    public String detail() {
        return detail;
    }

    /** 对外展示的文案：优先细节，其次错误码默认文案。 */
    public String displayMessage() {
        return detail == null || detail.isBlank() ? errorCode.message() : detail;
    }

    // ---- 便捷构造：覆盖项目里最高频的几类 ----

    public static BizException invalidParam(String detail) {
        return new BizException(ErrorCode.INVALID_PARAM, detail);
    }

    /**
     * 资源不存在或不属于当前租户。
     * <p>越权一律用它，<b>绝不</b>用 {@link ErrorCode#FORBIDDEN}，以免泄露资源存在性（ARCHITECTURE §9 安全红线 2）。
     */
    public static BizException notFound(String detail) {
        return new BizException(ErrorCode.NOT_FOUND, detail);
    }

    /** 已认证但缺少权限码/作用域。 */
    public static BizException forbidden(String detail) {
        return new BizException(ErrorCode.FORBIDDEN, detail);
    }

    public static BizException conflict(String detail) {
        return new BizException(ErrorCode.CONFLICT, detail);
    }

    public static BizException unauthenticated(String detail) {
        return new BizException(ErrorCode.UNAUTHENTICATED, detail);
    }
}
