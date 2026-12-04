package com.diewei.gateway.route;

import com.diewei.gateway.provider.ModelProviderAdapter;

import java.util.Map;

/**
 * 一次模型调用的「路由」：去哪、用什么协议、带什么凭据。
 *
 * <p><b>为什么路由要单独一个值对象而不是塞进 {@code ChatRequest}</b>：{@code ChatRequest}
 * 是<b>业务语义</b>（问什么、多热、多长），路由是<b>部署语义</b>（打哪个 IP、走哪个协议、
 * 带哪把钥匙）。两者变化的原因完全不同——换供应商不该动业务请求，改提问不该动路由。
 * 混在一起会让「测试时把上游指到 mock」这种事必须伪造一个业务请求。
 *
 * <p><b>{@code apiKey} 是明文</b>：它只在内存里活一次调用的时间。
 * {@link #toString()} 已脱敏，任何打印本对象的日志都不会泄露密钥。
 *
 * @param modelId        模型行 id（仅用于日志与熔断器命名）
 * @param modelCode      对外模型名（客户端传的）
 * @param upstreamName   上游模型名（可能带供应商前缀，如 {@code workbuddy/deepseek-v4.1-flash}）
 * @param protocol       协议族的 Java 枚举
 * @param baseUrl        供应商标注的 Base URL（已含版本段，如 {@code https://x/v1}）
 * @param apiPath        相对 {@code baseUrl} 的路径（如 {@code /chat/completions}）
 * @param authType       {@code BEARER} / {@code HEADER} / {@code QUERY}；
 *                       凭据为空时三种都退化为「不发鉴权头」
 * @param apiKey         解密后的明文密钥；{@code null} 表示无鉴权（本地中转网关就是这种）
 * @param timeoutMs      该供应商的连接与读超时（毫秒）
 * @param maxRetries     该供应商允许的重试次数（0~5）
 * @param supportsStream 是否支持流式
 * @param extraHeaders   额外请求头（来自 {@code model_provider.extra_headers}）
 * @param credentialMode 凭据归属：{@link #MODE_PLATFORM} 用平台 Key（成本记平台）、
 *                       {@link #MODE_BYOK} 用用户自己的 Key（成本归用户）。
 *                       它是<b>记账主体</b>的依据（D-091），所以随路由一起走：
 *                       「这次调用花谁的钱」是部署语义的一部分，不该由调用方再猜一次
 */
public record ModelRoute(
        Long modelId,
        String modelCode,
        String upstreamName,
        ModelProviderAdapter.ProviderProtocol protocol,
        String baseUrl,
        String apiPath,
        String authType,
        String apiKey,
        int timeoutMs,
        int maxRetries,
        boolean supportsStream,
        Map<String, String> extraHeaders,
        String credentialMode
) {

    /** 平台凭据：费用由平台承担，计入 {@code model_usage} 的 PLATFORM 行。 */
    public static final String MODE_PLATFORM = "PLATFORM";
    /** 用户自有凭据（BYOK）：只记用量不记金额。 */
    public static final String MODE_BYOK = "BYOK";

    /** 规范化：集合字段永不为 null，避免实现类判空。 */
    public ModelRoute {
        extraHeaders = extraHeaders == null ? Map.of() : Map.copyOf(extraHeaders);
        credentialMode = credentialMode == null ? MODE_PLATFORM : credentialMode;
    }

    /** 是否用用户自己的 Key。 */
    public boolean isByok() {
        return MODE_BYOK.equals(credentialMode);
    }

    /** 是否带鉴权（密钥非空且认证方式不是「无」）。 */
    public boolean hasCredential() {
        return apiKey != null && !apiKey.isBlank();
    }

    /** 安全打印：密钥只报有无。 */
    @Override
    public String toString() {
        return "ModelRoute[modelCode=" + modelCode + ", upstream=" + upstreamName
                + ", protocol=" + protocol + ", baseUrl=" + baseUrl + ", apiPath=" + apiPath
                + ", authType=" + authType + ", apiKey=" + (hasCredential() ? "****" : "none")
                + ", timeoutMs=" + timeoutMs + ", maxRetries=" + maxRetries
                + ", supportsStream=" + supportsStream + ", credentialMode=" + credentialMode + "]";
    }
}
