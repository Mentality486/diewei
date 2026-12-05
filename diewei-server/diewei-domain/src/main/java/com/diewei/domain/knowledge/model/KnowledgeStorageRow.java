package com.diewei.domain.knowledge.model;

import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 后台知识库存储概览的一行（按空间聚合的投影）。
 *
 * <p><b>为什么实时聚合而不是读 {@code knowledge_space} 的计数列</b>：
 * 后台是运维看的，要的是「真实占了多少」，而不是「业务表以为占了多少」。
 * 计数列会漂移（并发删除、手工改库），而后台的用途恰恰是发现漂移。
 */
@Getter
@Setter
public class KnowledgeStorageRow {

    private Long spaceId;

    private String spaceName;

    private Long agentId;

    private Long tenantId;

    private Long docCount;

    private Long chunkCount;

    private Long totalBytes;

    private Instant updatedAt;
}
