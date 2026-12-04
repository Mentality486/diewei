package com.diewei.application.agent;

import java.time.Instant;

/**
 * 人格版本视图（契约 {@code PersonaVersionDto}，api_schemas.py:487）。
 *
 * <p>{@code changeType} 用契约词表（{@code GUIDED} / {@code MANUAL_EDIT} /
 * {@code REGENERATE} / {@code ROLLBACK}），由
 * {@link com.diewei.domain.agent.entity.AgentPersonaVersion#toContractChangeType(String)}
 * 从库里的 {@code CREATE/USER_EDIT/SYSTEM_ADJUST/ROLLBACK} 映射而来。
 *
 * <p>{@code snapshot} 保留为原始 JSON 文本而不是强类型对象：契约标它是
 * {@code object}，而不同时期的快照字段可能不同（老版本没有 {@code behaviorRules}）。
 * 强类型化会让读取旧快照时反序列化失败——这类「历史数据碰上新代码」的问题在
 * 版本表里必然出现，不如让客户端拿到原样 JSON 自己决定怎么渲染。
 */
public record PersonaVersionView(
        int versionNo,
        String changeType,
        Long changedBy,
        Instant createdAt,
        String snapshot) {
}
