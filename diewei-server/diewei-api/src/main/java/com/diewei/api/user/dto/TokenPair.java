package com.diewei.api.user.dto;

/**
 * 令牌对（契约 {@code TokenPair}，{@code tools/api/api_schemas.py:277}）。
 *
 * <p>刷新接口返回这个结构，与登录不同：登录要一并带回用户信息，刷新不需要。
 */
public record TokenPair(
        String accessToken,
        String refreshToken,
        int expiresIn,
        String tokenType) {

    public static TokenPair of(com.diewei.application.auth.TokenView view) {
        return new TokenPair(view.accessToken(), view.refreshToken(), view.expiresIn(), view.tokenType());
    }
}
