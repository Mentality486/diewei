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
