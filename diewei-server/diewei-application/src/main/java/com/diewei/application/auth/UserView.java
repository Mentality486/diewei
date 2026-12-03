package com.diewei.application.auth;

/**
 * 用户对外视图（对应契约 {@code UserBrief}）。
 *
 * <p>用 record 而不是直接把 {@code AppUser} 传出去：{@code AppUser} 带着
 * {@code passwordHash}、{@code failedLoginCount}、{@code lockedUntil} 这些
 * 绝不能出现在响应里的字段。少一层映射，将来某次「顺手加个字段」就会把它们泄露出去。
 */
public record UserView(Long id,
                       Long tenantId,
                       String email,
                       String displayName,
                       String status,
                       boolean emailVerified,
                       String avatarUrl) {
}
