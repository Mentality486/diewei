package com.diewei.boot;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * DIEWEI 迭未 · 后端启动入口。
 *
 * <p>扫描根包 {@code com.diewei}，九个模块中的 Bean 都由它统一装配。
 * {@code @ConfigurationPropertiesScan} 让 {@code JwtProperties} 等 record 型配置类生效
 * （record 不能用 {@code @Component}）。
 *
 * <p><b>为什么显式写 {@code @MapperScan}</b>：MyBatis-Plus 的自动扫描只在
 * 「全项目没有任何 {@code @MapperScan}」时才启用，且它扫的是启动类所在包及其子包。
 * 启动类在 {@code com.diewei.boot}，Mapper 在 {@code com.diewei.domain}——不是子包。
 * 依赖自动扫描的结果是「本地跑得起来、换个启动类位置就全部 Mapper 找不到」。
 * 显式指定 {@code com.diewei.domain} 一行，把这条隐式依赖变成可见约定。
 */
@SpringBootApplication(scanBasePackages = "com.diewei")
@ConfigurationPropertiesScan("com.diewei")
@MapperScan("com.diewei.domain")
public class DieweiApplication {

    /** 启动。 */
    public static void main(String[] args) {
        SpringApplication.run(DieweiApplication.class, args);
    }
}
