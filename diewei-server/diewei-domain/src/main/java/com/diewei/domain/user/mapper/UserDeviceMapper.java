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

    // ------------------------------------------------------------------
    // 第 9 批（后台接口）新增。上面已有的方法一律不改。
    // ------------------------------------------------------------------

    /**
     * 某用户的全部设备（含已解绑），后台设备列表用（{@code GET /admin/users/{id}/devices}）。
     *
     * <p><b>与 {@link #listActive} 的差别是不过滤 {@code revoked_at}</b>：
     * 后台查设备是为了排查「这个账号在哪些设备上登录过」，已解绑的设备恰恰是
     * 最需要看的（比如用户投诉「我被别的设备踢了」，得能看到那次解绑记录）。
     * 若沿用 {@code listActive}，这类记录会从后台视野里彻底消失。
     *
     * <p><b>不带 {@code tenant_id}</b>：管理员身份没有租户。若带上某个 tenant_id，
     * 该管理员就只能看到一个租户的设备，而平台管理员本该能按 userId 看全部。
     * {@code user_id} 已经是足够强的收窄条件（走 {@code ix_user_device_active} 的
     * 前缀 {@code (tenant_id, user_id)} 时以 user_id 单独过滤只能全表扫，
     * 但后台设备查询频次极低，这个代价换「跨租户可见」是值得的）。
     *
     * <p>排序把未解绑的排在前面（{@code revoked_at NULLS FIRST}），再按最近活跃：
     * 前台一眼看到的是「当前还在用的设备」，历史设备沉到下面。
     */
    @Select("""
            SELECT * FROM user_device
             WHERE user_id = #{userId}
               AND deleted_at IS NULL
             ORDER BY revoked_at NULLS FIRST, last_active_at DESC NULLS LAST, id DESC
            """)
    List<UserDevice> listByUser(@Param("userId") Long userId);

    /**
     * 某用户未解绑设备数（后台用户列表的 {@code deviceCount} 列）。
     *
     * <p>只数未解绑的与 {@link #listActive} 口径一致：用户列表里的
     * 「设备数」应当对应用户自己能看到的设备数量，否则用户看到 2 台、
     * 后台显示 5 台，第一反应是数据出错了。
     */
    @Select("""
            SELECT COUNT(*) FROM user_device
             WHERE user_id = #{userId}
               AND revoked_at IS NULL
               AND deleted_at IS NULL
            """)
    long countByUser(@Param("userId") Long userId);
}
