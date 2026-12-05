package com.diewei.domain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.knowledge.entity.KnowledgeSpace;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 知识空间访问。
 *
 * <p>所有查询都带 {@code tenant_id}（来自登录态，绝不来自参数），
 * 且都带 {@code deleted_at IS NULL}——手写 SQL 不吃 {@code @TableLogic}，
 * 漏写这一句会让软删的空间重新出现在列表里。
 */
@Mapper
public interface KnowledgeSpaceMapper extends BaseMapper<KnowledgeSpace> {

    /** 按 Agent 列出空间（契约：不分页，按创建时间正序）。 */
    @Select("""
            SELECT * FROM knowledge_space
             WHERE tenant_id = #{tenantId}
               AND agent_id = #{agentId}
               AND deleted_at IS NULL
             ORDER BY id ASC
            """)
    List<KnowledgeSpace> listByAgent(@Param("tenantId") Long tenantId,
                                     @Param("agentId") Long agentId);

    /** 取一个空间并校验租户（跨租户一律返回 null，由服务层转 404）。 */
    @Select("""
            SELECT * FROM knowledge_space
             WHERE id = #{id}
               AND tenant_id = #{tenantId}
               AND deleted_at IS NULL
            """)
    KnowledgeSpace findOwned(@Param("tenantId") Long tenantId,
                             @Param("id") Long id);

    /**
     * 文档增删时增量维护计数。
     *
     * <p>用 {@code GREATEST(..., 0)} 兜底：并发删除可能让计数在某一瞬间被减到负数，
     * 而负数的 {@code doc_count} 会让前端显示「-1 个文档」，比显示 0 更糟。
     */
    @Select("""
            UPDATE knowledge_space
               SET doc_count = GREATEST(doc_count + #{docDelta}, 0),
                   chunk_count = GREATEST(chunk_count + #{chunkDelta}, 0),
                   total_bytes = GREATEST(total_bytes + #{bytesDelta}, 0),
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            RETURNING id
            """)
    Long bumpCounters(@Param("tenantId") Long tenantId,
                      @Param("id") Long id,
                      @Param("docDelta") int docDelta,
                      @Param("chunkDelta") int chunkDelta,
                      @Param("bytesDelta") long bytesDelta);

    /**
     * 软删空间（写 {@code status} 与 {@code deleted_at} 两列）。
     *
     * <p><b>为什么不直接 {@code updateById(space)}</b>：实体上的 {@code deletedAt} 标了
     * {@code @TableLogic}，MyBatis-Plus 会把这一列当成逻辑删除标记特殊处理——
     * 实测结果是「服务里明明 {@code setDeletedAt(now())} 了，库里这一列还是 NULL」，
     * 空间看起来删了（列表查不到）却又没删（唯一索引仍占用、后台仍能按 id 取到），
     * 是个只在真跑一遍才看得见的坑。这里用显式 SQL 把「写哪几列」钉死。
     */
    @Update("""
            UPDATE knowledge_space
               SET status = 'DELETED', deleted_at = now(), updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int softDelete(@Param("tenantId") Long tenantId, @Param("id") Long id);
}
