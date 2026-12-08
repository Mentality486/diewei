package com.diewei.common.port;

import java.time.Instant;
import java.util.Map;

/**
 * 支付通道端口（微信支付 / 支付宝）。
 *
 * <p>端口放 {@code diewei-common}、实现在 {@code diewei-security}，与 {@code StorageGateway}
 * 同一取舍（D-101）：application 层只表达「我要下单 / 我要验回调」，不关心证书、
 * 签名算法、HTTP 细节。这样 application 的单测可以注入假通道，而真实实现能否用
 * 严格由 {@link #available()} 与 {@link #channel()} 两个方法对外可见——**配置缺失时
 * 不是静默假成功，而是明确「通道不可用」**。
 *
 * <p><b>为什么端口方法不抛受检异常</b>：与 {@code MailSender} 一致。实现内部把任何
 * 上游异常收敛成运行时异常 {@code PaymentGatewayException}（见其定义），由 application
 * 层翻译成 {@code 1709 PAYMENT_CHANNEL_UNAVAILABLE}，避免各处 catch 一堆 SDK 异常。
 */
public interface PaymentGateway {

    /** 渠道码，与 {@code payment_order.channel} 一致：{@code WECHAT} / {@code ALIPAY}。 */
    String channel();

    /** 是否具备真实下单条件（证书、密钥、商户号齐全且可加载）。 */
    boolean available();

    /**
     * 向上游下单，返回给客户端的支付凭据。
     *
     * @throws PaymentGatewayException 上游不可达、验签失败、返回非成功码等
     */
    CreateOrderResult createOrder(CreateOrderCommand command);

    /**
     * 校验并解析回调通知。
     *
     * <p>实现必须完成：①验证签名；②解密/解析报文；③判断交易是否成功。
     * 金额一致性、订单存在性、状态迁移由 application 层负责——**端口只回答
     * 「这条回调是不是真的、内容是什么」**，不碰数据库。
     *
     * @param headers 回调请求头（大小写不敏感）
     * @param body    原始请求体（微信为 JSON，支付宝为 form-urlencoded 原文）
     * @return 解析结果；验签失败或交易未成功时 {@code success=false} 并带 {@code reason}
     */
    NotifyResult verifyNotify(Map<String, String> headers, String body);

    /** 下单入参。 */
    record CreateOrderCommand(
            String orderNo,
            long amountCents,
            String currency,
            String subject,
            Instant expiresAt,
            String clientIp
    ) {
    }

    /** 下单结果。{@code payPayload} 为微信 code_url / 支付宝 qr_code。 */
    record CreateOrderResult(String payPayload, String rawResponse) {
    }

    /**
     * 回调解析结果。
     *
     * @param success        是否验签通过且交易成功
     * @param orderNo        平台单号（out_trade_no）
     * @param externalTradeNo 上游交易号（transaction_id / trade_no）
     * @param amountCents    上游声明的金额（分）
     * @param rawJson        回调原文（用于落库排障）
     * @param reason         失败原因（成功时为 null）
     */
    record NotifyResult(
            boolean success,
            String orderNo,
            String externalTradeNo,
            long amountCents,
            String rawJson,
            String reason
    ) {
        public static NotifyResult ok(String orderNo, String externalTradeNo,
                                      long amountCents, String rawJson) {
            return new NotifyResult(true, orderNo, externalTradeNo, amountCents, rawJson, null);
        }

        public static NotifyResult fail(String reason) {
            return new NotifyResult(false, null, null, 0L, null, reason);
        }
    }
}
