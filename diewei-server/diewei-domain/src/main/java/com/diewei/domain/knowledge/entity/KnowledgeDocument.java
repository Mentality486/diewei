package com.diewei.domain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 知识库文档（{@code knowledge_document}，V3__memory_and_knowledge.sql:332）。
 *
 * <p><b>库上只有六个状态，契约有八个</b>（D-099）：库的
 * {@code ck_knowledge_doc_status} 是 {@code PENDING/PARSING/INDEXING/READY/FAILED/DELETED}，
 * 而契约的 {@code DocumentDto.status} 有 {@code UPLOADING/PENDING_PARSE/PARSING/INDEXING/
 * READY/PARSE_FAILED/INDEX_FAILED/DELETED}。映射集中在
 * {@code KnowledgeMappings}：{@code UPLOADING} 与 {@code PENDING_PARSE} 都落库为
 * {@code PENDING}（区别只在「对象是否已经进桶」，而这一点由 {@code media_asset}
 * 或 S3 HEAD 决定，不需要额外状态列）；{@code PARSE_FAILED} 与 {@code INDEX_FAILED}
 * 都落库为 {@code FAILED}，靠 {@link #parseError} 的前缀 {@code PARSE:} / {@code INDEX:}
 * 还原成两个不同的出口状态。
 *
 * <p>这样做而不是给库加两个状态值：已交付的迁移只增不改（AGENTS.md §10），
 * 要加就得新建 {@code V11} 改 CHECK 约束；而对外契约的两个失败态在语义上只差
 * 「失败发生在哪一步」，一个前缀足以无损表达。
 */
@Getter
@Setter
@TableName("knowledge_document")
public class KnowledgeDocument {

    /** 已登记，等待解析。 */
    public static final String STATUS_PENDING = "PENDING";
    /** 正在解析。 */
    public static final String STATUS_PARSING = "PARSING";
    /** 已解析完成，正在切块向量化。 */
    public static final String STATUS_INDEXING = "INDEXING";
    /** 可被检索。 */
    public static final String STATUS_READY = "READY";
    /** 解析或索引失败，{@code parse_error} 前缀区分是哪一步。 */
    public static final String STATUS_FAILED = "FAILED";
    /** 已删除（软删）。 */
    public static final String STATUS_DELETED = "DELETED";

    /** 失败原因前缀：解析阶段失败（出口映射为契约 {@code PARSE_FAILED}）。 */
    public static final String ERROR_PREFIX_PARSE = "PARSE:";
    /** 失败原因前缀：向量化阶段失败（出口映射为契约 {@code INDEX_FAILED}）。 */
    public static final String ERROR_PREFIX_INDEX = "INDEX:";

    @TableId
    private Long id;

    private Long tenantId;

    private Long spaceId;

    /** 源文件在 {@code media_asset} 里的 id（可空：允许只上传到知识库不复用媒体表）。 */
    private Long mediaId;

    private String fileName;

    private String fileExt;

    private String mimeType;

    private Long fileSize;

    /** 文件内容 sha256（可空）。用于同空间内去重，见 {@code ux_knowledge_doc_hash}。 */
    private String contentHash;

    /**
     * 对象存储键（V11 新增列，D-106）。
     *
     * <p>为什么不复用 {@code media_id} 找对象：契约的 presign 压根没有 mediaId，
     * 而且 {@code media_asset} 有 30 天过期清理——知识库文档不该因为媒体过期
     * 就变成一个指向已删对象的死链。键里含 UUID（D-101，不含原文文件名），
     * 无法由 id 重算，所以必须落库。
     */
    private String objectKey;

    private String status;

    private String parseError;

    private Integer chunkCount;

    private Integer tokenCount;

    private Instant indexedAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否还有后续步骤在跑（用于「已有进行中任务时返回该任务」的幂等判断）。 */
    public boolean isBusy() {
        return STATUS_PARSING.equals(status) || STATUS_INDEXING.equals(status);
    }

    /** 是否可以重新索引（契约 §14 reindex 的允许集合）。 */
    public boolean isReindexable() {
        return STATUS_READY.equals(status) || STATUS_FAILED.equals(status);
    }
}
