package com.diewei.domain.knowledge.model;

import lombok.Getter;
import lombok.Setter;

/**
 * 检索命中行（JOIN 结果的投影，不是表实体）。
 *
 * <p>为什么不复用 {@link com.diewei.domain.knowledge.entity.KnowledgeChunk}：
 * 命中的展示需要文档名（来自 {@code knowledge_document}）与相似度分数
 * （来自 {@code knowledge_embedding} 的距离运算），两者都不在 chunk 表上。
 * 造一个「带 score 的 Chunk 子类」会让「实体即表」的约定破掉；
 * 单独一个投影类最直白。
 *
 * <p>字段名与 SQL 别名一一对应，靠 MyBatis 的
 * {@code map-underscore-to-camel-case} 自动映射（{@code chunk_id → chunkId}）。
 */
@Getter
@Setter
public class KnowledgeSearchRow {

    private Long chunkId;

    private Long documentId;

    private String documentName;

    private String content;

    private Integer pageFrom;

    private Integer pageTo;

    private String headingPath;

    /** 相似度，0~1，越大越相关。关键词一路是 0 或 1（是否命中）。 */
    private Double score;
}
