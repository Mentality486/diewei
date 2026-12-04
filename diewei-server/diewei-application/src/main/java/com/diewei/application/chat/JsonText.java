package com.diewei.application.chat;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * TEXT 列里存 JSON 字段的宽松读取。
 *
 * <p><b>为什么 chat 包要自己有一份</b>：{@code agent} 包里的 {@code JsonArrays}
 * 是包内可见的（{@code final class}，方法不带 {@code public}），跨包用不了；
 * 而把那个类改成 public 会让「人格快照编解码」这个内部实现细节变成跨包的公共 API。
 * 这里只保留 chat 需要的「读」，不复制写入侧的逻辑。
 *
 * <p><b>只收文本节点</b>：Jackson 的 {@code StringDeserializer} 会把数字和布尔
 * 「宽容地」转成字符串，于是 {@code [1,2,3]} 会变成 {@code ["1","2","3"]} 混进
 * System Prompt。逐项判断 {@code isTextual()} 才是对的。
 */
final class JsonText {

    private JsonText() {
    }

    /** 读 {@code TEXT} 列里的 JSON 数组；任何异常都退化为空列表。 */
    static List<String> decodeArray(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        JsonNode root = JsonSupport.readTree(json);
        if (root == null || !root.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>(root.size());
        for (JsonNode node : root) {
            if (node.isTextual() && !node.asText().isBlank()) {
                values.add(node.asText());
            }
        }
        return values;
    }
}
