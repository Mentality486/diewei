package com.diewei.application.agent;

import java.util.List;

/**
 * 模型列表（对应契约 {@code ModelList}，api_schemas.py:957）。
 *
 * <p>契约只有 {@code items}，没有 {@code hasMore}——模型目录是平台级配置、
 * 只有几十行，分页只会让客户端多写一层循环。{@link AgentListView} 有
 * {@code hasMore} 是因为 Agent 未来可能多到需要分页，两者不同。
 */
public record ModelListView(List<ModelView> items) {

    public static ModelListView of(List<ModelView> items) {
        return new ModelListView(items == null ? List.of() : items);
    }
}
