package com.diewei.application.auth;

import java.time.Instant;

/**
 * 会话视图（对应契约 {@code SessionDto}）。
 *
 * <p>{@code deviceId} 是<b>客户端指纹</b>（{@code user_device.device_id}），
 * {@code id} 是 {@code user_session.id}——吊销接口收的是后者。
 *
 * <p>{@code ipAddress} 目前恒为 {@code null}：{@code user_session} 表没有 IP 列，
 * 而契约把它标为可选。真要做「在哪登录的」需要新增列，不在本批范围。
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
