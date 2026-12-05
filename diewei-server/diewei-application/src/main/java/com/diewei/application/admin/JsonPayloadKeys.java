package com.diewei.application.admin;

import com.diewei.application.chat.JsonSupport;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 任务载荷的<b>键名</b>提取器。
 *
 * <p><b>为什么单独一个类而不是在 {@code AdminViews} 里写三行</b>：
 * 「只取键不取值」是一条安全约束，不是一次便利调用。把这条约束写进
 * 一个有名字的类里，将来任何人要给后台加「载荷预览」功能时必须先
 * 打开这个文件读一遍 javadoc，而不是顺手指着 {@code JsonNode} 直接
 * {@code toString()} 就把用户输入片段漏出去。
 *
 * <p><b>为什么解析失败返回空 Map 不抛异常</b>：{@code async_job.payload}
 * 是 {@code jsonb}，正常不可能非法；但库里存量数据经过手工修过的情况
 * 真实发生过（第 6 批排查时就用 psql 直接改过行）。后台列表页不该因为
 * 一条脏数据整页 500。
 */
final class JsonPayloadKeys {

    private JsonPayloadKeys() {
    }

    /**
     * 返回载荷的键名 → {@code null} 映射（值恒为 null，只用来保留顺序）。
     *
     * <p>用 {@code LinkedHashMap} 保留载荷里的原始顺序：排查时「第一个键是
     * documentId 还是 tenantId」能看出是哪个生产者写的。
     */
    static Map<String, Object> parse(String payloadJson) {
        Map<String, Object> keys = new LinkedHashMap<>();
        if (payloadJson == null || payloadJson.isBlank()) {
            return keys;
        }
        JsonNode node = JsonSupport.readTree(payloadJson);
        if (node == null || !node.isObject()) {
            return keys;
        }
        node.fieldNames().forEachRemaining(name -> keys.put(name, null));
        return keys;
    }

    /** 按名字取一个<b>标量</b>值（只允许取白名单字段，如 userId）。 */
    static Long longOf(String payloadJson, String field) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return null;
        }
        JsonNode node = JsonSupport.readTree(payloadJson);
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || !value.isNumber()) {
            return null;
        }
        return value.asLong();
    }
}
