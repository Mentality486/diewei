package com.diewei.application.auth;

/**
 * 注册指令。
 *
 * <p>与 {@code RegisterRequest} 分开：api 层负责「字段格式与长度」，
 * 这层负责「业务上是否可注册」。合成一个类会让校验规则跟着传输格式走，
 * 将来加一个管理台内部开户入口就得复制一份。
 *
 * @param email        原始邮箱（未规范化）
 * @param password     明文密码（本层校验强度后立即哈希，不做任何缓存）
 * @param displayName  显示名
 * @param deviceName   设备名，可空
 * @param platform     平台，可空
 * @param channel      注册来源，默认 {@code APP}
 */
public record RegisterCommand(String email,
                              String password,
                              String displayName,
                              String deviceName,
                              String platform,
                              String channel) {

    public RegisterCommand {
        if (channel == null || channel.isBlank()) {
            channel = "APP";
        }
    }
}
