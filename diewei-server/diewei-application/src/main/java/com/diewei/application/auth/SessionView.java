package com.diewei.application.auth;

import java.time.Instant;

/**
 * 会话视图（对应契约 {@code SessionDto}）。
 *
 * <p>{@code deviceId} 是<b>客户端指纹</b>（{@code user_device.device_id}），
 * {@code id} 是 {@code user_session.id}——吊销接口收的是后者。
 *
 * <p>{@code ipAddress} 来自 {@code user_session.ip_address}（V8）。
 * 契约里它是可选的，但「这条登录是从哪儿来的」正是账号被盗后用户唯一能核对的线索，
 * 所以登录与刷新时都会写入；老会话（V8 之前签发）为 null，客户端需要容忍。
 *
 * <p>{@code lastActiveAt} 恒为 null：{@code user_session} 没有该列，
 * 而刷新时会话会被轮换成新行，新行的 {@code issuedAt} 本身就是最近活动时间。
 */
public record SessionView(Long id,
                          String deviceId,
                          String deviceName,
                          String platform,
                          String ipAddress,
                          Instant issuedAt,
                          Instant lastActiveAt,
                          boolean current) {
}
