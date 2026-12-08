package com.diewei.domain.system.mapper;

import com.diewei.domain.system.entity.AuditLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

/**
 * 后台审计检索（第 9 批）：在 {@link AuditLogMapper} 的筛选条件之外再支持关键词。
 *
 * <p><b>为什么不直接改 {@code AuditLogMapper}</b>：那个文件属于基础层分片的写入范围，
 * 本批并行开发时改它必然互相覆盖。这里新建一个只做「后台检索」的 Mapper，
 * 职责也更清楚——{@code AuditLogMapper} 的读者是各业务审计写入点（只 insert），
 * 本类唯一的读者是后台审计页。
 *
 * <p><b>为什么关键词不能靠内存过滤补齐</b>：分页必须发生在过滤<b>之后</b>。
 * 先取一页 20 条再在内存里筛关键词，会出现「这一页全被筛掉、下一页才有命中」，
 * 甚至「明明有 37 条命中，翻页却只能看到 3 条」。所以关键词必须进 SQL。
 *
 * <p><b>关键词只搜「结构化元数据列」</b>：{@code action / resource_type / actor_name /
 * reason / request_id}。刻意<b>不</b>搜 {@code detail}——那是 JSONB，里面理论上不该有
 * 正文（写入方负责），但真搜起来就等于给后台开了一条「拿关键词试探正文」的路
 * （「搜『病历』看有没有命中」本身就是信息泄露）。
 *
 * <p><b>时间范围是必填参数而不是可选条件</b>：本表按 {@code created_at} 做 RANGE 月分区，
 * 没有范围就是 15 个分区全扫。默认值由 service 补（最近 7 天）。
 */
@Mapper
public interface AdminAuditSearchMapper {

    /**
     * 后台审计分页列表。
     *
     * <p>{@code detail::text AS detail}、{@code ip_address::text AS ip_address}：
     * jsonb 与 inet 直接读会拿到 {@code PGobject}，实体上的 TypeHandler 虽然能处理，
     * 但这里是一条手写 {@code @Select}，显式转文本最省事也最不会出意外。
     *
     * <p>不带 {@code deleted_at IS NULL}：审计表<b>没有</b>该列（append-only，永不软删），
     * 写上会直接报「列不存在」。
     *
     * <p>时间用半开区间 {@code [from, to)}：闭合区间在「to 恰好等于某条记录的毫秒时刻」时
     * 会让那条记录同时落进相邻两个时间窗，运维对账时最难解释的就是
     * 「这两个窗口加起来比总数多一条」。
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
            <if test="keyword != null and keyword != ''">
               AND (action ILIKE '%' || #{keyword} || '%'
                    OR resource_type ILIKE '%' || #{keyword} || '%'
                    OR actor_name ILIKE '%' || #{keyword} || '%'
                    OR reason ILIKE '%' || #{keyword} || '%'
                    OR request_id = #{keyword})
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
                            @Param("keyword") String keyword,
                            @Param("from") Instant from,
                            @Param("to") Instant to,
                            @Param("limit") int limit,
                            @Param("offset") long offset);

    /** 与 {@link #listPage} 完全同条件的总数（条件必须逐条重写，漏一条就会翻到空页）。 */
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
            <if test="keyword != null and keyword != ''">
               AND (action ILIKE '%' || #{keyword} || '%'
                    OR resource_type ILIKE '%' || #{keyword} || '%'
                    OR actor_name ILIKE '%' || #{keyword} || '%'
                    OR reason ILIKE '%' || #{keyword} || '%'
                    OR request_id = #{keyword})
            </if>
            </script>
            """)
    long countPage(@Param("actorType") String actorType,
                   @Param("actorId") Long actorId,
                   @Param("action") String action,
                   @Param("resourceType") String resourceType,
                   @Param("result") String result,
                   @Param("keyword") String keyword,
                   @Param("from") Instant from,
                   @Param("to") Instant to);

    /**
     * 按 id 取一条（跨全部分区）。
     *
     * <p>详情接口只有 id，没有 {@code createdAt}，因此拿不到分区裁剪的机会，
     * 只能走 {@code ORDER BY created_at DESC LIMIT 1} 的全分区扫描。
     * 这是可接受的：审计详情是人工一条条点开的低频操作，不是列表循环里的查询。
     *
     * <p>{@code user_agent} 一并取回：契约的 {@code AuditLogDetailDto} 有该字段，
     * 而列表接口不返回它（列表页列已经够宽了），所以必须在这里单独带出来。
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
