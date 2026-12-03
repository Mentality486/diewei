package com.diewei.application.device;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.user.entity.UserDevice;
import com.diewei.domain.user.entity.UserSession;
import com.diewei.domain.user.mapper.UserDeviceMapper;
import com.diewei.domain.user.mapper.UserSessionMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * 设备管理（API_SPEC §3.3）：注册/列表/解绑。
 *
 * <p>这里的 {@code deviceId} 一律指客户端生成的<b>指纹串</b>，
 * 而 {@code user_session.device_id} 指的是 {@code user_device.id}（记录 ID）。
 * 两者名字撞车是 DDL 的历史包袱，本类用 {@code fingerprint} 与 {@code deviceRecordId}
 * 两个名字把区分写在签名上，避免调用方传错。
 */
@Slf4j
@Service
public class DeviceService {

    private final UserDeviceMapper userDeviceMapper;
    private final UserSessionMapper userSessionMapper;
    private final Clock clock;

    public DeviceService(UserDeviceMapper userDeviceMapper,
                         UserSessionMapper userSessionMapper,
                         Clock clock) {
        this.userDeviceMapper = userDeviceMapper;
        this.userSessionMapper = userSessionMapper;
        this.clock = clock;
    }

    /**
     * 注册（或更新）一台设备。
     *
     * <p>按指纹 upsert：同用户同指纹只保留一条。重复注册只刷新元数据与活跃时间，
     * <b>不会</b>把已解绑的设备复活——解绑是用户的明确动作，
     * 一次静默的自动注册把它撤销掉，等于「我明明解绑了，它又回来了」。
     *
     * @param currentFingerprint 本次请求携带的指纹（来自 access token 的 {@code did}），用于标记 {@code current}
     */
    @Transactional
    public DeviceView register(Long tenantId, Long userId,
                               String fingerprint, String platform,
                               String deviceModel, String osVersion,
                               String appVersion, String pushToken,
                               String currentFingerprint) {
        Instant now = clock.instant();
        UserDevice existing = userDeviceMapper.findByFingerprint(tenantId, userId, fingerprint);
        if (existing != null && existing.isRevoked()) {
            // 已解绑的设备想重新用，必须先走「重新登录」这条明路。
            // 直接复活会让「我丢了手机所以在网页上解绑了」这件事失效。
            throw new BizException(ErrorCode.CONFLICT,
                    "该设备已解除绑定，请重新登录以重新绑定");
        }

        Long id = userDeviceMapper.upsertByFingerprint(tenantId, userId, fingerprint, platform,
                deviceModel, osVersion, appVersion, pushToken, now);
        if (id == null) {
            // upsert 走的是 ON CONFLICT DO UPDATE ... RETURNING id，正常必有返回
            throw new IllegalStateException("设备 upsert 后未返回 id：检查 ux_user_device 与 RETURNING 子句");
        }
        UserDevice device = userDeviceMapper.findOwnedById(id, userId);
        return toView(device, currentFingerprint);
    }

    /** 当前用户未解绑的设备，最近活跃的在前。 */
    public List<DeviceView> list(Long tenantId, Long userId, String currentFingerprint) {
        return userDeviceMapper.listActive(tenantId, userId).stream()
                .map(device -> toView(device, currentFingerprint))
                .toList();
    }

    /**
     * 解绑设备：吊销该设备上的全部会话，并把设备置为已解绑。
     *
     * <p>顺序是先吊销会话再置解绑，且在同一事务里：
     * 反过来的话，若吊销失败，设备已经显示「已解绑」，
     * 而它手里的 refresh token 还能继续换 access token——界面上写着已解绑，实际上没解绑。
     *
     * <p>契约声明的错误码里有 1003（缺权限码）与 1004（资源不存在）：
     * 他人的设备一律按 1004 处理，不泄露存在性（AGENTS.md §9.2）。
     */
    @Transactional
    public void unbind(Long tenantId, Long userId, Long deviceRecordId) {
        Instant now = clock.instant();
        UserDevice device = userDeviceMapper.findOwnedById(deviceRecordId, userId);
        if (device == null || device.getTenantId() == null || !device.getTenantId().equals(tenantId)) {
            throw new BizException(ErrorCode.DEVICE_NOT_FOUND, "设备不存在或不属于当前账号");
        }

        int revokedSessions = userSessionMapper.revokeByDevice(deviceRecordId,
                UserSession.REVOKE_USER_ACTION, now);
        userDeviceMapper.revoke(deviceRecordId, now);
        log.info("解绑设备 userId={} deviceRecordId={} 吊销会话数={}", userId, deviceRecordId, revokedSessions);
    }

    private static DeviceView toView(UserDevice device, String currentFingerprint) {
        if (device == null) {
            throw new BizException(ErrorCode.DEVICE_NOT_FOUND, "设备不存在或不属于当前账号");
        }
        boolean current = currentFingerprint != null
                && !currentFingerprint.isBlank()
                && currentFingerprint.equals(device.getDeviceId());
        return new DeviceView(
                device.getId(),
                device.getDeviceId(),
                device.getPlatform(),
                device.getDeviceModel(),
                device.getOsVersion(),
                device.getAppVersion(),
                device.getLastActiveAt(),
                current,
                device.isRevoked());
    }
}
