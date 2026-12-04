package com.diewei.application.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * application 层公用的 {@link ObjectMapper}。
 *
 * <p><b>为什么单独一个类</b>：Spring 容器里的那个 ObjectMapper 带着
 * {@code non_null} / {@code write-dates-as-timestamps=false} 等 Web 序列化配置，
 * 这些配置是为 HTTP 响应服务的；而我们这里要序列化的是「要落库的 JSON」
 * （审计 detail）和「要解析库里存着的 JSON」，两者规则不同。混用会导致
 * 库里存进去的字段在某个开关变动后读不出来。
 *
 * <p>用 JDK 自带的默认配置，行为不随 Web 层配置漂移。
 */
public final class JsonSupport {

    public static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonSupport() {
    }

    /** 安全读树：非法 JSON 返回 null 而不是抛异常（库里可能有脏数据）。 */
    public static JsonNode readTree(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    /** 安全序列化：失败返回 "{}"，保证不会因为一个可选字段把主流程炸掉。 */
    public static String toJson(Object value) {
        if (value == null) {
            return "{}";
        }
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }
}
