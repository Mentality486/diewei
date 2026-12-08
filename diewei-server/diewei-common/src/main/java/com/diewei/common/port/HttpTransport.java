package com.diewei.common.port;

import java.time.Duration;
import java.util.Map;

/**
 * 极简 HTTP 传输端口（D-163）。
 *
 * <p>存在的唯一理由：架构规则 AR-08 禁止 {@code com.diewei.gateway..} 之外的任何类直接依赖
 * {@code java.net.http.HttpClient}——这是为了让「所有出站 HTTP」集中在一处，便于统一超时、
 * 代理、审计与熔断。支付适配器需要发 HTTP，因此它们依赖本端口，真实实现在
 * {@code diewei-gateway} 模块（{@code JdkHttpTransport}）。
 *
 * <p>只提供支付真正需要的两个方法，不追求通用 HTTP 客户端的能力面。
 */
public interface HttpTransport {

    /** POST 原始字符串体，返回状态码 + 响应体。 */
    Response post(String url, Map<String, String> headers, String body, Duration timeout);

    /** GET，返回状态码 + 响应体。 */
    Response get(String url, Map<String, String> headers, Duration timeout);

    /** HTTP 响应（只保留支付用得到的两个字段）。 */
    record Response(int status, String body) {
    }
}
