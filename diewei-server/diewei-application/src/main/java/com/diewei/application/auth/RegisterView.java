package com.diewei.application.auth;

/**
 * 注册结果（对应契约 {@code RegisterResponse}）。
 *
 * @param userId          新用户 id
 * @param tenantId        新租户 id
 * @param needEmailVerify 是否需要验证邮箱；V1 恒为 {@code true}
 * @param verifyExpiresIn 验证码有效期（秒）
 */
public record RegisterView(Long userId, Long tenantId, boolean needEmailVerify, int verifyExpiresIn) {
}
