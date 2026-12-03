package com.diewei.api.user.dto;

import com.diewei.application.auth.UserView;

/**
 * 登录响应（契约 {@code LoginResponse}，{@code tools/api/api_schemas.py:283}）。
 *
 * <p>契约把令牌字段与 {@code user} <b>平铺</b>在同一层，而不是嵌在 {@code tokens} 对象里。
 * 应用层的 {@code LoginView} 是嵌套结构（便于内部传递），到接口层必须按契约摊平：
 * 客户端按 {@code data.accessToken} 取值，嵌一层就变成 {@code data.tokens.accessToken}，
 * 是典型的「后端自认为对、前端全崩」。
 *
 * <p>{@code agent} 恒为 {@code null}：默认 Agent 在阶段 6 第 3 批（Agent 域）才有，
 * 契约把该字段标为可空，此时不填是如实反映「还没有默认 Agent」，
 * 而不是编一个占位对象骗客户端渲染。
 */
public record LoginResponse(
        String accessToken,
        String refreshToken,
        int expiresIn,
        String tokenType,
        UserView user,
        Object agent) {

    public static LoginResponse of(com.diewei.application.auth.LoginView view) {
        return new LoginResponse(
                view.tokens().accessToken(),
                view.tokens().refreshToken(),
                view.tokens().expiresIn(),
                view.tokens().tokenType(),
                view.user(),
                null);
    }
}
