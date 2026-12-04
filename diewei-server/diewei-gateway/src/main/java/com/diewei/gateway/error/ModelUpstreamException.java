package com.diewei.gateway.error;

import com.diewei.common.api.ErrorCode;

/**
 * 上游调用失败。<b>唯一</b>允许从网关模块抛出的异常类型（D-079）。
 *
 * <p><b>为什么要有自己的异常类型而不是直接抛 {@code BizException}</b>：
 * {@code BizException} 是「业务规则拒绝」，它的 message 会被原样回给客户端
 * （{@code GlobalExceptionHandler} 用 {@code e.displayMessage()}）。上游的错误
 * 正文可能含内部地址、供应商账号信息、甚至被回显的密钥片段——不能直接透传。
 * 所以这里把「给客户端的错误码」与「给运维的原始信息」分开存：
 * {@code errorCode} 进响应，{@code upstreamDetail} 只进日志。
 *
 * <p><b>为什么带 {@code retryable}</b>：网关内部要决定重试与否。
 * 用一个布尔字段而不是让调用方按错误码猜——「429 值得重试、401 不值得」
 * 这条判断属于适配器对上游的理解，不该外泄成调用方的知识。
 */
public class ModelUpstreamException extends RuntimeException {

    private final ErrorCode errorCode;

    /** 上游 HTTP 状态码；网络层失败（连不上、超时）为 0。 */
    private final int upstreamStatus;

    /** 上游错误类型标识（如 OpenAI 的 {@code not_found_error}），可能为 null。 */
    private final String upstreamCode;

    private final boolean retryable;

    public ModelUpstreamException(ErrorCode errorCode, String upstreamDetail,
                                  int upstreamStatus, String upstreamCode, boolean retryable,
                                  Throwable cause) {
        super(upstreamDetail, cause);
        this.errorCode = errorCode;
        this.upstreamStatus = upstreamStatus;
        this.upstreamCode = upstreamCode;
        this.retryable = retryable;
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    public int upstreamStatus() {
        return upstreamStatus;
    }

    public String upstreamCode() {
        return upstreamCode;
    }

    public boolean retryable() {
        return retryable;
    }

    /** 安全的一行摘要，可直接进日志（不含密钥；上游正文截断到 300 字符）。 */
    public String describe() {
        String d = getMessage();
        if (d != null && d.length() > 300) {
            d = d.substring(0, 300) + "…";
        }
        return "code=" + errorCode.code() + " upstream=" + upstreamStatus
                + " type=" + upstreamCode + " retryable=" + retryable + " detail=" + d;
    }
}
