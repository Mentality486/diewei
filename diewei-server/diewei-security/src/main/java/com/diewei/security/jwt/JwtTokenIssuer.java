package com.diewei.security.jwt;

import com.diewei.common.port.TokenIssuer;
import com.diewei.common.util.OpaqueTokens;
import com.diewei.common.util.Sha256;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * {@link TokenIssuer} 的 JWT 实现。
 *
 * <p><b>两类令牌为何形态不同</b>：
 * <ul>
 *   <li>access token 用 JWT——它每个请求都要被校验，无状态验签避免每请求一次库查询；
 *       代价是签发后无法即时作废，所以有效期只有 900 秒。</li>
 *   <li>refresh token 用不透明随机串——它必须能单方面作废（登出、改密、检测到重放），
 *       这正是 JWT 做不到的；库里只存 SHA-256，泄库不等于可冒用。</li>
 * </ul>
 *
 * <p><b>为什么不在 {@code security} 里重新计算 TTL</b>：{@link JwtProperties} 是唯一配置来源，
 * 三个 TTL 都从这里取，避免「签发用 900 秒、响应体报 7200 秒」这种只在客户端过期的错位。
 */
@Component
public class JwtTokenIssuer implements TokenIssuer {

    private final JwtTokenProvider provider;
    private final JwtProperties props;

    public JwtTokenIssuer(JwtTokenProvider provider, JwtProperties props) {
        this.provider = provider;
        this.props = props;
    }

    @Override
    public String issueAccessToken(Long userId, Long tenantId, String deviceId, String sessionId) {
        return provider.issueUserToken(userId, tenantId, deviceId, sessionId);
    }

    @Override
    public long accessTokenTtlSeconds() {
        return props.user().accessTtl().toSeconds();
    }

    @Override
    public IssuedRefreshToken issueRefreshToken() {
        String plaintext = OpaqueTokens.newToken();
        return new IssuedRefreshToken(plaintext, hashRefreshToken(plaintext));
    }

    @Override
    public String hashRefreshToken(String token) {
        return Sha256.hex(token);
    }

    @Override
    public String newTokenFamilyId() {
        return OpaqueTokens.newFamilyId();
    }

    @Override
    public Instant refreshTokenExpiry(Instant issuedAt) {
        return issuedAt.plus(props.user().refreshTtl());
    }
}
