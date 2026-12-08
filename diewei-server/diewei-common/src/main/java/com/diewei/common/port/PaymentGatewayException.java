package com.diewei.common.port;

/**
 * 支付通道运行时异常。
 *
 * <p>把上游的各类 SDK/HTTP/签名异常统一收敛成一个类型，application 层只需 catch
 * 这一个即可翻译成 {@code 1709 PAYMENT_CHANNEL_UNAVAILABLE}。{@code reason} 是给
 * 运维看的上游原始原因（如微信返回的 {@code code/message}），**不直接回显给用户**。
 */
public class PaymentGatewayException extends RuntimeException {

    private final String reason;

    public PaymentGatewayException(String reason) {
        super(reason);
        this.reason = reason;
    }

    public PaymentGatewayException(String reason, Throwable cause) {
        super(reason, cause);
        this.reason = reason;
    }

    public String reason() {
        return reason;
    }
}
