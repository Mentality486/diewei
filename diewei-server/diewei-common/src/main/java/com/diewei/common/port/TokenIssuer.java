package com.diewei.common.port;

import java.time.Instant;

/**
 * 签发与校验访问令牌的端口。
 *
 * <p>实现落在 {@code diewei-security}（JWT 细节），用例层只认这个接口——
 * 不需要知道「令牌是 JWT、用什么算法、claim 叫 tid 还是 tenantId」。
 *
 * <p><b>参数用显式字段而不是一个 {@code Map}</b>：Map 会把「少传一个 audience」
 * 变成运行期才发现的错误。
 *
 * <p><b>为什么 refresh token 也归本接口管</b>：它不是 JWT 而是不透明随机串
 * （必须能单方面作废，JWT 做不到），但「令牌形态」是同一件事的两个面，
 * 拆到两个端口会让用例层同时依赖两个安全相关的抽象。
 */
public interface TokenIssuer {

    /**
     * 签发端用户访问令牌。
     *
     * @param userId    用户 ID
     * @param tenantId  租户 ID（端用户必填）
     * @param deviceId  客户端设备指纹；可为 {@code null}
     * @param sessionId 会话 ID，用于登出与溯源
     * @return 紧凑的 JWT 字符串
     */
    String issueAccessToken(Long userId, Long tenantId, String deviceId, String sessionId);

    /**
     * 访问令牌的有效期（秒），供响应体的 {@code expiresIn} 字段使用。
     *
     * @return 秒数
     */
    long accessTokenTtlSeconds();

    /**
     * 刷新令牌明文与它的哈希。
     *
     * <p>明文只在本次响应中出现一次；库里只存 {@link #hash()}。
     *
     * @param plaintext 明文
     * @param hash      SHA-256 小写十六进制；写入 {@code user_session.refresh_token_hash}
     */
    record IssuedRefreshToken(String plaintext, String hash) {
    }

    /**
     * 生成一个刷新令牌及其哈希。
     *
     * @return 新令牌
     */
    IssuedRefreshToken issueRefreshToken();

    /**
     * 计算刷新令牌的哈希。
     *
     * <p>校验时必须能用同一规则重算：库里只有哈希，比对靠它。
     *
     * @param token 明文
     * @return 十六进制哈希
     */
    String hashRefreshToken(String token);

    /**
     * 新建刷新令牌家族 ID。
     *
     * <p>家族＝一条登录线的轮换链。重放检测命中时吊销整个家族而不是整个设备——
     * 误伤更小，且 {@code ix_user_session_family} 是现成索引。
     *
     * @return 随机家族 ID
     */
    String newTokenFamilyId();

    /**
     * 由签发时刻推算刷新令牌的到期时刻。
     *
     * @param issuedAt 签发时刻
     * @return 到期时刻（{@code issuedAt + refresh_token_ttl}）
     */
    Instant refreshTokenExpiry(Instant issuedAt);
}
