package com.diewei.application.device;

import java.time.Instant;

/**
 * 设备视图（契约 {@code DeviceDto}，{@code tools/api/api_schemas.py:397}）。
 *
 * @param id            设备记录 ID（{@code user_device.id}）。解绑接口收的是这个
 * @param deviceId      客户端指纹串。客户端自查「这台手机绑过没有」用的是这个
 * @param current       本次请求是否来自该设备（按会话指纹判定，取不到时为 false）
 * @param revoked       是否已解绑。列表接口不会返回已解绑设备，故恒为 false；
 *                      字段存在是因为契约里它是必填，客户端不必为此分支
 */
public record DeviceView(
        Long id,
        String deviceId,
        String platform,
        String deviceModel,
        String osVersion,
        String appVersion,
        Instant lastActiveAt,
        boolean current,
        boolean revoked) {
}
