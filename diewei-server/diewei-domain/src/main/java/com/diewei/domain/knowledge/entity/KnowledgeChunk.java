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
 * 文档切块（{@code knowledge_chunk}，V3__memory_and_knowledge.sql:370）。
 *
 * <p>切块参数定在 D-102：<b>800 字符一片、相邻重叠 120 字符</b>。重叠是为了让
 * 跨片的句子在检索时至少有一片能完整命中；800 是因为一份 A4 文档的首屏约
 * 1500~2000 字符，取两片能覆盖一屏，检索命中后塞进模型上下文不会挤掉对话历史。
 *
 * <p>{@code page_from / page_to} 只对 PDF 有意义（POI 与纯文本无页码概念），
 * {@code heading_path} 是 Markdown 的标题链（如 {@code 安装 > 依赖}），
 * 两者都用于在检索结果里告诉用户「这句话出自哪」。
 */
@Getter
@Setter
@TableName("knowledge_chunk")
public class KnowledgeChunk {

    @TableId
    private Long id;

    private Long tenantId;

    private Long spaceId;

    private Long documentId;

    /** 在文档内的序号，从 0 开始。{@code ux_knowledge_chunk (document_id, chunk_index)} 保证唯一。 */
    private Integer chunkIndex;

    private String content;

    private Integer tokenCount;

    private Integer pageFrom;

    private Integer pageTo;

    private String headingPath;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
