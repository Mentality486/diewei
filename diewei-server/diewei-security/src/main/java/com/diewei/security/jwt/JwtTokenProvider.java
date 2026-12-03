package com.diewei.security.jwt;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;

/**
 * JWT 签发与解析，双域隔离。
 *
 * <p>端用户与管理员走不同密钥、不同 audience：
 * {@link #parseUserToken(String)} 只接受 {@code aud=USER}，
 * {@link #parseAdminToken(String)} 只接受 {@code aud=ADMIN}。
 * 用用户 token 换管理员身份会在验签阶段直接失败（密钥不同），不是靠后面判角色兜住。
 */
@Component
public class JwtTokenProvider {

    /** claims 键：租户 ID。 */
    public static final String CLAIM_TENANT_ID = "tid";

    /** claims 键：设备 ID。 */
    public static final String CLAIM_DEVICE_ID = "did";

    /** claims 键：会话 ID（用于登出与吊销）。 */
    public static final String CLAIM_SESSION_ID = "sid";

    /** Token 域。 */
    public enum Audience {
        /** 端用户。 */
        USER,
        /** 管理员。 */
        ADMIN
    }

    private final JwtProperties props;
    private final SecretKey userKey;
    private final SecretKey adminKey;

    public JwtTokenProvider(JwtProperties props) {
        this.props = props;
        this.userKey = Keys.hmacShaKeyFor(requireSecret(props.user().secret(), "diewei.jwt.user.secret"));
        this.adminKey = Keys.hmacShaKeyFor(requireSecret(props.admin().secret(), "diewei.jwt.admin.secret"));
    }

    /**
     * 校验密钥存在且足够长。
     *
     * <p>HS256 要求密钥 ≥ 256 bit（32 字节）。短密钥 JJWT 会抛
     * {@code WeakKeyException}，但那时已在首次登录时才发现；这里在启动期就炸，
     * 避免「服务起来了但谁也登录不了」。
     */
    private static byte[] requireSecret(String secret, String propName) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "缺少 JWT 密钥 " + propName + "；必须通过环境变量提供（禁止使用默认值）");
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException(
                    propName + " 长度不足：HS256 要求 ≥32 字节，实际 " + bytes.length + " 字节");
        }
        return bytes;
    }

    /**
     * 解析身份。
     *
     * @param subject claims 内容
     * @param userId  用户 ID
     * @param tenantId 租户 ID（管理员为 null）
     * @param deviceId 设备 ID
     * @param sessionId 会话 ID
     * @param audience 域
     */
    public record AuthPrincipal(
            Long userId,
            Long tenantId,
            String deviceId,
            String sessionId,
            Audience audience
    ) {
    }

    /** 签发端用户 access token。 */
    public String issueUserToken(Long userId, Long tenantId, String deviceId, String sessionId) {
        return issue(userKey, Audience.USER, props.user().audience(), props.user().accessTtl(),
                userId, tenantId, deviceId, sessionId);
    }

    /** 签发管理员 access token。 */
    public String issueAdminToken(Long adminId, String sessionId) {
        return issue(adminKey, Audience.ADMIN, props.admin().audience(), props.admin().accessTtl(),
                adminId, null, null, sessionId);
    }

    private String issue(SecretKey key, Audience aud, String audienceValue, java.time.Duration ttl,
                         Long userId, Long tenantId, String deviceId, String sessionId) {
        Instant now = Instant.now();
        var builder = Jwts.builder()
                .subject(String.valueOf(userId))
                .audience().add(audienceValue).and()
                .issuer(props.issuer())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)));

        if (tenantId != null) {
            builder.claim(CLAIM_TENANT_ID, tenantId);
        }
        if (deviceId != null) {
            builder.claim(CLAIM_DEVICE_ID, deviceId);
        }
        if (sessionId != null) {
            builder.claim(CLAIM_SESSION_ID, sessionId);
        }
        return builder.signWith(key).compact();
    }

    /** 解析端用户 token，任何问题抛 {@link ErrorCode#UNAUTHENTICATED}。 */
    public AuthPrincipal parseUserToken(String token) {
        return parse(token, userKey, Audience.USER, props.user().audience());
    }

    /** 解析管理员 token，任何问题抛 {@link ErrorCode#UNAUTHENTICATED}。 */
    public AuthPrincipal parseAdminToken(String token) {
        return parse(token, adminKey, Audience.ADMIN, props.admin().audience());
    }

    private AuthPrincipal parse(String token, SecretKey key, Audience expected, String audValue) {
        if (token == null || token.isBlank()) {
            throw new BizException(ErrorCode.UNAUTHENTICATED, "缺少访问令牌");
        }
        try {
            Jws<Claims> jws = Jwts.parser()
                    .verifyWith(key)
                    .requireAudience(audValue)
                    .requireIssuer(props.issuer())
                    .clockSkewSeconds(props.clockSkew().toSeconds())
                    .build()
                    .parseSignedClaims(token);
            Claims claims = jws.getPayload();

            Long uid = Long.valueOf(claims.getSubject());
            Long tid = claims.get(CLAIM_TENANT_ID, Long.class);
            String did = claims.get(CLAIM_DEVICE_ID, String.class);
            String sid = claims.get(CLAIM_SESSION_ID, String.class);

            if (expected == Audience.USER && tid == null) {
                // 端用户 token 没有租户是签发缺陷；拒绝而不是补一个默认租户
                throw new BizException(ErrorCode.UNAUTHENTICATED, "令牌缺少租户标识");
            }
            return new AuthPrincipal(uid, tid, did, sid, expected);
        } catch (ExpiredJwtException e) {
            throw new BizException(ErrorCode.UNAUTHENTICATED, "登录已过期，请重新登录");
        } catch (JwtException | IllegalArgumentException e) {
            // 验签失败/格式错误/audience 不符：统一「未登录」，不区分原因给客户端
            throw new BizException(ErrorCode.UNAUTHENTICATED, "令牌无效");
        }
    }

    /** 读取 claims 的便捷方法，供测试与调试用。 */
    static Map<String, Object> rawClaims(String token, SecretKey key) {
        return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
    }
}
