package com.diewei.application.agent;

import java.util.List;

/**
 * 模型绑定列表（对应契约 {@code ModelConfigList}，api_schemas.py:981）。
 */
public record ModelConfigListView(List<ModelConfigView> items) {

    public static ModelConfigListView of(List<ModelConfigView> items) {
        return new ModelConfigListView(items == null ? List.of() : items);
    }
}
