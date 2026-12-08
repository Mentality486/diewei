package com.diewei.security.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 支付通道配置（{@code diewei.payment.*}）。
 *
 * <p><b>密钥一律走文件路径 + 环境变量，不写死在配置文件</b>（AGENTS §5.6）。
 * 证书/私钥文件的绝对路径由环境变量注入；文件不存在或解析失败时对应通道
 * {@code available()=false}，下单接口直接返回 {@code 1709}，**不静默假成功**。
 *
 * <p>本机没有任何真实商户号与证书，因此默认全部 {@code enabled=false}；
 * 演示用本地 mock 网关（{@code database/scripts/payment_mock.py}）配一份自签
 * 密钥走通全链路。
 *
 * @param notifyBaseUrl 回调地址前缀，如 {@code https://api.example.com}，
 *                      拼成 {@code {notifyBaseUrl}/api/v1/payments/notify/wechat}
 * @param wechat        微信支付（APIv3 直连）配置
 * @param alipay        支付宝（开放平台网关）配置
 */
@ConfigurationProperties(prefix = "diewei.payment")
public record PaymentProperties(
        String notifyBaseUrl,
        @DefaultValue Wechat wechat,
        @DefaultValue Alipay alipay
) {

    /**
     * 微信支付 APIv3。
     *
     * @param enabled              是否启用
     * @param appId                公众号/小程序/APP 的 appid
     * @param mchId                商户号
     * @param serialNo             商户 API 证书序列号
     * @param privateKeyPath       商户 API 私钥 PEM 绝对路径（PKCS8 或 PKCS1）
     * @param apiV3Key             32 字节 APIv3 密钥（用于回调 AES-256-GCM 解密）
     * @param platformPublicKeyPath 微信支付平台公钥 PEM 或平台证书路径（验回调签名）
     * @param baseUrl              上游地址，默认 {@code https://api.mch.weixin.qq.com}
     */
    public record Wechat(
            @DefaultValue("false") boolean enabled,
            String appId,
            String mchId,
            String serialNo,
            String privateKeyPath,
            String apiV3Key,
            String platformPublicKeyPath,
            @DefaultValue("https://api.mch.weixin.qq.com") String baseUrl
    ) {
        public boolean complete() {
            return enabled && notBlank(appId) && notBlank(mchId) && notBlank(serialNo)
                    && notBlank(privateKeyPath) && notBlank(apiV3Key);
        }
    }

    /**
     * 支付宝开放平台。
     *
     * @param enabled              是否启用
     * @param appId                应用 appId
     * @param privateKeyPath       应用私钥 PEM 绝对路径
     * @param alipayPublicKeyPath  支付宝公钥 PEM（验回调签名）
     * @param baseUrl              网关地址，默认 {@code https://openapi.alipay.com/gateway.do}
     * @param notifyUrl            可选的完整回调地址；为空时由 {@code notifyBaseUrl} 推导
     */
    public record Alipay(
            @DefaultValue("false") boolean enabled,
            String appId,
            String privateKeyPath,
            String alipayPublicKeyPath,
            @DefaultValue("https://openapi.alipay.com/gateway.do") String baseUrl,
            String notifyUrl
    ) {
        public boolean complete() {
            return enabled && notBlank(appId) && notBlank(privateKeyPath)
                    && notBlank(alipayPublicKeyPath);
        }
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
