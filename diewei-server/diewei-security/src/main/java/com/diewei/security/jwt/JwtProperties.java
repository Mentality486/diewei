package com.diewei.security.jwt;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * JWT 配置。
 *
 * <p><b>双密钥域隔离</b>（NFR-SEC-04 / MODULE_DESIGN §4.1）：端用户与管理员用不同密钥和不同
 * {@code audience}。端用户 token 访问 {@code /api/v1/admin/**} 必然 401。
 *
 * <p>密钥<b>必须</b>来自环境变量（AGENTS §5 禁令 6）。{@code JwtSecretValidator} 在启动时校验：
 * 缺失或长度不足即以启动失败告终，绝不静默回落到默认弱密钥。
 *
 * @param user            端用户 token 配置
 * @param admin           管理员 token 配置
 * @param issuer          签发者，写进 {@code iss}
 * @param clockSkew       允许的时钟偏差
 */
@ConfigurationProperties(prefix = "diewei.jwt")
public record JwtProperties(
        User user,
        Admin admin,
        @DefaultValue("diewei") String issuer,
        @DefaultValue("30s") Duration clockSkew
) {

    /** 端用户 token 参数。 */
    public record User(
            /** HS256 密钥，≥32 字节；来自环境变量 DIEWEI_JWT_USER_SECRET。 */
            String secret,
            /** audience，固定 USER。 */
            @DefaultValue("USER") String audience,
            /**
             * access token 有效期。
             *
             * <p>900 秒（15 分钟）是 API 契约 {@code POST /api/v1/auth/login} 的明文约定：
             * 「签发 access JWT（aud=USER，900s）」。短有效期是为了让登出后
             * 「旧 token 最长 15 分钟内仍有效」这个已知缺口的窗口可控（见 OPENAPI 风险段）。
             */
            @DefaultValue("900s") Duration accessTtl,
            /** refresh token 30 天；服务端只存 SHA-256。 */
            @DefaultValue("30d") Duration refreshTtl
    ) {
    }

    /** 管理员 token 参数。 */
    public record Admin(
            /** HS256 密钥，≥32 字节；来自环境变量 DIEWEI_JWT_ADMIN_SECRET。 */
            String secret,
            /** audience，固定 ADMIN。 */
            @DefaultValue("ADMIN") String audience,
            /** 管理员会话更短：15 分钟（ADMIN_PAGE_LIST A-01 安全策略）。 */
            @DefaultValue("15m") Duration accessTtl,
            @DefaultValue("7d") Duration refreshTtl
    ) {
    }
}
