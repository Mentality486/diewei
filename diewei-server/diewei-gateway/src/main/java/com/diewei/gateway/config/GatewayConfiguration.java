package com.diewei.gateway.config;

import com.diewei.gateway.ModelGateway;
import com.diewei.gateway.impl.DefaultModelGateway;
import com.diewei.gateway.provider.ModelProviderAdapter;
import com.diewei.gateway.provider.openai.OpenAiCompatibleAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

/**
 * 网关装配。
 *
 * <p><b>为什么 {@link HttpClient} 要单例</b>：JDK 的 HttpClient 自带连接池与线程池，
 * 每次 new 一个等于每次新建池——连接无法复用、线程无法回收。在高频对话场景下
 * 这是最容易被忽略的性能坑。
 *
 * <p><b>为什么 {@code HttpVersion.HTTP_1_1}</b>：多数 OpenAI 兼容层对 h2c 升级
 * 支持不一致（升级失败时部分实现会把 POST body 吃掉，表现为上游收到空 messages）。
 * 单条对话的连接复用收益远小于踩这个坑的成本。
 */
@Configuration(proxyBeanMethods = false)
public class GatewayConfiguration {

    /** 共享的 JDK HttpClient（AR-08：只允许在 com.diewei.gateway 内出现）。 */
    @Bean
    @ConditionalOnMissingBean
    public HttpClient modelHttpClient(GatewayProperties properties) {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(
                        Math.max(1_000, properties.getDefaultTimeoutMs() / 4L)))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** OpenAI 兼容适配器（覆盖 DeepSeek / 中转网关 / 国内兼容层）。 */
    @Bean
    public ModelProviderAdapter openAiCompatibleAdapter(HttpClient modelHttpClient,
                                                        ObjectMapper objectMapper,
                                                        GatewayProperties properties) {
        return new OpenAiCompatibleAdapter(modelHttpClient, objectMapper, properties.getUserAgent());
    }

    /** 单出口网关实现。 */
    @Bean
    public ModelGateway modelGateway(List<ModelProviderAdapter> adapters,
                                     GatewayProperties properties) {
        return new DefaultModelGateway(adapters, properties);
    }
}
