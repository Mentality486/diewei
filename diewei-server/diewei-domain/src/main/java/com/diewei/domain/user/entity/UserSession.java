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
@TableName("user_session")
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
