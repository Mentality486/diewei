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
 * 知识空间（{@code knowledge_space}，V3__memory_and_knowledge.sql:305）。
 *
 * <p><b>为什么空间挂在 Agent 下而不是租户下</b>：知识库是「这个 Agent 知道什么」的一部分，
 * 与人格、记忆同级。同一租户的两个 Agent 可以有各自的知识库，互不可见；
 * 租户维度只用来做隔离（所有查询都带 {@code tenant_id}），不用来共享内容。
 *
 * <p><b>三个计数列是冗余但必要的</b>：{@code doc_count / chunk_count / total_bytes}
 * 在每次文档增删与解析完成时增量维护。列表页每行都要展示这三个数，
 * 若每次都用子查询聚合 {@code knowledge_document}，20 行的列表会变成 20 次全表扫描。
 * 代价是它们可能与真值漂移——所以 {@code smoke_knowledge.sh} 里有一条断言
 * 专门对比「空间计数」与「文档表实际求和」。
 */
@Getter
@Setter
@TableName("knowledge_space")
public class KnowledgeSpace {

    /** 空间可用。 */
    public static final String STATUS_ACTIVE = "ACTIVE";
    /** 空间被管理员停用（保留数据，不可写入）。 */
    public static final String STATUS_DISABLED = "DISABLED";
    /** 空间已删除（软删）。 */
    public static final String STATUS_DELETED = "DELETED";

    @TableId
    private Long id;

    private Long tenantId;

    private Long agentId;

    private String name;

    private String description;

    private Integer docCount;

    private Integer chunkCount;

    private Long totalBytes;

    private String status;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否可用于写入与检索。 */
    public boolean isWritable() {
        return STATUS_ACTIVE.equals(status) && deletedAt == null;
    }
}
