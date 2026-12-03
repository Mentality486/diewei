package com.diewei.domain.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.user.entity.UserDevice;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 用户设备 Mapper。
 *
 * <p><b>为什么不直接用 {@code BaseMapper.selectOne(wrapper)} 做 upsert</b>：
 * 「按 (tenant,user,deviceId) 找，有则更新、无则插入」的两步在并发下会撞唯一索引
 * {@code ux_user_device}。登录高峰同一设备连点两次登录就会各自走查询-未命中-插入，
 * 后者抛 {@code DuplicateKeyException}。这里改用 PG 的 {@code ON CONFLICT ... DO UPDATE}，
 * 由数据库一次原子完成。
 */
@Mapper
public interface UserDeviceMapper extends BaseMapper<UserDevice> {

    /** 按客户端指纹查（不含已解绑）。 */
    @Select("""
            SELECT * FROM user_device
             WHERE tenant_id = #{tenantId}
               AND user_id = #{userId}
               AND device_id = #{deviceId}
               AND deleted_at IS NULL
            """)
    UserDevice findByFingerprint(@Param("tenantId") Long tenantId,
                                 @Param("userId") Long userId,
                                 @Param("deviceId") String deviceId);

    /** 按主键查，且必须属于同一用户（越权一律查不到）。 */
    @Select("""
            SELECT * FROM user_device
             WHERE id = #{id}
               AND user_id = #{userId}
               AND deleted_at IS NULL
            """)
    UserDevice findOwnedById(@Param("id") Long id, @Param("userId") Long userId);

    /** 某用户未解绑设备，最近活跃的在前。 */
    @Select("""
            SELECT * FROM user_device
             WHERE tenant_id = #{tenantId}
               AND user_id = #{userId}
               AND revoked_at IS NULL
               AND deleted_at IS NULL
             ORDER BY last_active_at DESC NULLS LAST, created_at DESC
            """)
    List<UserDevice> listActive(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /**
     * 按指纹 upsert，返回该行主键。
     *
     * <p>冲突时的更新刻意只碰元数据与 {@code last_active_at}，<b>不动 {@code revoked_at}</b>：
     * 已解绑的设备再次登录应当由业务层显式选择「复活」还是「拒绝」，
     * 顺手清空 {@code revoked_at} 会让「解绑」变成一个假的开关。
     *
     * <p>{@code RETURNING id} 是 PG 特性，MyBatis 用 {@code @Select} 承接 ——
     * 这条语句既读又写，用 {@code @Update} 会拿不到返回值。
     */
    @Select("""
            INSERT INTO user_device (tenant_id, user_id, device_id, platform, device_model,
                                     os_version, app_version, push_token, last_active_at)
            VALUES (#{tenantId}, #{userId}, #{deviceId}, #{platform}, #{deviceModel},
                    #{osVersion}, #{appVersion}, #{pushToken}, #{now})
            ON CONFLICT (tenant_id, user_id, device_id) WHERE deleted_at IS NULL
            DO UPDATE SET platform       = EXCLUDED.platform,
                          device_model   = COALESCE(EXCLUDED.device_model, user_device.device_model),
                          os_version     = COALESCE(EXCLUDED.os_version, user_device.os_version),
                          app_version    = COALESCE(EXCLUDED.app_version, user_device.app_version),
                          push_token     = COALESCE(EXCLUDED.push_token, user_device.push_token),
                          last_active_at = EXCLUDED.last_active_at,
                          updated_at     = EXCLUDED.last_active_at
            RETURNING id
            """)
    Long upsertByFingerprint(@Param("tenantId") Long tenantId,
                             @Param("userId") Long userId,
                             @Param("deviceId") String deviceId,
                             @Param("platform") String platform,
                             @Param("deviceModel") String deviceModel,
                             @Param("osVersion") String osVersion,
                             @Param("appVersion") String appVersion,
                             @Param("pushToken") String pushToken,
                             @Param("now") Instant now);

    /** 更新活跃时间。 */
    @Update("""
            UPDATE user_device
               SET last_active_at = #{now}, updated_at = #{now}
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    int touch(@Param("id") Long id, @Param("now") Instant now);

    /** 解绑：置 revoked_at 并清空推送令牌。 */
    @Update("""
            UPDATE user_device
               SET revoked_at = #{now}, push_token = NULL, updated_at = #{now}
             WHERE id = #{id} AND revoked_at IS NULL AND deleted_at IS NULL
            """)
    int revoke(@Param("id") Long id, @Param("now") Instant now);
}
