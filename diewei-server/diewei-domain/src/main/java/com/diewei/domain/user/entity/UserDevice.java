package com.diewei.domain.user.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 用户设备（{@code user_device}，V1__extensions_and_identity.sql:193）。
 *
 * <p>{@code deviceId} 是客户端生成并持久化的稳定指纹（存 SecureStorage，重装不变），
 * 与主键 {@code id} 是两回事：前者给客户端认设备，后者给服务端做外键。
 * 会话表的 {@code device_id} 指的是<b>本表主键</b>，不是指纹串。
 */
@Getter
@Setter
@TableName("user_device")
public class UserDevice {

    @TableId
    private Long id;

    private Long tenantId;

    private Long userId;

    /** 客户端生成的稳定设备标识。 */
    private String deviceId;

    /** ANDROID / IOS / WEB / DESKTOP。 */
    private String platform;

    private String deviceModel;

    private String osVersion;

    private String appVersion;

    private String pushToken;

    private Instant lastActiveAt;

    private Instant revokedAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 设备是否已解绑。 */
    public boolean isRevoked() {
        return revokedAt != null;
    }
}
