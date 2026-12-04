package com.diewei.domain.memory.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 记忆检索日志（{@code memory_retrieval_log}，V3:235）。
 *
 * <p>契约上没有对应接口，它的用途是排障与调权重（DATA_FLOW §4 的 0.55/0.20/0.15/0.10）。
 * <b>不存查询原文以外的用户内容</b>：{@code queryText} 是用户自己刚输入的问题，
 * 与 {@code message} 同等级，不进后台日志。
 *
 * <p>{@code selectedMemoryIds BIGINT[]} 不在实体里：MyBatis 没有内置数组映射，
 * 写入走 Mapper 里 {@code CAST(#{ids} AS bigint[])} 的显式 SQL（传 {@code {1,2,3}} 文本）。
 */
@Getter
@Setter
@TableName("memory_retrieval_log")
public class MemoryRetrievalLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private Long agentId;

    private Long conversationId;

    private String requestId;

    private String queryText;

    private String queryEmbeddingModel;

    private Integer candidateCount;

    private Integer selectedCount;

    private BigDecimal topScore;

    private Integer latencyMs;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
