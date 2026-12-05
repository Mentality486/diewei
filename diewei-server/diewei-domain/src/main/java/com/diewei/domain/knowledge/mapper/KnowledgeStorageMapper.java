package com.diewei.domain.knowledge.mapper;

import com.diewei.domain.knowledge.model.KnowledgeStorageRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 后台知识库存储概览（只读聚合，不返回任何正文）。
 *
 * <p><b>连 SQL 里都不 SELECT 正文列</b>：安全红线是「后台不得读用户正文」，
 * 而「读出来不返回」与「根本不读」在审计上的性质不同——后者不怕将来
 * 有人给 DTO 加个字段就把内容漏出去（ARCHITECTURE §8.2 / AR-07）。
 *
 * <p>{@code agent_id} 通过 {@code knowledge_space.agent_id} 带出来，
 * 后台按 Agent 维度看谁的库最占空间。
 */
@Mapper
public interface KnowledgeStorageMapper {

    /**
     * 按空间列存储用量，实时聚合文档与块。
     *
     * <p>{@code tenantId} 为 null 表示所有租户（只有后台会这么传）。
     * 用 {@code LEFT JOIN}：刚建好还没文档的空间也要出现在列表里（用量 0），
     * 否则运维会以为该空间不存在。
     */
    @Select("""
            <script>
            SELECT s.id AS space_id,
                   s.name AS space_name,
                   s.agent_id AS agent_id,
                   s.tenant_id AS tenant_id,
                   count(d.id) AS doc_count,
                   coalesce(sum(d.chunk_count), 0) AS chunk_count,
                   coalesce(sum(d.file_size), 0) AS total_bytes,
                   s.updated_at AS updated_at
              FROM knowledge_space s
              LEFT JOIN knowledge_document d
                     ON d.space_id = s.id AND d.tenant_id = s.tenant_id AND d.deleted_at IS NULL
             WHERE s.deleted_at IS NULL
            <if test="tenantId != null"> AND s.tenant_id = #{tenantId} </if>
            <if test="agentId != null"> AND s.agent_id = #{agentId} </if>
             GROUP BY s.id, s.name, s.agent_id, s.tenant_id, s.updated_at
             ORDER BY total_bytes DESC, s.id ASC
             LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<KnowledgeStorageRow> page(@Param("tenantId") Long tenantId,
                                   @Param("agentId") Long agentId,
                                   @Param("limit") int limit,
                                   @Param("offset") long offset);

    /** 配套计数（同条件）。 */
    @Select("""
            <script>
            SELECT count(*) FROM knowledge_space s
             WHERE s.deleted_at IS NULL
            <if test="tenantId != null"> AND s.tenant_id = #{tenantId} </if>
            <if test="agentId != null"> AND s.agent_id = #{agentId} </if>
            </script>
            """)
    long count(@Param("tenantId") Long tenantId, @Param("agentId") Long agentId);
}
