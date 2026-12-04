package com.diewei.security.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * 跨域装配。
 *
 * <p><b>为什么单独一个类而不是塞进 {@link SecurityConfig}</b>：{@code SecurityConfig}
 * 已经承担「关掉 Spring Security 默认行为」的说明责任，再塞 CORS 会让那一节读起来
 * 像两件事混在一处。而且 CORS 是纯 Web 层的事，与鉴权规则无关。
 *
 * <p><b>为什么不用 {@code @CrossOrigin} 注解</b>：注解要逐个控制器标注，20 个端点
 * 就是 20 处可能漏写；而且新增控制器时没人会记得补。集中一份白名单，漏的是
 * 「一个人忘了改配置」，而不是「每个人忘了标注解」。
 *
 * <p><b>{@code allowCredentials=false} 的连带效果</b>：不能配合
 * {@code allowedOrigins("*")} 使用（浏览器直接拒绝）。本项目令牌在
 * {@code Authorization} 头里，不需要 Cookie，所以这个限制正好不痛。
 */
@Configuration
public class CorsConfig {

    @Bean
    public CorsConfigurationSource corsConfigurationSource(CorsProperties props) {
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOrigins(props.allowedOrigins());
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        // 只放行实际用到的头：Authorization 是令牌，X-Request-Id 用于串联日志，
        // Idempotency-Key 是契约里 4 个写接口的幂等键
        cfg.setAllowedHeaders(List.of(
                "Authorization", "Content-Type", "Accept",
                "X-Request-Id", "Idempotency-Key"));
        // 让前端能读到这三个响应头：requestId 用于报障，Retry-After 用于限流退避，
        // X-Request-Id 是同一个东西的别名
        cfg.setExposedHeaders(List.of("X-Request-Id", "Retry-After"));
        cfg.setAllowCredentials(props.allowCredentials());
        // 预检结果缓存：不设的话每个请求前都多一次 OPTIONS 往返
        cfg.setMaxAge(props.maxAge());

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cfg);
        // 健康检查也放行：前端探活不该被跨域拦住
        source.registerCorsConfiguration("/actuator/**", cfg);
        return source;
    }
}
