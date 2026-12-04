package com.diewei.application.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 字符串数组 ↔ JSON 文本的编解码，专供 {@code agent_persona} 的
 * {@code personality_traits} / {@code behavior_rules} 两个 TEXT 列。
 *
 * <p><b>为什么要自己写而非用现成工具</b>：这两个列在库里是 TEXT 而非 JSONB
 * （V2:63、V2:66），所以不能挂 {@code JsonbStringTypeHandler}；但它们承载的
 * 语义是数组，客户端契约是 {@code string[]}。编解码规则必须「写进去什么样、
 * 读出来什么样」，且对脏数据容错——库里可能存着上一版代码写的非常规 JSON。
 *
 * <p><b>容错策略</b>：解析失败一律当空列表，不抛异常。理由是这两个字段是
 * 「展示与注入用」的辅助信息，一处脏数据让整个 Agent 详情 500 不值得。
 * 但写入路径严格：{@link #encode} 不允许产生无法解析的文本。
 */
final class JsonArrays {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonArrays() {
    }

    /** 数组 → JSON 文本。null 或空列表写 {@code null}（列可空，空数组是噪音）。 */
    static String encode(List<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(values);
        } catch (JsonProcessingException e) {
            // String 序列化不可能失败；真失败了说明 Jackson 配置被改坏，
            // 这时抛出去比写个半截 JSON 进库好。
            throw new IllegalStateException("字符串数组序列化失败", e);
        }
    }

    /**
     * JSON 文本 → 数组。任何解析问题都退化为空列表。
     *
     * <p><b>不用 {@code readValue(..., List<String>.class)}</b>：Jackson 的
     * {@code StringDeserializer} 会把数字、布尔「宽容地」转成字符串，
     * 于是 {@code [1,2,3]} 会被读成 {@code ["1","2","3"]} 并被当成三条人格特质
     * 存回去、注入 System Prompt。这不是假设——单测 {@code decodeGarbageIsEmpty}
     * 第一次跑就抓到了。改成先读成 {@code JsonNode} 再逐项校验类型，
     * 非字符串元素一律丢弃，整段不是数组则整段作废。
     */
    static List<String> decode(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            return List.of();
        }
        if (root == null || !root.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>(root.size());
        for (JsonNode node : root) {
            if (node.isTextual()) {
                values.add(node.asText());
            }
        }
        return values;
    }

    /**
     * 人格快照 JSON。
     *
     * <p>存进 {@code agent_persona_version.snapshot}（jsonb）。刻意存「全量」而不是
     * 差异：回滚要能单靠一条快照还原，差异链一旦某条损坏就永久修不回来。
     */
    static String personaSnapshot(String identityText,
                                  List<String> personalityTraits,
                                  String backgroundStory,
                                  String speakingStyle,
                                  List<String> behaviorRules,
                                  String greetingText,
                                  boolean isUserEdited) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("identityText", identityText);
        ArrayNode traits = node.putArray("personalityTraits");
        if (personalityTraits != null) {
            personalityTraits.forEach(traits::add);
        }
        node.put("backgroundStory", backgroundStory);
        node.put("speakingStyle", speakingStyle);
        ArrayNode rules = node.putArray("behaviorRules");
        if (behaviorRules != null) {
            behaviorRules.forEach(rules::add);
        }
        node.put("greetingText", greetingText);
        node.put("isUserEdited", isUserEdited);
        return node.toString();
    }

    /**
     * 从快照 JSON 取字段，供回滚使用。
     *
     * <p>返回 {@code null} 表示「这个字段在快照里不存在」而不是「该字段为空字符串」——
     * 老版本快照可能压根没写 {@code behaviorRules}，回滚时应该保持库里现值，
     * 而不是把它清空。这个区别是回滚能不能用的关键。
     */
    record Snapshot(String identityText,
                    List<String> personalityTraits,
                    String backgroundStory,
                    String speakingStyle,
                    List<String> behaviorRules,
                    String greetingText) {

        static Snapshot parse(String json) {
            if (json == null || json.isBlank()) {
                return null;
            }
            try {
                JsonNode node = MAPPER.readTree(json);
                if (!node.isObject()) {
                    return null;
                }
                return new Snapshot(
                        text(node, "identityText"),
                        array(node, "personalityTraits"),
                        text(node, "backgroundStory"),
                        text(node, "speakingStyle"),
                        array(node, "behaviorRules"),
                        text(node, "greetingText"));
            } catch (JsonProcessingException e) {
                return null;
            }
        }

        private static String text(JsonNode node, String field) {
            JsonNode v = node.get(field);
            if (v == null || v.isNull()) {
                return null;
            }
            return v.asText();
        }

        private static List<String> array(JsonNode node, String field) {
            JsonNode v = node.get(field);
            if (v == null || !v.isArray()) {
                return null;
            }
            // 与 decode() 同样的理由：只收文本节点。快照是要被写回人格列的，
            // 放行数字会让「回滚」把 ["1","2","3"] 写进 traits。
            List<String> out = new ArrayList<>(v.size());
            for (JsonNode item : v) {
                if (item.isTextual()) {
                    out.add(item.asText());
                }
            }
            return out;
        }
    }

    /**
     * 从 {@code familiar_topics}（{@code [{"topic":"...","weight":N}]}）提取话题名。
     *
     * <p>按 {@code weight} 倒序、最多 {@code limit} 条：契约 {@code GrowthDto.familiarTopics}
     * 是 {@code string[]} 且上限 10，而库里存的是带权重的对象——权重就是排序依据，
     * 丢了它「熟悉话题」会变成随机顺序。
     */
    static List<String> decodeTopics(String json, int limit) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = MAPPER.readTree(json);
            if (!node.isArray()) {
                return List.of();
            }
            // 兼容两种形态：带权重的对象数组（当前）与纯字符串数组（更早的形态）。
            List<String> weighted = new ArrayList<>(node.size());
            List<JsonNode> objects = new ArrayList<>();
            node.forEach(objects::add);
            objects.sort(Comparator.comparingInt(
                    (JsonNode n) -> n.isObject() && n.hasNonNull("weight") ? n.get("weight").asInt() : 0)
                    .reversed());
            for (JsonNode n : objects) {
                if (n.isObject() && n.hasNonNull("topic")) {
                    weighted.add(n.get("topic").asText());
                } else if (n.isTextual()) {
                    weighted.add(n.asText());
                }
            }
            return weighted.size() <= limit ? weighted : weighted.subList(0, limit);
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }
}
