package com.diewei.domain.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.system.entity.AuditLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

/**
 * 审计日志 Mapper（只插入）。
 *
 * <p>表上有 {@code trg_audit_log_append_only} 触发器，UPDATE/DELETE 会被库拒绝，
 * 所以这里也不提供对应方法。
 *
 * <p><b>读取为什么是手写 SQL 而不是 {@code selectPage}</b>：这张表按
 * {@code created_at} 做 RANGE 分区（14 个历史月分区 + {@code _default}），
 * 用 {@code QueryWrapper} 拼出来的查询容易漏掉时间范围条件，一旦漏了就是全分区扫描。
 * 手写 SQL 把这个范围变成必填参数，让「忘了带时间窗」在编译期就通不过。
 */
@Mapper
public interface AuditLogMapper extends BaseMapper<AuditLog> {

    // ------------------------------------------------------------------
    // 第 9 批（后台接口）新增。
    // ------------------------------------------------------------------

    /**
     * 后台审计日志分页列表（{@code GET /api/v1/admin/audit-logs}）。
     *
     * <p><b>{@code from} / {@code to} 不接受 null</b>：分区裁剪依赖
     * {@code created_at} 的常量范围，缺省值由 service 层补（默认最近 7 天），
     * 而不是在这里兜「没有范围就不加条件」——那等于允许全分区扫描。
     *
     * <p>时间用半开区间 {@code [from, to)}：闭合区间在「to 恰好等于某条记录的
     * 毫秒时间戳」时会把边界记录重复算进相邻两个时间窗，运维对账时最难解释的就是
     * 「这两个窗口加起来比总数多一条」。
     *
     * <p>{@code detail} 用 {@code detail::text AS detail} 读：jsonb 列直接读会拿到
     * {@code PGobject}，实体上的 {@code JsonbStringTypeHandler} 虽然能处理，
     * 但列表页只需要判断「有没有额外细节」，读成文本更省一次类型协商。
     *
     * <p>不带 {@code deleted_at IS NULL}：审计表<b>没有 deleted_at 列</b>
     * （append-only，永不软删），写上会直接报列不存在。
     */
    @Select("""
            <script>
            SELECT id, tenant_id, actor_type, actor_id, actor_name, action,
                   resource_type, resource_id, result, reason,
                   detail::text AS detail, ip_address::text AS ip_address,
                   user_agent, request_id, created_at
            FROM audit_log
            WHERE created_at &gt;= #{from} AND created_at &lt; #{to}
            <if test="actorType != null and actorType != ''">
              AND actor_type = #{actorType}
            </if>
            <if test="actorId != null">
              AND actor_id = #{actorId}
            </if>
            <if test="action != null and action != ''">
              AND action = #{action}
            </if>
            <if test="resourceType != null and resourceType != ''">
              AND resource_type = #{resourceType}
            </if>
            <if test="result != null and result != ''">
              AND result = #{result}
            </if>
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AuditLog> listPage(@Param("actorType") String actorType,
                            @Param("actorId") Long actorId,
                            @Param("action") String action,
                            @Param("resourceType") String resourceType,
                            @Param("result") String result,
                            @Param("from") Instant from,
                            @Param("to") Instant to,
                            @Param("limit") int limit,
                            @Param("offset") long offset);

    /** 与 {@link #listPage} 同条件的总数。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM audit_log
            WHERE created_at &gt;= #{from} AND created_at &lt; #{to}
            <if test="actorType != null and actorType != ''">
              AND actor_type = #{actorType}
            </if>
            <if test="actorId != null">
              AND actor_id = #{actorId}
            </if>
            <if test="action != null and action != ''">
              AND action = #{action}
            </if>
            <if test="resourceType != null and resourceType != ''">
              AND resource_type = #{resourceType}
            </if>
            <if test="result != null and result != ''">
              AND result = #{result}
            </if>
            </script>
            """)
    long countPage(@Param("actorType") String actorType,
                   @Param("actorId") Long actorId,
                   @Param("action") String action,
                   @Param("resourceType") String resourceType,
                   @Param("result") String result,
                   @Param("from") Instant from,
                   @Param("to") Instant to);

    /**
     * 按 id 取一条审计日志（{@code GET /api/v1/admin/audit-logs/{id}} 的详情用）。
     *
     * <p><b>必须同时给 {@code createdAt}</b>，因为它不是「优化」而是正确性问题：
     * 主键是 {@code (id, created_at)} 复合键（分区表要求分区键进主键），
     * 单靠 {@code id} 无法定位到分区，PG 只能展开全部分区逐个查。
     * 后台详情页在列表里已经拿到了整行（含 {@code createdAt}），
     * 把它一路带过来是最省事也最快的做法。
     *
     * <p>相比之下 {@link #findByIdAnyPartition} 会在没有时间信息时兜底，
     * 代价是全分区扫描——只留给审计导出这类一次性操作，别放进列表的循环里。
     */
    @Select("""
            SELECT id, tenant_id, actor_type, actor_id, actor_name, action,
                   resource_type, resource_id, result, reason,
                   detail::text AS detail, ip_address::text AS ip_address,
                   user_agent, request_id, created_at
            FROM audit_log
            WHERE id = #{id} AND created_at = #{createdAt}
            """)
    AuditLog findByIdAndCreatedAt(@Param("id") Long id, @Param("createdAt") Instant createdAt);

    /**
     * 只知道 id 时的兜底查询（跨全部分区）。
     *
     * <p>仅供审计导出、人工按 id 核对等低频操作使用。<b>不要在分页循环里调用</b>：
     * 每调一次就是一次 15 分区的展开扫描，几十条就能把后台页面拖到超时。
     */
    @Select("""
            SELECT id, tenant_id, actor_type, actor_id, actor_name, action,
                   resource_type, resource_id, result, reason,
                   detail::text AS detail, ip_address::text AS ip_address,
                   user_agent, request_id, created_at
            FROM audit_log
            WHERE id = #{id}
            ORDER BY created_at DESC
            LIMIT 1
            """)
    AuditLog findByIdAnyPartition(@Param("id") Long id);
}
