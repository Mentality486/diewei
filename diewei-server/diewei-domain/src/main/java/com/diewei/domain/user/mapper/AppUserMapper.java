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

    /**
     * 改账号状态（注销申请置 {@code PENDING_DELETION}、撤销时改回 {@code ACTIVE}）。
     *
     * <p><b>为什么不走 {@code updateById}</b>：{@code @TableLogic} 列
     * （{@code deleted_at}）在 {@code updateById} 里会被静默忽略，改成显式 SQL
     * 就不会踩到「以为改了其实没改」的坑（第 7 批 D-112 踩过一次）。
     *
     * <p>{@code WHERE deleted_at IS NULL} 是必须的：手写 SQL 不受 {@code @TableLogic} 管辖，
     * 漏写会把已注销账号的状态改回来。
     *
     * <p><b>不做状态机校验</b>：{@code ACTIVE → PENDING_DELETION → ACTIVE} 这条路径
     * 由 application 层判定（它知道当前状态与申请记录），这里只保证并发下不丢更新。
     */
    @Update("""
            UPDATE app_user
               SET status     = #{status},
                   updated_at = #{now}
             WHERE id = #{id}
               AND deleted_at IS NULL
            """)
    int updateStatus(@Param("id") Long id, @Param("status") String status, @Param("now") Instant now);

    // ------------------------------------------------------------------
    // 第 9 批（后台接口 + RBAC）新增。上面已有的方法一律不改。
    // ------------------------------------------------------------------

    /**
     * 按管理员登录名查账号（{@code POST /api/v1/admin/auth/login} 的唯一入口）。
     *
     * <p>{@code username} 列是 V13 才加的，只有管理员有值，所以不需要再过滤
     * {@code user_type='ADMIN'}——端用户这一列全是 NULL，等值比较天然不命中。
     * 但入库时仍是显式写 {@code deleted_at IS NULL}：手写 SQL 不受 {@code @TableLogic} 管辖，
     * 漏写会让一个已注销的管理员仍然能登录。
     *
     * <p>值不做大小写折叠（不像邮箱）：后台用户名由超管指定，是精确标识，
     * 存储时统一小写由写入侧保证，读取侧再折叠会让「a 与 A 是两个人」变得不可表达。
     */
    @Select("""
            SELECT * FROM app_user
             WHERE username = #{username}
               AND deleted_at IS NULL
             LIMIT 1
            """)
    AppUser findByUsername(@Param("username") String username);

    /**
     * 按主键查账号。
     *
     * <p>刻意覆盖 {@code BaseMapper.selectById} 的语义而不是复用它：
     * {@code selectById} 会带上 {@code @TableLogic} 条件（这一层是等价的），
     * 但这里显式写出来，让「查不到已删账号」成为可读的约定，
     * 而且调用方（切面、登录）需要的是一个明确的方法名而不是继承来的泛型接口。
     */
    @Select("""
            SELECT * FROM app_user
             WHERE id = #{id}
               AND deleted_at IS NULL
            """)
    AppUser findById(@Param("id") Long id);

    /**
     * 后台管理员分页列表（{@code GET /api/v1/admin/admins}）。
     *
     * <p>固定 {@code user_type='ADMIN'}：这个端点的语义就是「管理员列表」，
     * 不该由调用方传参决定——传错就是把几十万端用户吐到后台界面上。
     *
     * <p>{@code keyword} 同时匹配 {@code username} 与 {@code display_name}：
     * 运营在找人时通常记得一个而记不清另一个。{@code ILIKE} 走不到索引，
     * 但管理员表只有几十行，可接受（端用户的检索在 USER 分片的 {@code users} 端点里，
     * 那边同样是 {@code ILIKE}，规模问题登记在 {@code docs/TODO.md} 的 K5）。
     */
    @Select("""
            <script>
            SELECT * FROM app_user
             WHERE user_type = 'ADMIN'
               AND deleted_at IS NULL
            <if test="keyword != null and keyword != ''">
               AND (username ILIKE '%' || #{keyword} || '%'
                    OR display_name ILIKE '%' || #{keyword} || '%')
            </if>
            <if test="status != null and status != ''">
               AND status = #{status}
            </if>
             ORDER BY id ASC
             LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    java.util.List<AppUser> listPage(@Param("keyword") String keyword,
                                     @Param("status") String status,
                                     @Param("limit") int limit,
                                     @Param("offset") long offset);

    /** 与 {@link #listPage} 同条件的总数。 */
    @Select("""
            <script>
            SELECT COUNT(*) FROM app_user
             WHERE user_type = 'ADMIN'
               AND deleted_at IS NULL
            <if test="keyword != null and keyword != ''">
               AND (username ILIKE '%' || #{keyword} || '%'
                    OR display_name ILIKE '%' || #{keyword} || '%')
            </if>
            <if test="status != null and status != ''">
               AND status = #{status}
            </if>
            </script>
            """)
    long countPage(@Param("keyword") String keyword, @Param("status") String status);

    /**
     * 统计某角色下的管理员数（用于「最后一个超管不能降级」这类守卫）。
     *
     * <p>统计口径必须含 {@code deleted_at IS NULL} 与 {@code status='ACTIVE'}：
     * 一个已停用或已注销的超管账号不该被算作「还有人能管后台」，
     * 否则会出现「系统里一个能登录的超管都没有」的死锁状态。
     */
    @Select("""
            SELECT COUNT(*)
              FROM app_user u
              JOIN user_role ur ON ur.user_id = u.id AND ur.deleted_at IS NULL
              JOIN role r ON r.id = ur.role_id AND r.deleted_at IS NULL
             WHERE r.code = #{roleCode}
               AND u.user_type = 'ADMIN'
               AND u.status = 'ACTIVE'
               AND u.deleted_at IS NULL
            """)
    long countActiveByRoleCode(@Param("roleCode") String roleCode);

    /**
     * 改管理员密码哈希（与 {@link #updatePasswordHash} 同义，但带上「必须是管理员」的守卫）。
     *
     * <p>为什么不复用上面那个：端用户的改密入口来自 App，管理员的来自后台，
     * 两条链路的权限校验完全不同。共用一个方法会让「管理员改密接口写错 id
     * 就把某个端用户密码改了」成为可能，多一列 {@code user_type} 判定成本几乎为零。
     */
    @Update("""
            UPDATE app_user
               SET password_hash = #{passwordHash},
                   updated_at    = #{now}
             WHERE id = #{id}
               AND user_type = 'ADMIN'
               AND deleted_at IS NULL
            """)
    int updateAdminPasswordHash(@Param("id") Long id,
                                @Param("passwordHash") String passwordHash,
                                @Param("now") Instant now);

    /**
     * 重置管理员口令（R-OPS-02）：改哈希的同时清零失败计数、解除锁定。
     *
     * <p><b>为什么不直接用 {@link #updateAdminPasswordHash}</b>：被锁定的管理员恰恰是最需要
     * 重置口令的人，只改哈希不解锁，重置完对方还是登不进来，等于没救。把「改密 + 解锁」
     * 收进一条语句，避免调用方忘了解锁这一步。
     *
     * <p>{@code WHERE user_type='ADMIN'} 是越权守卫：多这一列判定，杜绝「拿错 id 顺手把某个
     * 端用户密码改了」。{@code deleted_at IS NULL} 手写 SQL 不受 {@code @TableLogic} 管辖，必须自己写。
     */
    @Update("""
            UPDATE app_user
               SET password_hash       = #{passwordHash},
                   failed_login_count  = 0,
                   locked_until        = NULL,
                   updated_at          = #{now}
             WHERE id = #{id}
               AND user_type = 'ADMIN'
               AND deleted_at IS NULL
            """)
    int resetAdminPassword(@Param("id") Long id,
                           @Param("passwordHash") String passwordHash,
                           @Param("now") Instant now);
}
