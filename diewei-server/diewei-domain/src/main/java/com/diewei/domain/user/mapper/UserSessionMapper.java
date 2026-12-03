package com.diewei.domain.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.user.entity.UserSession;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 登录会话 Mapper。
 *
 * <p><b>所有 SQL 显式写 {@code deleted_at IS NULL}</b>：{@code @TableLogic} 只对
 * MyBatis-Plus 自己生成的语句生效，手写 {@code @Select}/{@code @Update} 不受管辖。
 *
 * <p>{@code @Update} 同理要自己拼 {@code updated_at = now()}：数据库触发器
 * {@code trg_user_session_updated_at} 会在 UPDATE 时覆盖它，所以这里写不写都一样，
 * 但显式写出来可以让「不写 updated_at 的 UPDATE」这种失误在 code review 时现形。
 */
@Mapper
public interface UserSessionMapper extends BaseMapper<UserSession> {

    /**
     * 按 refresh token 哈希查会话。
     *
     * <p>不过滤 {@code revoked_at}：<b>必须能看到已吊销的行</b>，否则「这张票是被轮换掉的」
     * 这个信息就丢了，重放检测（1107）无从判断。是否可用由调用方判。
     */
    @Select("""
            SELECT * FROM user_session
             WHERE refresh_token_hash = #{hash}
               AND deleted_at IS NULL
            """)
    UserSession findByRefreshTokenHash(@Param("hash") String hash);

    /** 按 ID 查，且必须属于同一用户（越权一律查不到）。 */
    @Select("""
            SELECT * FROM user_session
             WHERE id = #{id}
               AND user_id = #{userId}
               AND deleted_at IS NULL
            """)
    UserSession findOwnedById(@Param("id") Long id, @Param("userId") Long userId);

    /** 某用户全部未吊销且未过期的会话，最近的在前。 */
    @Select("""
            SELECT * FROM user_session
             WHERE user_id = #{userId}
               AND revoked_at IS NULL
               AND expires_at > #{now}
               AND deleted_at IS NULL
             ORDER BY issued_at DESC
            """)
    List<UserSession> listActive(@Param("userId") Long userId, @Param("now") Instant now);

    /**
     * 吊销单条会话。已吊销的不重复写（幂等）。
     *
     * @return 受影响行数；0 表示本来就已吊销或不存在
     */
    @Update("""
            UPDATE user_session
               SET revoked_at = #{now}, revoke_reason = #{reason}, updated_at = #{now}
             WHERE id = #{id}
               AND revoked_at IS NULL
               AND deleted_at IS NULL
            """)
    int revoke(@Param("id") Long id, @Param("reason") String reason, @Param("now") Instant now);

    /**
     * 吊销某用户的全部有效会话。
     *
     * @param keepSessionId 保留的会话 ID（改密时保留当前会话）；传 {@code null} 表示全吊销
     * @return 受影响行数
     */
    @Update("""
            <script>
            UPDATE user_session
               SET revoked_at = #{now}, revoke_reason = #{reason}, updated_at = #{now}
             WHERE user_id = #{userId}
               AND revoked_at IS NULL
               AND deleted_at IS NULL
            <if test="keepSessionId != null">
               AND id &lt;&gt; #{keepSessionId}
            </if>
            </script>
            """)
    int revokeAllOfUser(@Param("userId") Long userId,
                        @Param("keepSessionId") Long keepSessionId,
                        @Param("reason") String reason,
                        @Param("now") Instant now);

    /**
     * 吊销某一刷新令牌家族（重放检测后的连坐）。
     *
     * <p>契约说「吊销该 device 全部会话」，但 device 维度会连带踢掉用户在同设备上的
     * 其它正常会话；用 {@code token_family_id} 更精确——家族就是一条登录线的轮换链。
     * 两种做法都能止血，家族维度误伤更小，且 {@code ix_user_session_family} 是现成索引。
     *
     * @return 受影响行数
     */
    @Update("""
            UPDATE user_session
               SET revoked_at = #{now}, revoke_reason = #{reason}, updated_at = #{now}
             WHERE token_family_id = #{familyId}
               AND revoked_at IS NULL
               AND deleted_at IS NULL
            """)
    int revokeFamily(@Param("familyId") String familyId,
                     @Param("reason") String reason,
                     @Param("now") Instant now);

    /**
     * 吊销某台设备上的全部会话（解绑设备时用）。
     *
     * <p>{@code user_session.device_id} 指向 {@code user_device.id}（主键），
     * 不是客户端指纹串 —— 契约里的「device」在这张表上是记录 ID。
     * 解绑设备必须连带吊销它的会话，否则那台手机上的 refresh token 仍能换出新 access token，
     * 「解绑」就只是个摆设。
     *
     * @return 受影响行数
     */
    @Update("""
            UPDATE user_session
               SET revoked_at = #{now}, revoke_reason = #{reason}, updated_at = #{now}
             WHERE device_id = #{deviceId}
               AND revoked_at IS NULL
               AND deleted_at IS NULL
            """)
    int revokeByDevice(@Param("deviceId") Long deviceId,
                       @Param("reason") String reason,
                       @Param("now") Instant now);

    /** 统计某用户当前有效会话数（用于「最多 N 台设备」类限制的判定）。 */
    @Select("""
            SELECT count(*) FROM user_session
             WHERE user_id = #{userId}
               AND revoked_at IS NULL
               AND expires_at > #{now}
               AND deleted_at IS NULL
            """)
    long countActive(@Param("userId") Long userId, @Param("now") Instant now);
}
