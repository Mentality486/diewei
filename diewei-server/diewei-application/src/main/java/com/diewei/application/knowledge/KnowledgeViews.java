package com.diewei.application.knowledge;

import com.diewei.domain.knowledge.entity.KnowledgeDocument;
import com.diewei.domain.knowledge.entity.KnowledgeSpace;
import com.diewei.domain.knowledge.model.KnowledgeSearchRow;
import com.diewei.domain.knowledge.model.KnowledgeStorageRow;

import java.time.Instant;
import java.util.List;

/**
 * 知识库域对外视图（契约 {@code SpaceDto} / {@code SpaceList} / {@code DocumentDto} /
 * {@code DocumentList} / {@code KnowledgeSearchHit} / {@code KnowledgeStorageDto}）。
 *
 * <p>与 {@link com.diewei.application.memory.MemoryViews} 同一范式：一个文件装同契约族的
 * 所有 record，每个都带 {@code of(...)} 静态工厂。理由也相同——这些 record 是契约的镜像，
 * 契约改字段时要一处改完，而不是翻四个文件。
 *
 * <p><b>实体绝不出 controller 层</b>（AGENTS §6）：{@link KnowledgeSpace} 带
 * {@code tenantId}/{@code deletedAt}，{@link KnowledgeDocument} 带 {@code tenantId}/
 * {@code contentHash}/{@code mediaId}，这些都不该出现在响应体里。
 */
public final class KnowledgeViews {

    private KnowledgeViews() {
    }

    // ------------------------------------------------------------------ 知识空间

    /**
     * 空间视图（契约 {@code SpaceDto}，9 字段）。
     *
     * <p>{@code description} 可空，其余非空。{@code status} 契约只允许
     * {@code ACTIVE}/{@code DISABLED}——库里的 {@code DELETED} 是软删标记，
     * 但软删的行 {@code deleted_at} 非空、任何查询都带 {@code deleted_at IS NULL}，
     * 所以不会走到这里。
     */
    public record SpaceView(
            Long id,
            Long agentId,
            String name,
            String description,
            Integer docCount,
            Integer chunkCount,
            Long totalBytes,
            String status,
            Instant createdAt
    ) {

        public static SpaceView of(KnowledgeSpace space) {
            return new SpaceView(
                    space.getId(),
                    space.getAgentId(),
                    space.getName(),
                    space.getDescription(),
                    space.getDocCount() == null ? Integer.valueOf(0) : space.getDocCount(),
                    space.getChunkCount() == null ? Integer.valueOf(0) : space.getChunkCount(),
                    space.getTotalBytes() == null ? Long.valueOf(0L) : space.getTotalBytes(),
                    space.getStatus(),
                    space.getCreatedAt());
        }
    }

    /**
     * 空间列表（契约 {@code SpaceList}）。
     *
     * <p>契约里它<b>只有 items、没有分页</b>。这不是遗漏：一个 Agent 的空间数是
     * 个位数（库上 {@code ux_knowledge_space_name} 按 agent 限同名，套餐也不限空间数），
     * 分页会给客户端多一层无意义的状态。实现照契约给 {@code {items: [...]}}。
     */
    public record SpaceList(List<SpaceView> items) {

        /** 从已转换好的视图构造（应用层已经算过一遍时不必再回表）。 */
        public static SpaceList ofViews(List<SpaceView> views) {
            return new SpaceList(views == null ? List.of() : List.copyOf(views));
        }

        public static SpaceList of(List<KnowledgeSpace> spaces) {
            return new SpaceList(spaces.stream().map(SpaceView::of).toList());
        }
    }

    // ------------------------------------------------------------------ 文档

    /**
     * 文档视图（契约 {@code DocumentDto}，12 字段）。
     *
     * <p>{@code status} 走 {@link KnowledgeMappings#documentStatus} 出口映射（8 值），
     * {@code parseError} 走 {@link KnowledgeMappings#cleanError} 剥掉机器前缀——
     * 前缀是给出口分状态用的，不该出现在人读的错误提示里。
     *
     * <p>{@code indexedAt} 可空（没索引成功就没有），{@code tokenCount} 可空
     * （解析完才知道），所以两者用包装类型而不是基本类型。
     */
    public record DocumentView(
            Long id,
            Long spaceId,
            String fileName,
            String fileExt,
            String mimeType,
            Long fileSize,
            String status,
            Integer chunkCount,
            Integer tokenCount,
            String parseError,
            Instant indexedAt,
            Instant createdAt
    ) {

        public static DocumentView of(KnowledgeDocument doc) {
            return new DocumentView(
                    doc.getId(),
                    doc.getSpaceId(),
                    doc.getFileName(),
                    doc.getFileExt(),
                    doc.getMimeType(),
                    doc.getFileSize() == null ? Long.valueOf(0L) : doc.getFileSize(),
                    KnowledgeMappings.documentStatus(doc.getStatus(), doc.getParseError()),
                    doc.getChunkCount() == null ? Integer.valueOf(0) : doc.getChunkCount(),
                    doc.getTokenCount(),
                    KnowledgeMappings.cleanError(doc.getParseError()),
                    doc.getIndexedAt(),
                    doc.getCreatedAt());
        }
    }

    /** 文档列表（契约 {@code DocumentList}：items + nextCursor + hasMore，游标分页）。 */
    public record DocumentList(List<DocumentView> items, String nextCursor, boolean hasMore) {

        public static DocumentList of(List<KnowledgeDocument> docs, String nextCursor) {
            return new DocumentList(docs.stream().map(DocumentView::of).toList(),
                    nextCursor, nextCursor != null);
        }

        public static DocumentList empty() {
            return new DocumentList(List.of(), null, false);
        }
    }

    // ------------------------------------------------------------------ 检索

    /**
     * 检索命中（契约 {@code KnowledgeSearchHit}，8 字段）。
     *
     * <p>{@code documentName} 是文件名而不是文档 id：用户搜出来看到「这出自哪份文档」，
     * 一个雪花 id 对他没有意义。{@code pageFrom}/{@code pageTo}/{@code headingPath}
     * 都可空——TXT/MD 没有页码、没有标题层级。
     */
    public record SearchHitView(
            Long chunkId,
            Long documentId,
            String documentName,
            String content,
            Integer pageFrom,
            Integer pageTo,
            String headingPath,
            Double score
    ) {

        public static SearchHitView of(KnowledgeSearchRow row) {
            return new SearchHitView(
                    row.getChunkId(),
                    row.getDocumentId(),
                    row.getDocumentName(),
                    row.getContent(),
                    row.getPageFrom(),
                    row.getPageTo(),
                    row.getHeadingPath(),
                    row.getScore() == null ? Double.valueOf(0.0) : row.getScore());
        }
    }

    /** 检索结果页（契约 {@code CursorPageOfKnowledgeSearchHit}）。 */
    public record SearchPage(List<SearchHitView> items, String nextCursor, boolean hasMore) {

        public static SearchPage of(List<KnowledgeSearchRow> rows) {
            // 检索没有天然的时间游标（相关性排序下「下一页」是无意义的），
            // 契约仍给了 cursor 字段，故按 last() 口径给 null + hasMore=false。
            return new SearchPage(rows.stream().map(SearchHitView::of).toList(), null, false);
        }
    }

    // ------------------------------------------------------------------ 后台存储概览

    /**
     * 存储概览（契约 {@code KnowledgeStorageDto}，7 字段）。
     *
     * <p>后台用：按空间聚合的文档数/切片数/字节数。**不含任何正文**
     * （AGENTS §6「任何页面不得渲染文档正文」，AR-07 也禁止后台 record 有
     * {@code content} 字段——本 record 的字段名全部避开了那些禁词）。
     */
    public record StorageView(
            Long spaceId,
            String spaceName,
            Long agentId,
            Integer docCount,
            Integer chunkCount,
            Long totalBytes,
            Instant updatedAt
    ) {

        public static StorageView of(KnowledgeStorageRow row) {
            return new StorageView(
                    row.getSpaceId(),
                    row.getSpaceName(),
                    row.getAgentId(),
                    intOf(row.getDocCount()),
                    intOf(row.getChunkCount()),
                    row.getTotalBytes() == null ? Long.valueOf(0L) : row.getTotalBytes(),
                    row.getUpdatedAt());
        }

        /**
         * {@code count(*)} 在 PostgreSQL 里返回 {@code bigint}，投影类上就只能声明成
         * {@code Long}；而契约里 {@code docCount}/{@code chunkCount} 是 int32。
         * 这里显式收窄：超出的可能只存在于百万级文档的单空间，而那种规模下
         * 前端也确实显示不了更细的数。
         */
        private static Integer intOf(Long value) {
            if (value == null) {
                return Integer.valueOf(0);
            }
            return Integer.valueOf(value > Integer.MAX_VALUE ? Integer.MAX_VALUE : value.intValue());
        }
    }
}
