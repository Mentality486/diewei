package com.diewei.application.auth;

import java.time.Instant;

/**
 * 令牌对（应用层视图）。
 *
 * <p>与 api 层的 {@code TokenPair} 字段一一对应，但分开定义：应用层不该依赖
 * OpenAPI 注解与 Jackson 序列化细节，否则换协议要改业务代码。
 *
 * @param accessToken  access JWT
 * @param refreshToken 不透明刷新串（明文只在此刻出现，库里只有哈希）
 * @param expiresIn    access token 有效秒数
 * @param tokenType    固定 {@code Bearer}
 */
public record TokenView(String accessToken, String refreshToken, int expiresIn, String tokenType) {
}
