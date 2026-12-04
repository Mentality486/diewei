package com.diewei.domain.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.agent.entity.Agent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * Agent 主体 Mapper。
 *
 * <p>所有查询都显式带 {@code tenant_id} 与 {@code deleted_at IS NULL}：
 * MyBatis-Plus 的 {@code @TableLogic} 只作用于它自己生成的语句，手写 SQL 不受它保护。
 * 租户条件一律来自认证上下文，不来自请求参数（AGENTS.md §6）。
 */
@Mapper
public interface AgentMapper extends BaseMapper<Agent> {

    /**
     * 按 id 查「属于这个用户」的 Agent。
     *
     * <p>用 {@code tenantId + userId} 双条件而不是只查 id 再比对：让越权在 SQL 层就
     * 查不到，而不是查到了再在 Java 里判。返回 null 时调用方统一抛 1202
     * （契约要求越权与不存在都返回「Agent 不存在」，不泄露存在性）。
     */
    @Select("""
            SELECT * FROM agent
            WHERE id = #{id}
              AND tenant_id = #{tenantId}
              AND user_id = #{userId}
              AND deleted_at IS NULL
            """)
    Agent findOwned(@Param("id") Long id, @Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /**
     * 列出用户的 Agent。
     *
     * <p>{@code status} 为 null 时返回全部非 DELETED（契约 :483 原文「不传返回全部非 DELETED」）。
     * 注意 DELETED 的判断用 {@code status <> 'DELETED'} 而不是 {@code deleted_at IS NULL}——
     * 软删时两者都会被写，但历史数据里可能存在只改 status 没写 deleted_at 的行，
     * 两条一起判才严谨。
     */
    @Select("""
            <script>
            SELECT * FROM agent
            WHERE tenant_id = #{tenantId}
              AND user_id = #{userId}
              AND deleted_at IS NULL
              AND status &lt;&gt; 'DELETED'
            <if test="status != null">
              AND status = #{status}
            </if>
            ORDER BY is_default DESC, last_active_at DESC NULLS LAST, created_at DESC
            </script>
            """)
    List<Agent> listOfUser(@Param("tenantId") Long tenantId,
                           @Param("userId") Long userId,
                           @Param("status") String status);

    /**
     * 统计「占用配额」的 Agent 数。
     *
     * <p>只数 {@code ACTIVE}：归档的 Agent 不占 {@code agent_limit}，否则用户归档
     * 一个就再也建不了新的，而契约 :583 明确「restore 时如果超上限才报 1201」——
     * 言下之意是归档本身应当腾出名额。
     */
    @Select("""
            SELECT count(*) FROM agent
            WHERE tenant_id = #{tenantId}
              AND user_id = #{userId}
              AND status = 'ACTIVE'
              AND deleted_at IS NULL
            """)
    long countActive(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /**
     * 把「同一用户的 Agent 创建/恢复」串行化（第 5 批补，针对第 3 批遗留②）。
     *
     * <p><b>为什么需要它</b>：契约 {@code api_endpoints.py:322} 的 {@code POST /agents}
     * 幂等声明写着「同一租户 ACTIVE Agent 唯一部分索引（双保险，防并发重复创建）」，
     * 但 DDL 里从来没有这条索引——{@code V2} 只建了 {@code ux_agent_user_name} 与
     * {@code ux_agent_user_default}。于是 {@code countActive} 与 {@code insert} 之间
     * 存在窗口：两个并发请求都读到 {@code current=0}，都判定未超限，都插入成功，
     * 建出 2 个 ACTIVE Agent 而 {@code agent_limit=1}。
     *
     * <p><b>为什么用 advisory lock 而不是补那条唯一索引</b>：
     * 唯一索引一旦建上，就永久把「每个用户只能有 1 个 ACTIVE Agent」写死进 schema；
     * 而 {@code subscription_plan.agent_limit} 是配置项（组织租户未来可 >1），
     * 索引会让「把 limit 调到 5」这件事在数据库层直接失败。加锁只串行化判定，
     * 上限仍然由套餐决定，语义没有跑偏。
     *
     * <p><b>为什么是 {@code xact} 而不是 session 级</b>：事务级锁在 commit/rollback 时
     * 由 PG 自动释放，不需要 {@code try/finally} 兜底——漏放一次就会把这个用户
     * 永久堵死在创建接口上，而那种缺陷在压测里才暴露。
     *
     * <p>锁的键用 {@code hashtextextended(text, 0)} 取 64 位哈希：{@code pg_advisory_xact_lock}
     * 只有 {@code (bigint)} 与 {@code (int,int)} 两种签名，直接传两个 BIGINT 会没有匹配函数。
     * 加 {@code tenant} 前缀是为了让不同租户的同一 userId 不互相阻塞。
     */
    @Select("""
            SELECT 1 FROM pg_advisory_xact_lock(
                hashtextextended('diewei:agent:' || #{tenantId} || ':' || #{userId}, 0))
            """)
    Integer lockUserScope(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /**
     * 改基本信息（名字 / 简介 / 头像），只写真正要改的列。
     *
     * <p><b>为什么不复用 {@code updateById}</b>：实测炸点是
     * {@code PATCH /agents/{id}} 传 {@code avatarMediaId: null}（清空头像）时返回
     * 1007，日志里是
     * {@code PSQLException: ERROR: syntax error at or near "WHERE" [Position: 17]}。
     * 原因是 MyBatis-Plus 的默认 {@code updateStrategy = NOT_NULL} 会把 null 字段
     * 整列跳过，而 {@code Agent.updatedAt} 又标了 {@code updateStrategy = NEVER}——
     * 「只清头像」的 patch 对象里没有任何一列被写进 SET，生成的 SQL 就退化成
     * {@code UPDATE agent SET  WHERE id = ?}。
     * 只要允许「把某一列改成 NULL」，{@code updateById} 就必然踩这个坑（清空简介同理），
     * 所以这里手写：每个可选列都配一个显式的「清空」开关，
     * 且 {@code updated_at} 无条件在 SET 里，保证 SET 子句永不为空。
     *
     * <p>条件带 {@code tenant_id + user_id}：与 {@code findOwned} 同口径，
     * 越权改不动任何行（而不是改完再判）。
     *
     * <p>为什么不是拆成「改资料」「改头像」两条 SQL：服务层没有事务，
     * 两条 UPDATE 之间失败会留下「名字改了、头像没改」的半个状态。
     * 一条语句做到边界的原子性，不需要额外引入事务。
     */
    @Update("""
            <script>
            UPDATE agent
            <set>
              <if test="name != null">name = #{name},</if>
              <if test="shortIntro != null">short_intro = #{shortIntro},</if>
              <if test="clearShortIntro">short_intro = NULL,</if>
              <if test="avatarMediaId != null">avatar_media_id = #{avatarMediaId},</if>
              <if test="clearAvatar">avatar_media_id = NULL,</if>
              updated_at = #{now}
            </set>
            WHERE id = #{id}
              AND tenant_id = #{tenantId}
              AND user_id = #{userId}
              AND deleted_at IS NULL
            </script>
            """)
    int updateProfile(@Param("id") Long id,
                      @Param("tenantId") Long tenantId,
                      @Param("userId") Long userId,
                      @Param("name") String name,
                      @Param("shortIntro") String shortIntro,
                      @Param("clearShortIntro") boolean clearShortIntro,
                      @Param("avatarMediaId") Long avatarMediaId,
                      @Param("clearAvatar") boolean clearAvatar,
                      @Param("now") Instant now);

    /** 清除该用户当前的默认标记。设新默认前必须先调，否则撞 {@code ux_agent_user_default}。 */
    @Update("""
            UPDATE agent SET is_default = FALSE, updated_at = #{now}
            WHERE tenant_id = #{tenantId}
              AND user_id = #{userId}
              AND is_default = TRUE
              AND deleted_at IS NULL
            """)
    int clearDefault(@Param("tenantId") Long tenantId, @Param("userId") Long userId, @Param("now") Instant now);

    /** 软删：同时置 {@code status='DELETED'} 与 {@code deleted_at}，两者保持一致。 */
    @Update("""
            UPDATE agent SET status = 'DELETED', deleted_at = #{now}, updated_at = #{now}
            WHERE id = #{id} AND deleted_at IS NULL
            """)
    int softDelete(@Param("id") Long id, @Param("now") Instant now);

    /** 状态迁移（归档 / 恢复）。调用方负责先校验合法性。 */
    @Update("""
            UPDATE agent SET status = #{status}, updated_at = #{now}
            WHERE id = #{id} AND deleted_at IS NULL
            """)
    int updateStatus(@Param("id") Long id, @Param("status") String status, @Param("now") Instant now);

    /** 刷新最后活跃时间。对话落库时调用。 */
    @Update("""
            UPDATE agent SET last_active_at = #{now}, updated_at = #{now}
            WHERE id = #{id} AND deleted_at IS NULL
            """)
    int touchActive(@Param("id") Long id, @Param("now") Instant now);
}
