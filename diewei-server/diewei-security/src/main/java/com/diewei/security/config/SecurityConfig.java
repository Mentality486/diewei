package com.diewei.security.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import com.diewei.security.filter.AdminOrUserTokenFilter;
import com.diewei.security.filter.AuthorizationFilter;

/**
 * Spring Security 装配。
 *
 * <p><b>本项目的鉴权不走 Spring Security 的过滤器链</b>，而是自己在 servlet 层写了
 * 六环（MODULE_DESIGN §4.1）。这里引入 Security 只为两件东西：
 * <ol>
 *   <li>{@link PasswordEncoder}——Argon2id 密码哈希（SEC-01）；</li>
 *   <li>关掉 Spring Security 的默认行为。若不关，Boot 会自动生成一个
 *       {@code inMemoryUserDetailsManager} 并打印随机密码（启动日志里那行
 *       "Using generated security password"），同时 Basic Auth 会被启用——
 *       等于在自建鉴权之外又开了一个后门。</li>
 * </ol>
 *
 * <p>因此本类显式 {@code permitAll} 并把两个自有过滤器挂进来。这不是"忘了设权限"，
 * 而是把鉴权职责明确交给 {@link AdminOrUserTokenFilter} 与 {@link AuthorizationFilter}：
 * 前者解析 token 写入 {@code TenantContext}，后者对非公开路径做准入。两个过滤器
 * 抛出的错误统一走 {@code FilterErrorWriter}（过滤器早于 DispatcherServlet，
 * {@code @RestControllerAdvice} 兜不住）。
 */
@Configuration
public class SecurityConfig {

    /**
     * Argon2id 参数：内存 16MB、迭代 2 轮、并行度 1。
     *
     * <p>取值依据：OWASP 对 Argon2id 的推荐下限是 19MiB / t=2 / p=1；这里内存略低一档，
     * 因为单实例要承受登录峰值且 GC 压力不可忽视。低于此值不再下调——密码哈希是
     * 拖慢离线爆破的唯一成本，调低等于把用户密码交给 GPU。
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        int saltLength = 16;
        int hashLength = 32;
        int parallelism = 1;
        int memoryKb = 16 * 1024;
        int iterations = 2;
        return new Argon2PasswordEncoder(saltLength, hashLength, parallelism, memoryKb, iterations);
    }

    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   AdminOrUserTokenFilter tokenFilter,
                                                   AuthorizationFilter authorizationFilter)
            throws Exception {
        http
                // 前后端分离 + JWT，无服务端会话，CSRF 令牌无处安放也无意义
                .csrf(AbstractHttpConfigurer::disable)
                // 开 CORS 并复用 CorsConfig 的 CorsConfigurationSource。
                //
                // 这里必须开而不是关：开发态 Vue(5173) 与 Flutter Web(8081) 与后端
                // 不同端口，浏览器会先发 OPTIONS 预检。关掉的话预检会一路走到
                // AuthorizationFilter —— 它看到没带令牌就回 401，浏览器把 401 当作
                // 「预检失败」，前端连报错都拿不到真实原因。
                // 开启后 Spring Security 把 CorsFilter 放在自有过滤器之前，
                // 预检被提前应答、不进鉴权链。
                .cors(Customizer.withDefaults())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 真正的准入判定在 AuthorizationFilter 里；此处放行以免两套规则互相打架
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                // 挂到 UsernamePasswordAuthenticationFilter 之前：
                // 那个位置是 Spring Security 链里最早处理请求头的点，
                // 我们的 token 解析必须比它更早，才能让下游看到已填充的 TenantContext
                .addFilterBefore(tokenFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(authorizationFilter, AdminOrUserTokenFilter.class);
        return http.build();
    }
}
