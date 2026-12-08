package com.diewei.security.jwt;

import com.diewei.common.port.TokenIssuer;
import com.diewei.common.util.OpaqueTokens;
import com.diewei.common.util.Sha256;
import org.springframework.stereotype.Component;

import java.time.Duration;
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

    /**
     * 契约规定的后台 refresh 有效期上限。
     *
     * <p>写在这里而不是散在方法体里：它是「契约」而非「配置」，与 {@code application.yml}
     * 的 {@code diewei.jwt.admin.refresh-ttl} 是钳制关系，不是替代关系。
     */
    private static final Duration ADMIN_REFRESH_CONTRACT_TTL = Duration.ofHours(8);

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

    // ------------------------------------------------------------------
    // 后台令牌（第 9 批）
    // ------------------------------------------------------------------

    @Override
    public String issueAdminAccessToken(Long adminId, String sessionId) {
        // 管理员令牌用独立的 admin 密钥与 ADMIN audience 签发，验签时由
        // JwtTokenProvider.parseAdminToken 校验 audience，端用户令牌进不了后台。
        return provider.issueAdminToken(adminId, sessionId);
    }

    @Override
    public long adminAccessTokenTtlSeconds() {
        return props.admin().accessTtl().toSeconds();
    }

    @Override
    public Instant adminRefreshTokenExpiry(Instant issuedAt) {
        Duration configured = props.admin().refreshTtl();
        // 契约要求后台 refresh 有效期 8 小时，而 yml 里 admin.refresh-ttl 配的是 7d
        // （那是端用户「长期免登录」的习惯值）。管理后台是高风险入口，一次登录换来
        // 一周的会话意味着令牌泄露后一周内都能改数据，所以这里按契约把上限收到 8 小时：
        // 配置写得更长时被收紧，写得更短（例如 2h）是合法的收紧，照配置执行。
        // 收到这一层而不是直接写死 8 小时，是因为后续要做「按环境调更短」时不必改代码。
        Duration effective = configured.compareTo(ADMIN_REFRESH_CONTRACT_TTL) > 0
                ? ADMIN_REFRESH_CONTRACT_TTL
                : configured;
        return issuedAt.plus(effective);
    }
}
