package com.diewei.common.util;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * 不透明令牌生成。
 *
 * <p>refresh token 与密码重置令牌都是「服务端发放、客户端原样回传」的随机串，
 * <b>不是 JWT</b>——它们必须能被服务端单方面作废，JWT 做不到（除非再维护一份吊销表，
 * 那就等于又用回了数据库）。
 *
 * <p>用 {@link SecureRandom} 而非 {@code Random}：后者是可预测的 LCG，
 * 攻击者拿到两个输出就能推出后续所有令牌。
 */
public final class OpaqueTokens {

    /** 256 bit（32 字节）随机源，base64url 后 43 字符。 */
    private static final int TOKEN_BYTES = 32;

    private static final SecureRandom RANDOM = new SecureRandom();

    private OpaqueTokens() {
    }

    /**
     * 生成一个不可猜测的令牌。
     *
     * <p>用 base64url 无填充：该串会出现在 HTTP 头与存储中，
     * 标准 base64 的 {@code +}/{@code /} 在某些代理与表单里需要转义。
     *
     * @return 43 字符的随机串
     */
    public static String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * 生成 {@code token_family_id}。
     *
     * <p>与 refresh token 分开生成而非复用：家族 ID 会落进多行会话记录、
     * 也可能出现在日志里；令牌本身绝不能出现在日志里。
     *
     * @return 22 字符的随机串
     */
    public static String newFamilyId() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
