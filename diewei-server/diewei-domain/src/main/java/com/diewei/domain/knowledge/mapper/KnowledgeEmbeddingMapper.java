package com.diewei.domain.knowledge.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 块向量访问（{@code knowledge_embedding}，V3:398）。
 *
 * <p><b>为什么这里没有实体类</b>：与 {@code agent_memory.embedding} 同一个理由——
 * {@code halfvec(1536)} 没有对应 JDBC 类型，MyBatis 映射不了。该表的其余列
 * （id/tenant_id/space_id/document_id/chunk_id/embedding_model/dim）都只服务检索，
 * 没有任何「读一行出来展示」的用例，所以整张表只用手写 SQL 访问，
 * 为一个纯技术表造实体 + getter/setter 只会给人「它可读」的错觉。
 *
 * <p><b>向量参数一律以文本形态传入</b>（{@code "[0.1,0.2,...]"}），在 SQL 里
 * {@code CAST(#{embedding} AS halfvec)}。这样做而不是用 pgvector 的 Java 类型：
 * 项目已有的 {@code AgentMemoryMapper} 就是这么写的，两条路径必须一致，
 * 否则同一个向量在两处会得到不同的精度舍入。
 */
@Mapper
public interface KnowledgeEmbeddingMapper {

    /** 写一条块向量。返回受影响行数。 */
    @Insert("""
            INSERT INTO knowledge_embedding
                (tenant_id, space_id, document_id, chunk_id, embedding, embedding_model, dim)
            VALUES (#{tenantId}, #{spaceId}, #{documentId}, #{chunkId},
                    CAST(#{embedding} AS halfvec), #{embeddingModel}, #{dim})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insert(EmbeddingRow row);

    @Select("""
            SELECT count(*) FROM knowledge_embedding
             WHERE document_id = #{documentId} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    long countByDocument(@Param("tenantId") Long tenantId,
                         @Param("documentId") Long documentId);

    /** 重新索引前清场：旧向量与旧块一一对应，留着会撞 {@code ux_knowledge_embedding_chunk}。 */
    @Delete("""
            DELETE FROM knowledge_embedding
             WHERE document_id = #{documentId} AND tenant_id = #{tenantId}
            """)
    int hardDeleteByDocument(@Param("tenantId") Long tenantId,
                             @Param("documentId") Long documentId);

    /**
     * 软删（文档删除时调用；块与向量都软删，保持可追溯）。
     *
     * <p>用 {@code @Select} 而不是 {@code @Update}：这条语句带 {@code RETURNING id}，
     * {@code @Update} 走 {@code executeUpdate}，遇到结果集会报
     * {@code A result was returned when none was expected}。
     */
    @Select("""
            UPDATE knowledge_embedding
               SET deleted_at = now(), updated_at = now()
             WHERE document_id = #{documentId} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            RETURNING id
            """)
    List<Long> softDeleteByDocument(@Param("tenantId") Long tenantId,
                                    @Param("documentId") Long documentId);

    /**
     * 插入用的参数载体（{@code @Options(useGeneratedKeys)} 需要可写属性，
     * 而 Java record 不可写，故用普通类）。
     */
    class EmbeddingRow {

        private Long id;
        private Long tenantId;
        private Long spaceId;
        private Long documentId;
        private Long chunkId;
        private String embedding;
        private String embeddingModel;
        private Integer dim;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public Long getTenantId() {
            return tenantId;
        }

        public void setTenantId(Long tenantId) {
            this.tenantId = tenantId;
        }

        public Long getSpaceId() {
            return spaceId;
        }

        public void setSpaceId(Long spaceId) {
            this.spaceId = spaceId;
        }

        public Long getDocumentId() {
            return documentId;
        }

        public void setDocumentId(Long documentId) {
            this.documentId = documentId;
        }

        public Long getChunkId() {
            return chunkId;
        }

        public void setChunkId(Long chunkId) {
            this.chunkId = chunkId;
        }

        public String getEmbedding() {
            return embedding;
        }

        public void setEmbedding(String embedding) {
            this.embedding = embedding;
        }

        public String getEmbeddingModel() {
            return embeddingModel;
        }

        public void setEmbeddingModel(String embeddingModel) {
            this.embeddingModel = embeddingModel;
        }

        public Integer getDim() {
            return dim;
        }

        public void setDim(Integer dim) {
            this.dim = dim;
        }
    }
}
