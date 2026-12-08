package com.diewei.domain.user.mapper;

import com.diewei.domain.user.model.AdminUserListRow;
import com.diewei.domain.user.model.ErrorCountRow;
import com.diewei.domain.user.model.UserStatRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

/**
 * 后台用户分片的专用查询（第 9 批）。
 *
 * <p><b>为什么单独一个 Mapper 而不是往 {@code AppUserMapper} 里加方法</b>：
 * {@code AppUserMapper} 是登录链路的热点文件，第 9 批已有别的分片在往里加
 * {@code findByUsername} / {@code listPage}（那套是给 {@code /admin/admins} 用的、
 * 固定 {@code user_type='ADMIN'}），并行修改同一个文件必然互相覆盖。
 * 本类是<b>端用户</b>后台视图的查询集合，逻辑上自成一类：它要 join
 * {@code subscription} / {@code agent} / {@code message} / {@code model_usage}，
 * 已经不是「一张表的 CRUD」了。
 *
 * <p><b>所有聚合都按「一批 user_id」查，而不是逐个用户查</b>：后台列表一页 20 条，
 * 逐条查就是 20 × 4 = 80 次往返，运营点一次筛选要等好几秒。
 * 分组聚合一次查完，代价是 SQL 稍长，收益是 o(1) 次往返。
 * 调用方必须自己短路空集合（{@code IN ()} 是语法错，不要指望 {@code <foreach>} 兜住）。
 */
@Mapper
public interface AdminUserStatsMapper {

    /**
     * 后台用户分页列表（{@code GET /api/v1/admin/users}）。
     *
     * <p><b>只查端用户</b>（{@code user_type = 'END_USER'}）：管理员有自己的
     * {@code /admin/admins} 列表与角色体系，「用户管理」页里混进管理员会让
     * 运营误以为封禁管理员等于停用后台账号（实际不是同一个开关）。
     *
     * <p><b>套餐列来自 {@code subscription} 的当前生效行</b>，没有订阅时回落
     * {@code FREE}——这与 {@code PlanResolver#planCodeOf} 的口径完全一致。
     * 若这里改一处、那里改一处，迟早出现「列表显示 PRO、额度页显示 FREE」。
     * 用相关子查询而不是 LEFT JOIN：{@code ux_subscription_active} 保证
     * 同一用户至多一条 ACTIVE 订阅，子查询结果确定且不必去重。
     *
     * <p><b>{@code planCode} 过滤分两种</b>：{@code FREE} 是「没有生效订阅」
     * 这个<b>空集</b>，不是一条 {@code plan_code='FREE'} 的订阅行——注册时
     * 并不会写 subscription 行（见 {@code PlanResolver} 的兜底逻辑）。
     * 所以筛 FREE 必须写成 {@code NOT EXISTS}，否则永远查不出人。
     * 布尔参数由 service 算好传进来，避免在 XML 里做字符串比较
     * （OGNL 里 {@code planCode == 'FREE'} 的引号语义容易被误读）。
     *
     * <p>{@code keyword} 同时匹配邮箱与显示名：运营手上通常只有其中一样。
     * 用 {@code ILIKE} 而非 {@code lower(...) LIKE lower(...)}——本库已确认
     * 是 PG16，{@code ILIKE} 更直观。代价是没有 {@code pg_trgm} 索引
     * （该索引全库未建，见 RISK K5），所以这是「能搜但不快」，
     * 对运营级调用量可接受。
     */
    @Select("""
            <script>
            SELECT u.id AS id,
                   u.tenant_id AS tenant_id,
                   u.email AS email,
                   u.display_name AS display_name,
                   u.status AS status,
                   u.created_at AS created_at,
                   u.last_login_at AS last_login_at,
                   COALESCE((SELECT s.plan_code FROM subscription s
                              WHERE s.user_id = u.id
                                AND s.status = 'ACTIVE'
                                AND s.deleted_at IS NULL
                              LIMIT 1), 'FREE') AS plan_code
              FROM app_user u
             WHERE u.user_type = 'END_USER'
               AND u.deleted_at IS NULL
            <if test="keyword != null and keyword != ''">
               AND (u.email ILIKE '%' || #{keyword} || '%'
                    OR u.display_name ILIKE '%' || #{keyword} || '%')
            </if>
            <if test="status != null and status != ''">
               AND u.status = #{status}
            </if>
            <if test="freePlan">
               AND NOT EXISTS (SELECT 1 FROM subscription s2
                                WHERE s2.user_id = u.id
                                  AND s2.status = 'ACTIVE'
                                  AND s2.deleted_at IS NULL)
            </if>
            <if test="planCode != null and planCode != ''">
               AND EXISTS (SELECT 1 FROM subscription s3
                            WHERE s3.user_id = u.id
                              AND s3.status = 'ACTIVE'
                              AND s3.deleted_at IS NULL
                              AND s3.plan_code = #{planCode})
            </if>
             ORDER BY u.id DESC
             LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AdminUserListRow> listPage(@Param("keyword") String keyword,
                                    @Param("status") String status,
                                    @Param("planCode") String planCode,
                                    @Param("freePlan") boolean freePlan,
                                    @Param("limit") int limit,
                                    @Param("offset") long offset);

    /** 与 {@link #listPage} 完全同条件的总数（条件必须逐条重写，漏一条就会翻到空页）。 */
    @Select("""
            <script>
            SELECT COUNT(*)
              FROM app_user u
             WHERE u.user_type = 'END_USER'
               AND u.deleted_at IS NULL
            <if test="keyword != null and keyword != ''">
               AND (u.email ILIKE '%' || #{keyword} || '%'
                    OR u.display_name ILIKE '%' || #{keyword} || '%')
            </if>
            <if test="status != null and status != ''">
               AND u.status = #{status}
            </if>
            <if test="freePlan">
               AND NOT EXISTS (SELECT 1 FROM subscription s2
                                WHERE s2.user_id = u.id
                                  AND s2.status = 'ACTIVE'
                                  AND s2.deleted_at IS NULL)
            </if>
            <if test="planCode != null and planCode != ''">
               AND EXISTS (SELECT 1 FROM subscription s3
                            WHERE s3.user_id = u.id
                              AND s3.status = 'ACTIVE'
                              AND s3.deleted_at IS NULL
                              AND s3.plan_code = #{planCode})
            </if>
            </script>
            """)
    long countPage(@Param("keyword") String keyword,
                   @Param("status") String status,
                   @Param("planCode") String planCode,
                   @Param("freePlan") boolean freePlan);

    /**
     * 按 id 批量取端用户的租户与邮箱（注销申请列表、审计详情等跨表视图用）。
     *
     * <p>只取三列：这些视图要回答的是「这条记录属于谁」，不需要整行，
     * 更不该把 {@code password_hash} 捞进内存。
     *
     * <p>{@code deleted_at IS NULL} 与 {@code user_type='END_USER'} 都不加：
     * 注销完成后 {@code app_user} 行已被物理删除，本来就查不到；
     * 而历史审计里出现的可能是管理员 id，那也要能显示出名字。
     * 调用方拿不到就当「账号已不存在」，不做任何补造。
     */
    @Select("""
            <script>
            SELECT id AS id, tenant_id AS tenant_id, email AS email
              FROM app_user
             WHERE id IN
               <foreach collection="userIds" item="uid" open="(" separator="," close=")">
                 #{uid}
               </foreach>
            </script>
            """)
    List<AdminUserListRow> listBriefByIds(@Param("userIds") List<Long> userIds);

    /**
     * 批量统计每个用户的 Agent 数。
     *
     * <p>数<b>全部未删除</b>的 Agent，不只 {@code status='ACTIVE'}：后台要回答的是
     * 「这个账号里有多少个 Agent」，归档的也是资产。{@code AgentMapper#countActive}
     * 是给用户侧「还能建几个」用的，口径不同，不能复用。
     */
    @Select("""
            <script>
            SELECT user_id AS user_id, COUNT(*) AS stat_value
              FROM agent
             WHERE tenant_id = #{tenantId}
               AND deleted_at IS NULL
               AND user_id IN
               <foreach collection="userIds" item="uid" open="(" separator="," close=")">
                 #{uid}
               </foreach>
             GROUP BY user_id
            </script>
            """)
    List<UserStatRow> countAgents(@Param("tenantId") Long tenantId,
                                  @Param("userIds") List<Long> userIds);

    /**
     * 批量统计每个用户的消息条数。
     *
     * <p><b>必须经 {@code conversation} 反查用户</b>：{@code message} 表上<b>没有</b>
     * {@code user_id} 列，只有 {@code conversation_id} 与 {@code agent_id}。
     * 直接按 {@code agent_id} 数会把「用户已删除但消息还在」的部分算进去，
     * 也会漏掉会话被转移的边角情况；只有会话才是消息归属用户的唯一真相。
     *
     * <p><b>{@code m.tenant_id} 是硬条件，不是可选优化</b>：{@code message} 是按
     * {@code tenant_id} HASH 分区的父表，不带分区键会展开全部 16 个分区；
     * 带上之后一次查询只落一个分区。
     */
    @Select("""
            <script>
            SELECT c.user_id AS user_id, COUNT(*) AS stat_value
              FROM message m
              JOIN conversation c
                ON c.id = m.conversation_id
               AND c.tenant_id = m.tenant_id
             WHERE m.tenant_id = #{tenantId}
               AND m.deleted_at IS NULL
               AND c.user_id IN
               <foreach collection="userIds" item="uid" open="(" separator="," close=")">
                 #{uid}
               </foreach>
             GROUP BY c.user_id
            </script>
            """)
    List<UserStatRow> countMessages(@Param("tenantId") Long tenantId,
                                    @Param("userIds") List<Long> userIds);

    /**
     * 批量统计每个用户在某时间窗内的 token 用量。
     *
     * <p>{@code created_at} 的范围是<b>分区裁剪的前提</b>：{@code model_usage} 按
     * {@code created_at} RANGE 月分区（14 个预建分区 + DEFAULT），不给范围就会扫全部。
     *
     * <p>用 {@code total_tokens} 列而不是 {@code prompt + completion}：
     * 该列落库时就是两者之和（{@code NOT NULL DEFAULT 0}），上游未返回 usage 时
     * 也是按估算值写的；重算一遍只会在「上游返回值不勾稽」时算出与库不同的数。
     */
    @Select("""
            <script>
            SELECT user_id AS user_id, COALESCE(SUM(total_tokens), 0) AS stat_value
              FROM model_usage
             WHERE tenant_id = #{tenantId}
               AND created_at &gt;= #{from}
               AND created_at &lt; #{to}
               AND user_id IN
               <foreach collection="userIds" item="uid" open="(" separator="," close=")">
                 #{uid}
               </foreach>
             GROUP BY user_id
            </script>
            """)
    List<UserStatRow> sumTokens(@Param("tenantId") Long tenantId,
                                @Param("userIds") List<Long> userIds,
                                @Param("from") Instant from,
                                @Param("to") Instant to);

    /**
     * 每个用户最近时间窗内的错误码 TOP N。
     *
     * <p><b>为什么用窗口函数一次查完</b>：TOP N per group 用 {@code GROUP BY} +
     * 应用层截断会把全部 {@code error_code} 组合都捞回来（一个用户几十种错误码），
     * 而 {@code ROW_NUMBER() OVER (PARTITION BY user_id)} 让数据库直接只返回前 N 行。
     *
     * <p>{@code error_code IS NOT NULL AND <> ''} 两个条件都要：列可空，
     * 而历史写入方在成功调用上写的是空串而不是 NULL（{@code MessageMapper} 的
     * 早期版本），只判 {@code IS NOT NULL} 会让空串占据一个「错误码」名额。
     *
     * <p>{@code ORDER BY COUNT(*) DESC, error_code}：并列时按码值定序，
     * 保证同一份数据两次查询返回同样的顺序——否则前端每次刷新看到的
     * 「最近错误码」顺序都会变，像是数据在抖。
     */
    @Select("""
            <script>
            SELECT user_id AS user_id, error_code AS code, cnt AS count
              FROM (
                SELECT user_id,
                       error_code,
                       COUNT(*) AS cnt,
                       ROW_NUMBER() OVER (PARTITION BY user_id
                                          ORDER BY COUNT(*) DESC, error_code) AS rn
                  FROM model_usage
                 WHERE tenant_id = #{tenantId}
                   AND created_at &gt;= #{from}
                   AND created_at &lt; #{to}
                   AND error_code IS NOT NULL
                   AND error_code &lt;&gt; ''
                   AND user_id IN
                   <foreach collection="userIds" item="uid" open="(" separator="," close=")">
                     #{uid}
                   </foreach>
                 GROUP BY user_id, error_code
              ) ranked
             WHERE rn &lt;= #{perUser}
             ORDER BY user_id ASC, cnt DESC, code ASC
            </script>
            """)
    List<ErrorCountRow> listRecentErrorCodes(@Param("tenantId") Long tenantId,
                                             @Param("userIds") List<Long> userIds,
                                             @Param("from") Instant from,
                                             @Param("to") Instant to,
                                             @Param("perUser") int perUser);
}
