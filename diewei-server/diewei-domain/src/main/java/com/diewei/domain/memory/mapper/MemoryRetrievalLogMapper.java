package com.diewei.domain.memory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.memory.entity.MemoryRetrievalLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 检索日志访问（只写与按需读，无业务路径依赖它）。 */
@Mapper
public interface MemoryRetrievalLogMapper extends BaseMapper<MemoryRetrievalLog> {

    /**
     * 写入一条检索日志，含 {@code selected_memory_ids}（{@code BIGINT[]}）。
     *
     * <p>数组列不走实体：MyBatis 没有 {@code Long[]} → {@code bigint[]} 的内置映射，
     * 传 {@code {1,2,3}} 文本再用 {@code CAST(... AS bigint[])} 是唯一稳的写法。
     * 空列表要传 {@code {}}（PG 空数组字面量），不能传 null——列是 {@code NOT NULL DEFAULT '{}'}。
     */
    @Insert("""
            INSERT INTO memory_retrieval_log
                (tenant_id, agent_id, conversation_id, request_id, query_text, query_embedding_model,
                 candidate_count, selected_count, selected_memory_ids, top_score, latency_ms)
            VALUES
                (#{tenantId}, #{agentId}, #{conversationId}, #{requestId}, #{queryText}, #{embeddingModel},
                 #{candidateCount}, #{selectedCount}, CAST(#{selectedIds} AS bigint[]), #{topScore}, #{latencyMs})
            """)
    int insertLog(@Param("tenantId") Long tenantId,
                  @Param("agentId") Long agentId,
                  @Param("conversationId") Long conversationId,
                  @Param("requestId") String requestId,
                  @Param("queryText") String queryText,
                  @Param("embeddingModel") String embeddingModel,
                  @Param("candidateCount") int candidateCount,
                  @Param("selectedCount") int selectedCount,
                  @Param("selectedIds") String selectedIds,
                  @Param("topScore") java.math.BigDecimal topScore,
                  @Param("latencyMs") Integer latencyMs);
}
