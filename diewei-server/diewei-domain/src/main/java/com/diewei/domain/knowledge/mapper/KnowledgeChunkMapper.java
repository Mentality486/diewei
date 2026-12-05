package com.diewei.domain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.knowledge.entity.KnowledgeChunk;
import com.diewei.domain.knowledge.model.KnowledgeSearchRow;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 文档切块访问：游标分页与两路检索（向量 + 关键词）。
 *
 * <p><b>向量检索的三个必要条件</b>（照抄 {@code AgentMemoryMapper.searchByVector} 的口径）：
 * <ol>
 *   <li>相似度必须写成 {@code 1 - (embedding <=> $1)}，距离算子 {@code <=>} 是余弦距离，
 *       值域 0~2，转成相似度后 0~1；</li>
 *   <li>必须带 {@code e.embedding IS NOT NULL}——没有向量的行会让距离运算返回 null，
 *       而 {@code ORDER BY null DESC} 在 PG 里把 null 当最大值，结果是「没向量的行排在
 *       最相关的前面」，返回的全是 null 分数；</li>
 *   <li>必须带 {@code tenant_id + space_id}（AC-SEC-01：检索越权等于数据泄露）。</li>
 * </ol>
 *
 * <p><b>关键词一路为什么是 ILIKE 而不是 tsvector</b>（D-100）：本库没有
 * {@code zhparser} / {@code pg_jieba}，{@code to_tsvector('simple', '中文')} 会把
 * 整句当一个词元，中文检索基本失效；而 {@code ilike '%词%'} 至少能命中子串。
 * 代价是没有词根/停用词处理，且无法走索引——所以它只用来在向量排序后
 * 做一次加权融合（权重 0.3），不承担主检索职责。
 */
@Mapper
public interface KnowledgeChunkMapper extends BaseMapper<KnowledgeChunk> {

    /** 一篇文档的全部块（重新索引前先清空用）。 */
    @Select("""
            SELECT * FROM knowledge_chunk
             WHERE document_id = #{documentId} AND tenant_id = #{tenantId} AND deleted_at IS NULL
             ORDER BY chunk_index ASC
            """)
    List<KnowledgeChunk> listByDocument(@Param("tenantId") Long tenantId,
                                        @Param("documentId") Long documentId);

    @Select("""
            SELECT count(*) FROM knowledge_chunk
             WHERE document_id = #{documentId} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    long countByDocument(@Param("tenantId") Long tenantId,
                         @Param("documentId") Long documentId);

    /** 一篇文档的 token 总数（写回 {@code knowledge_document.token_count}）。 */
    @Select("""
            SELECT coalesce(sum(token_count), 0) FROM knowledge_chunk
             WHERE document_id = #{documentId} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    long sumTokensByDocument(@Param("tenantId") Long tenantId,
                             @Param("documentId") Long documentId);

    /**
     * 软删一篇文档的全部块。
     *
     * <p>不走 {@code ON DELETE CASCADE}：那条约束只在<b>物理</b>删除文档行时生效，
     * 而这套系统里文档永远是软删。同一个坑在记忆域已经踩过
     * （{@code MemorySourceMapper.softDeleteByMemories}）。
     */
    @Update("""
            UPDATE knowledge_chunk
               SET deleted_at = now(), updated_at = now()
             WHERE document_id = #{documentId} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int softDeleteByDocument(@Param("tenantId") Long tenantId,
                             @Param("documentId") Long documentId);

    /** 硬删（重新索引前清场：块与向量都不可复用，且旧块留着会占唯一索引）。 */
    @Delete("""
            DELETE FROM knowledge_chunk
             WHERE document_id = #{documentId} AND tenant_id = #{tenantId}
            """)
    int hardDeleteByDocument(@Param("tenantId") Long tenantId,
                             @Param("documentId") Long documentId);

    /**
     * 向量检索：按余弦相似度取 top-k。
     *
     * <p>返回 {@link KnowledgeSearchRow}（投影，不是实体）——命中行需要文档名与分数。
     */
    @Select("""
            SELECT c.id AS chunk_id,
                   c.document_id AS document_id,
                   d.file_name AS document_name,
                   c.content AS content,
                   c.page_from AS page_from,
                   c.page_to AS page_to,
                   c.heading_path AS heading_path,
                   (1 - (e.embedding <=> CAST(#{embedding} AS halfvec))) AS score
              FROM knowledge_embedding e
              JOIN knowledge_chunk c ON c.id = e.chunk_id AND c.deleted_at IS NULL
              JOIN knowledge_document d ON d.id = c.document_id AND d.deleted_at IS NULL
             WHERE e.tenant_id = #{tenantId}
               AND e.space_id = #{spaceId}
               AND e.embedding IS NOT NULL
               AND e.deleted_at IS NULL
               AND d.status = 'READY'
             ORDER BY e.embedding <=> CAST(#{embedding} AS halfvec) ASC
             LIMIT #{limit}
            """)
    List<KnowledgeSearchRow> searchByVector(@Param("tenantId") Long tenantId,
                                            @Param("spaceId") Long spaceId,
                                            @Param("embedding") String embedding,
                                            @Param("limit") int limit);

    /**
     * 关键词检索：子串匹配，按「命中位置越靠前越相关」粗排。
     *
     * <p>{@code strpos} 返回 1 表示在开头命中，比 {@code LIKE} 只能判真假更有信息量：
     * 标题里的词比正文深处的词更相关。分数统一归到 0~1（1 = 开头命中）。
     */
    @Select("""
            SELECT c.id AS chunk_id,
                   c.document_id AS document_id,
                   d.file_name AS document_name,
                   c.content AS content,
                   c.page_from AS page_from,
                   c.page_to AS page_to,
                   c.heading_path AS heading_path,
                   CASE WHEN strpos(lower(c.content), lower(#{query})) > 0
                        THEN 1.0 / (1.0 + (strpos(lower(c.content), lower(#{query})) - 1) / 200.0)
                        ELSE 0.0 END AS score
              FROM knowledge_chunk c
              JOIN knowledge_document d ON d.id = c.document_id AND d.deleted_at IS NULL
             WHERE c.tenant_id = #{tenantId}
               AND c.space_id = #{spaceId}
               AND c.deleted_at IS NULL
               AND d.status = 'READY'
               AND lower(c.content) LIKE '%' || lower(#{query}) || '%'
             ORDER BY score DESC, c.id ASC
             LIMIT #{limit}
            """)
    List<KnowledgeSearchRow> searchByKeyword(@Param("tenantId") Long tenantId,
                                             @Param("spaceId") Long spaceId,
                                             @Param("query") String query,
                                             @Param("limit") int limit);
}
