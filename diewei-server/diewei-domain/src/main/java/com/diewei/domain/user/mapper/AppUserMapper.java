package com.diewei.domain.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.user.entity.AppUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

/**
 * 用户 Mapper。
 *
 * <p>只在 {@code diewei-domain} 里出现（ARCHITECTURE AR-04）；{@code api}/{@code admin}/{@code application}
 * 包内不得有 {@code @Mapper}，由 ArchUnit 用例 {@code ArchitectureTest} 守护。
 *
 * <p><b>所有 SQL 显式写 {@code deleted_at IS NULL}</b>：{@code @TableLogic} 只对它自己生成的语句生效。
 */
@Mapper
public interface AppUserMapper extends BaseMapper<AppUser> {

    /**
     * 按规范化邮箱查用户。
     *
     * <p>用 {@code email_normalized} 而非 {@code email}：索引 {@code ux_app_user_email} 建在
     * 前者上（V1__extensions_and_identity.sql:118），查后者会导致全表扫描。
     *
     * <p>SQL 里显式写 {@code deleted_at IS NULL}：MyBatis-Plus 的 {@code @TableLogic} 只对
     * 它自己生成的语句生效，手写 {@code @Select} 不受其管辖——漏写会把已注销账号查出来。
     */
    @Select("""
            SELECT * FROM app_user
             WHERE email_normalized = #{emailNormalized}
               AND deleted_at IS NULL
             LIMIT 1
            """)
    AppUser findByEmailNormalized(@Param("emailNormalized") String emailNormalized);

    /** 统计某租户下的端用户数（注册时校验一人一租户的兜底）。 */
    @Select("""
            SELECT count(*) FROM app_user
             WHERE tenant_id = #{tenantId}
               AND user_type = 'END_USER'
               AND deleted_at IS NULL
            """)
    long countByTenant(@Param("tenantId") Long tenantId);

    /**
     * 记录一次登录失败，并在累计达到阈值时上锁。
     *
     * <p>为什么把「加一」和「是否上锁」放在同一条 UPDATE 里：分两步做的话，
     * 并发下两个请求各自读到 4 再各写 5，锁就永远上不去；这里让数据库一次判定。
     * 计数与锁定时间都落 {@code app_user} 而不是 Redis——账号安全状态不该因为
     * 缓存重启就清零。
     *
     * @param threshold 达到该次数即上锁（契约：5 次）
     * @param lockUntil 上锁到期时刻（契约：15 分钟后）
     * @return 受影响行数
     */
    @Update("""
            UPDATE app_user
               SET failed_login_count = failed_login_count + 1,
                   locked_until = CASE
                                    WHEN failed_login_count + 1 >= #{threshold} THEN #{lockUntil}
                                    ELSE locked_until
                                  END,
                   updated_at = #{now}
             WHERE id = #{id}
               AND deleted_at IS NULL
            """)
    int recordLoginFailure(@Param("id") Long id,
                           @Param("threshold") int threshold,
                           @Param("lockUntil") Instant lockUntil,
                           @Param("now") Instant now);

    /** 登录成功：清零失败计数、解除锁定、刷新最近登录时间。 */
    @Update("""
            UPDATE app_user
               SET failed_login_count = 0,
                   locked_until       = NULL,
                   last_login_at      = #{now},
                   updated_at         = #{now}
             WHERE id = #{id}
               AND deleted_at IS NULL
            """)
    int recordLoginSuccess(@Param("id") Long id, @Param("now") Instant now);

    /**
     * 标记邮箱已验证。
     *
     * <p><b>不动 {@code status}</b>：{@code ck_app_user_status} 没有 {@code PENDING} 取值，
     * 注册时已是 {@code ACTIVE}；把「邮箱验证」塞进 status 会让「PENDING 是等验证还是等审核」
     * 变成猜谜（D-056）。
     */
    @Update("""
            UPDATE app_user
               SET email_verified = TRUE,
                   updated_at     = #{now}
             WHERE id = #{id}
               AND deleted_at IS NULL
            """)
    int markEmailVerified(@Param("id") Long id, @Param("now") Instant now);

    /** 更新密码哈希（改密与重置共用）。 */
    @Update("""
            UPDATE app_user
               SET password_hash = #{passwordHash},
                   updated_at    = #{now}
             WHERE id = #{id}
               AND deleted_at IS NULL
            """)
    int updatePasswordHash(@Param("id") Long id,
                           @Param("passwordHash") String passwordHash,
                           @Param("now") Instant now);
}
