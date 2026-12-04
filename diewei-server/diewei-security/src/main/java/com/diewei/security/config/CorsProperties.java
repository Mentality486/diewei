package com.diewei.security.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * 跨域配置。
 *
 * <p><b>为什么要可配而不是写死</b>：开发态三个前端跑在不同端口（Vue 5173、
 * Flutter Web 8081、预览用 8082），生产态由 Nginx 同域反代、根本不需要 CORS。
 * 写死一份白名单，要么开发时漏配一个端口，要么把开发端口带进生产。
 *
 * <p><b>默认值只有回环地址</b>：空列表等于「不开跨域」比「开 *」安全得多。
 * 生产若真需要跨域，应在部署时显式给出域名，而不是依赖这里的默认值。
 *
 * @param allowedOrigins 允许的来源（精确匹配，支持 {@code http://localhost:*} 这种端口通配）
 * @param allowCredentials 是否允许携带 Cookie。本项目令牌走 Authorization 头，
 *                         **不需要**凭据，故默认 false——开了它就不能用通配来源
 * @param maxAge 预检结果缓存秒数。开发态给短一些，改了配置不用清浏览器缓存
 */
@ConfigurationProperties(prefix = "diewei.cors")
public record CorsProperties(
        @DefaultValue({
                "http://localhost:5173",
                "http://127.0.0.1:5173",
                "http://localhost:8081",
                "http://127.0.0.1:8081",
                "http://localhost:8082",
                "http://127.0.0.1:8082"
        }) List<String> allowedOrigins,
        @DefaultValue("false") boolean allowCredentials,
        @DefaultValue("600") long maxAge
) {
}
