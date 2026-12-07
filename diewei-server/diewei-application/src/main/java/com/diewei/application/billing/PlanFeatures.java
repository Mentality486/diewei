package com.diewei.application.billing;

import com.diewei.application.chat.JsonSupport;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 套餐 {@code features}（JSONB 列，实体用 String 承载）的宽松解析。
 *
 * <p><b>为什么不直接给前端字符串</b>：契约里 {@code PlanDto.features} 是
 * {@code object}，前端拿到 String 还得 {@code JSON.parse} 一遍，而解析失败
 * （历史脏数据、手工改库改坏了）就变成一个表达式异常，整页白屏。
 *
 * <p><b>为什么不抛异常</b>：{@code features} 是「这个档位还能干什么」的展示性
 * 信息，坏一条 JSON 不该让 {@code GET /plans} 500——那是落地页与 App 套餐页的
 * 唯一数据源，挂了等于新用户注册前看不到价格。
 *
 * <p><b>键名保持原样不转换</b>：库里是 {@code byok}/{@code tts}/{@code export}，
 * 契约描述写的是 {@code byok_enabled} 之类，但契约的 schema 是 free-form object，
 * 刻意没有约束键名。这里透传库里的键，前端按 {@code byok}/{@code tts} 读；
 * 加一层 {@code _enabled} 后缀映射只会让两边对不上时更难查。
 */
final class PlanFeatures {

    private PlanFeatures() {
    }

    /**
     * 解析成不可变 Map。
     *
     * <p>值保留原始类型（boolean/number/string），嵌套对象与数组退化成
     * 其 JSON 文本——目前 {@code features} 只有平铺的布尔开关，出现嵌套时
     * 前端拿到的是可再次解析的字符串而不是 {@code null}，不会丢信息。
     */
    static Map<String, Object> parse(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        JsonNode root = JsonSupport.readTree(json);
        if (root == null || !root.isObject()) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        root.fields().forEachRemaining(entry -> {
            JsonNode node = entry.getValue();
            if (node == null || node.isNull()) {
                values.put(entry.getKey(), null);
            } else if (node.isBoolean()) {
                values.put(entry.getKey(), node.asBoolean());
            } else if (node.isIntegralNumber()) {
                values.put(entry.getKey(), node.asLong());
            } else if (node.isNumber()) {
                values.put(entry.getKey(), node.asDouble());
            } else if (node.isTextual()) {
                values.put(entry.getKey(), node.asText());
            } else {
                values.put(entry.getKey(), node.toString());
            }
        });
        return Map.copyOf(values);
    }
}
