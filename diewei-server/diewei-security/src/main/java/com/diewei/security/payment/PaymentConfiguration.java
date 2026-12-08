package com.diewei.security.payment;

import com.diewei.common.port.HttpTransport;
import com.diewei.common.port.PaymentGateway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 支付网关的装配（D-160）。
 *
 * <p><b>为什么按 {@code enabled} 开关而不是 {@code @ConditionalOnMissingBean}</b>：
 * 第 9.5 批踩过「{@code @ConditionalOnMissingBean} 顺序不定导致两个同类型 Bean 并存、
 * 构造器注入 {@code expected single matching bean but found 2}、应用起不来」的坑。
 * 这里两个适配器各自挂在互斥的 {@code enabled} 属性上，装配结果由配置唯一决定，
 * 不依赖组件扫描顺序。
 *
 * <p>即使两个都关，{@link PaymentOrderService} 仍能启动（它注入的是 {@code List<PaymentGateway>}，
 * 空列表合法），下单时明确返回 {@code 1709}（支付通道不可用）——绝不伪造已支付。
 * 这是「诚实拒绝」而非「假装成功」。
 */
@Configuration
@EnableConfigurationProperties(PaymentProperties.class)
public class PaymentConfiguration {

    /** 微信支付适配器（仅当 {@code diewei.payment.wechat.enabled=true} 时装配）。 */
    @Bean
    @ConditionalOnProperty(prefix = "diewei.payment.wechat", name = "enabled", havingValue = "true")
    public PaymentGateway wechatPayGateway(PaymentProperties properties, HttpTransport httpTransport) {
        return new WechatPayGateway(properties, httpTransport);
    }

    /** 支付宝适配器（仅当 {@code diewei.payment.alipay.enabled=true} 时装配）。 */
    @Bean
    @ConditionalOnProperty(prefix = "diewei.payment.alipay", name = "enabled", havingValue = "true")
    public PaymentGateway alipayGateway(PaymentProperties properties, HttpTransport httpTransport) {
        return new AlipayGateway(properties, httpTransport);
    }
}
