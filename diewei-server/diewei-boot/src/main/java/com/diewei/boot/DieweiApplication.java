package com.diewei.boot;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * DIEWEI 迭未 · 后端启动入口。
 *
 * <p>扫描根包 {@code com.diewei}，九个模块中的 Bean 都由它统一装配。
 * {@code @ConfigurationPropertiesScan} 让 {@code JwtProperties} 等 record 型配置类生效
 * （record 不能用 {@code @Component}）。
 */
@SpringBootApplication(scanBasePackages = "com.diewei")
@ConfigurationPropertiesScan("com.diewei")
public class DieweiApplication {

    /** 启动。 */
    public static void main(String[] args) {
        SpringApplication.run(DieweiApplication.class, args);
    }
}
