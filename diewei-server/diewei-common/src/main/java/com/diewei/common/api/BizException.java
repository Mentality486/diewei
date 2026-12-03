package com.diewei.common.api;

/**
 * 业务异常。
 *
 * <p>继承 {@link RuntimeException}，但**不写堆栈**（{@code writableStackTrace=false}）：
 * 业务异常是预期路径而非故障，每次抛都抓一次堆栈会让高频路径（如登录失败）
 * 成为性能热点，也会把真正的故障淹没在噪音里。
 *
 * <p>三类信息分别承载不同用途，不要混用：
 * <ul>
 *   <li>{@link #errorCode()} —— 客户端分支依据，进响应体 {@code code}；</li>
 *   <li>{@code detail} —— 面向用户的补充说明，进响应体 {@code message}；</li>
 *   <li>{@code payload} —— 需要结构化返回的附加数据，进响应体 {@code data}。</li>
 * </ul>
 *
 * <p>示例：{@code 1103 ACCOUNT_LOCKED} 需要把解锁时间告诉客户端，
 * 客户端据此显示倒计时而不是让用户反复重试；这个时间放 {@code detail} 里
 * 客户端就只能正则抠字符串，所以走 {@code payload}。
 */
public class BizException extends RuntimeException {

    private final ErrorCode errorCode;
    private final String detail;
    private final Object payload;

    public BizException(ErrorCode errorCode) {
        this(errorCode, null, null);
    }

    public BizException(ErrorCode errorCode, String detail) {
        this(errorCode, detail, null);
    }

    public BizException(ErrorCode errorCode, String detail, Object payload) {
        super(errorCode.code() + " " + errorCode.message(), null, false, false);
        this.errorCode = errorCode;
        this.detail = detail;
        this.payload = payload;
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    /** 面向用户的补充说明；为 null 时用错误码自带文案。 */
    public String detail() {
        return detail;
    }

    /** 结构化附加数据（进响应体 data）；无则 null。 */
    public Object payload() {
        return payload;
    }

    /** 最终展示给用户的文案：有 detail 用 detail，否则用错误码文案。 */
    public String displayMessage() {
        return detail == null || detail.isBlank() ? errorCode.message() : detail;
    }

    // ---------------------------------------------------------------- 静态工厂

    public static BizException invalidParam(String detail) {
        return new BizException(ErrorCode.INVALID_PARAM, detail);
    }

    /**
     * 资源不存在。
     *
     * <p>跨租户访问一律用它而不是 1003：不泄露资源是否存在（AGENTS §9 第 2 条）。
     */
    public static BizException notFound(String detail) {
        return new BizException(ErrorCode.NOT_FOUND, detail);
    }

    /** 已登录但缺少权限码。缺认证上下文请用 {@link ErrorCode#UNAUTHENTICATED}。 */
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
