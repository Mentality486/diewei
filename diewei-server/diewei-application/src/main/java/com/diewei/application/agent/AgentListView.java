package com.diewei.application.agent;

import java.util.List;

/**
 * Agent 列表（契约 {@code AgentList}，api_schemas.py:435）。
 *
 * <p>V1 硬限 1 个活跃 Agent，但仍用列表结构返回——契约如此定义，且表结构按 N 设计
 * （C8）。{@code hasMore} 恒 false：本批不分页，但字段保留，否则将来加套餐
 * 放开 N 个 Agent 时，客户端要先改协议才能兼容，等于一次破坏性变更。
 */
public record AgentListView(List<AgentView> items, boolean hasMore) {

    public static AgentListView of(List<AgentView> items) {
        return new AgentListView(items, false);
    }
}
