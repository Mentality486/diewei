package com.diewei.domain.user.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.diewei.domain.system.typehandler.InetStringTypeHandler;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 登录会话（{@code user_session}，V1__extensions_and_identity.sql:222）。
 *
 * <p><b>DDL 里没有 {@code status} 列，也没有 {@code rotated_at}</b>，而
 * {@code SEQUENCE_DIAGRAMS.md} 的 1.3 节写的是 {@code SET status='ROTATED'}。
 * 两者不一致，处理方式见 {@link #REVOKE_ROTATED}：
 * <b>轮换不删旧行，只把旧行置为已吊销并记下原因</b>。
 *
 * <p>为什么这样也能实现「重放即吊销」：客户端出示的 refresh token 会被哈希后查
 * {@code ux_user_session_token}。若命中的那一行 {@code revoked_at} 非空且
 * {@code revoke_reason='ROTATED'}，说明这张票已经被用掉过——重放。
 * 由于旧行被保留而不是删除，这个判定不需要额外表。
 *
 * <p><b>只存哈希不存明文</b>：{@code refresh_token_hash} 是 SHA-256，
 * 库被读走也换不到可直接使用的凭证。
 */
@Getter
@Setter
@TableName(value = "user_session", autoResultMap = true)
public class UserSession {

    /** 轮换后旧会话的吊销原因。 */
    public static final String REVOKE_ROTATED = "ROTATED";

    /** 登出。 */
    public static final String REVOKE_LOGOUT = "LOGOUT";

    /** 改密/重置密码后强制下线。 */
    public static final String REVOKE_PASSWORD_CHANGED = "PASSWORD_CHANGED";

    /** 检测到 refresh 重放，连坐吊销整个设备/家族。 */
    public static final String REVOKE_REUSE_DETECTED = "REUSE_DETECTED";

    /** 管理员或用户主动踢下线。 */
    public static final String REVOKE_USER_ACTION = "USER_ACTION";

    @TableId
    private Long id;

    /** 管理员会话为 NULL（平台级账号无租户）。 */
    private Long tenantId;

    private Long userId;

    /** 指向 {@code user_device.id}，不是客户端指纹串。 */
    private Long deviceId;

    /** 刷新令牌家族；同一设备的多次轮换共享此值，重放时整族吊销。 */
    private String tokenFamilyId;

    /** refresh token 的 SHA-256（十六进制）。 */
    private String refreshTokenHash;

    /** USER / ADMIN。 */
    private String audience;

    private Instant issuedAt;

    private Instant expiresAt;

    private Instant revokedAt;

    private String revokeReason;

    /**
     * 签发该会话时的客户端 IP（V8）。
     *
     * <p>归属会话而不是设备：一个设备上可能有多次登录，写在设备上会被最后一次覆盖，
     * 而「这条会话当初是从哪儿来的」正是账号被盗后最需要的那条线索。注销脱敏时清空（D-041）。
     *
     * <p>列类型是 {@code inet}，必须挂 {@link InetStringTypeHandler}：String 默认按 VARCHAR 绑定，
     * PG 会报 {@code column "ip_address" is of type inet but expression is of type character varying}。
     */
    @TableField(typeHandler = InetStringTypeHandler.class)
    private String ipAddress;

    /**
     * 签发该会话时的 User-Agent（V8，截断至 512）。
     *
     * <p>会话列表里只显示设备名时，用户看到两条同名「Chrome」无从判断哪条是别人开的；
     * UA 能直接回答「这是不是我自己那台机器」。
     */
    private String userAgent;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否已失效（吊销或过期）。 */
    public boolean isDead(Instant now) {
        return revokedAt != null || !expiresAt.isAfter(now);
    }

    /** 是否是「被轮换掉的旧票」——命中它即为重放。 */
    public boolean isRotated() {
        return revokedAt != null && REVOKE_ROTATED.equals(revokeReason);
    }
}
