package com.diewei.application.auth;

import java.time.Duration;

/**
 * 认证流程用到的 Redis 键与有效期。
 *
 * <p>集中在一处而不是散落在各方法里：这些键的 TTL 与语义和契约直接挂钩
 * （验证码 10 分钟、重发 60 秒一次、每日 5 次、登录锁定 15 分钟），
 * 散落时改一处忘一处，最终表现是「契约说 10 分钟，实际 30 分钟」。
 */
final class AuthKeys {

    /** 邮箱验证码有效期：契约「10 分钟过期」。 */
    static final Duration VERIFY_CODE_TTL = Duration.ofMinutes(10);

    /** 验证码最多可试次数：契约「同一码最多试 5 次」。 */
    static final int VERIFY_CODE_MAX_ATTEMPTS = 5;

    /** 重发验证码冷却：契约「同邮箱 60 秒一次」。 */
    static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);

    /** 重发验证码每日上限：契约「每日 5 次」。 */
    static final long RESEND_DAILY_LIMIT = 5;
    static final Duration RESEND_DAILY_WINDOW = Duration.ofDays(1);

    /** 重置密码令牌有效期：契约「30 分钟」。 */
    static final Duration RESET_TOKEN_TTL = Duration.ofMinutes(30);

    /** 连续登录失败阈值与锁定时长：契约「连续 5 次密码错误，锁定 15 分钟」。 */
    static final int LOGIN_FAILURE_THRESHOLD = 5;
    static final Duration LOGIN_LOCK_DURATION = Duration.ofMinutes(15);

    /** 注册接口返回的验证码有效秒数（契约 {@code RegisterResponse.verifyExpiresIn} 默认 600）。 */
    static final int VERIFY_EXPIRES_IN_SECONDS = (int) VERIFY_CODE_TTL.toSeconds();

    private AuthKeys() {
    }

    static String verifyCode(String emailNormalized) {
        return "auth:verify:code:" + emailNormalized;
    }

    static String verifyAttempts(String emailNormalized) {
        return "auth:verify:attempt:" + emailNormalized;
    }

    static String resendCooldown(String emailNormalized) {
        return "auth:verify:cooldown:" + emailNormalized;
    }

    static String resendDaily(String emailNormalized) {
        return "auth:verify:daily:" + emailNormalized;
    }

    /**
     * 找回密码的冷却与日限。
     *
     * <p>与重发验证码<b>分开计数</b>：两者都是「往这个邮箱发一封信」，
     * 看起来该共用一个额度，但共用的后果是用户点过「重发验证码」就再也收不到重置邮件——
     * 而那恰恰是他忘了密码时唯一能自救的通道。
     */
    static String forgotCooldown(String emailNormalized) {
        return "auth:forgot:cooldown:" + emailNormalized;
    }

    static String forgotDaily(String emailNormalized) {
        return "auth:forgot:daily:" + emailNormalized;
    }

    static String resetToken(String tokenHash) {
        return "auth:reset:" + tokenHash;
    }
}
