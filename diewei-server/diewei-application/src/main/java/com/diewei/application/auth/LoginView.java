package com.diewei.application.auth;

/**
 * 登录结果（应用层视图）。
 *
 * @param tokens 令牌对
 * @param user   用户视图
 */
public record LoginView(TokenView tokens, UserView user) {
}
