package com.diewei.domain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.knowledge.entity.KnowledgeDocument;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 知识库文档访问。
 *
 * <p><b>游标分页用 {@code (created_at, id)} 行比较</b>而不是 {@code OFFSET}：
 * 文档会被删除，OFFSET 分页在删除发生后会漏行；行比较是稳定的，
 * 且能吃到 {@code ix_knowledge_doc_space (tenant_id, space_id, created_at DESC)}。
 *
 * <p>{@code CAST(#{...} AS text)} 之类的写法这里用不上——文档表没有 jsonb 列。
 */
@Mapper
public interface KnowledgeDocumentMapper extends BaseMapper<KnowledgeDocument> {

    /**
     * 列表（可选按状态过滤）。
     *
     * <p>{@code status} 为 null 时不过滤；游标为 null 时从头开始。
     * 用 {@code <script>} 包裹才能写 {@code <if>}，此时 {@code !=} 不要写成 {@code &lt;&gt;}。
     */
    @Select("""
            <script>
            SELECT * FROM knowledge_document
             WHERE tenant_id = #{tenantId}
               AND space_id = #{spaceId}
               AND deleted_at IS NULL
            <if test="status != null"> AND status = #{status} </if>
            <if test="cursorAt != null"> AND (created_at, id) &lt; (#{cursorAt}, #{cursorId}) </if>
             ORDER BY created_at DESC, id DESC
             LIMIT #{limit}
            </script>
            """)
    List<KnowledgeDocument> listPage(@Param("tenantId") Long tenantId,
                                     @Param("spaceId") Long spaceId,
                                     @Param("status") String status,
                                     @Param("cursorAt") Instant cursorAt,
                                     @Param("cursorId") Long cursorId,
                                     @Param("limit") int limit);

    /** 取一篇文档并校验租户。 */
    @Select("""
            SELECT * FROM knowledge_document
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    KnowledgeDocument findOwned(@Param("tenantId") Long tenantId,
                                @Param("id") Long id);

    /**
     * 同空间内按内容哈希找未删除的文档（去重）。
     *
     * <p>命中时 presign 直接复用该 {@code documentId} 而不是新建一行，
     * 对应库上的 {@code ux_knowledge_doc_hash (space_id, content_hash) WHERE ...}。
     * 注意哈希只有客户端提供时才有值，所以这个索引是<b>部分索引</b>，
     * 上游条件必须逐字带 {@code content_hash IS NOT NULL}（D-076 的同类坑）。
     */
    @Select("""
            SELECT * FROM knowledge_document
             WHERE tenant_id = #{tenantId}
               AND space_id = #{spaceId}
               AND content_hash = #{contentHash}
               AND content_hash IS NOT NULL
               AND deleted_at IS NULL
             ORDER BY id DESC LIMIT 1
            """)
    KnowledgeDocument findByHash(@Param("tenantId") Long tenantId,
                                 @Param("spaceId") Long spaceId,
                                 @Param("contentHash") String contentHash);

    /** 该空间里未删除的文档数（用于配额校验，比读计数列更可信）。 */
    @Select("""
            SELECT count(*) FROM knowledge_document
             WHERE tenant_id = #{tenantId} AND space_id = #{spaceId} AND deleted_at IS NULL
            """)
    long countBySpace(@Param("tenantId") Long tenantId,
                      @Param("spaceId") Long spaceId);

    /** 该空间里未删除文档的字节总数（用于配额校验）。 */
    @Select("""
            SELECT coalesce(sum(file_size), 0) FROM knowledge_document
             WHERE tenant_id = #{tenantId} AND space_id = #{spaceId} AND deleted_at IS NULL
            """)
    long sumBytesBySpace(@Param("tenantId") Long tenantId,
                         @Param("spaceId") Long spaceId);

    /**
     * 占位：根据 id 标记「已经上传完成、等待解析」。
     *
     * <p>只允许从 {@code PENDING} 迁移，防止并发 complete 把正在解析的文档打回队列。
     */
    @Update("""
            UPDATE knowledge_document
               SET status = 'PENDING', updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
               AND status = 'PENDING' AND deleted_at IS NULL
            """)
    int markUploaded(@Param("tenantId") Long tenantId, @Param("id") Long id);

    /** 状态迁移（带前置状态校验，返回 0 表示状态已变，调用方应放弃）。 */
    @Update("""
            UPDATE knowledge_document
               SET status = #{to}, updated_at = now(), parse_error = #{parseError}
             WHERE id = #{id} AND tenant_id = #{tenantId}
               AND status = #{from} AND deleted_at IS NULL
            """)
    int moveStatus(@Param("tenantId") Long tenantId,
                   @Param("id") Long id,
                   @Param("from") String from,
                   @Param("to") String to,
                   @Param("parseError") String parseError);

    /** 索引完成（写 READY + chunk/token 计数 + indexed_at）。 */
    @Update("""
            UPDATE knowledge_document
               SET status = 'READY', chunk_count = #{chunkCount}, token_count = #{tokenCount},
                   indexed_at = now(), parse_error = NULL, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int markReady(@Param("tenantId") Long tenantId,
                  @Param("id") Long id,
                  @Param("chunkCount") int chunkCount,
                  @Param("tokenCount") int tokenCount);

    /** 失败落库（前缀区分解析/索引两步，见实体注释）。 */
    @Update("""
            UPDATE knowledge_document
               SET status = 'FAILED', parse_error = #{parseError}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int markFailed(@Param("tenantId") Long tenantId,
                   @Param("id") Long id,
                   @Param("parseError") String parseError);

    /**
     * 重新索引：回到 PENDING，清掉旧的失败信息与旧的块/词元计数。
     *
     * <p>计数必须一起归零：调用方在置 PENDING 之前已经把旧块硬删了，
     * 而 {@code DocumentParseService} 用「本次块数 − 库里的 chunk_count」
     * 去增量同步空间的 chunkCount。计数不清零的话那次减法会得出 0，
     * 空间卡片就永远停在「0 块」而文档详情说「12 块」。
     */
    @Update("""
            UPDATE knowledge_document
               SET status = 'PENDING', parse_error = NULL, chunk_count = 0,
                   token_count = 0, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
               AND status IN ('READY', 'FAILED') AND deleted_at IS NULL
            """)
    int resetForReindex(@Param("tenantId") Long tenantId, @Param("id") Long id);

    /** 软删（只改状态，真删要等清理任务）。 */
    @Update("""
            UPDATE knowledge_document
               SET status = 'DELETED', deleted_at = now(), updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int softDelete(@Param("tenantId") Long tenantId, @Param("id") Long id);

    /** 待解析的文档（worker 兜底扫描用，正常情况下靠队列驱动）。 */
    @Select("""
            SELECT * FROM knowledge_document
             WHERE status = 'PENDING' AND deleted_at IS NULL
             ORDER BY id ASC LIMIT #{limit}
            """)
    List<KnowledgeDocument> listPending(@Param("limit") int limit);
}
