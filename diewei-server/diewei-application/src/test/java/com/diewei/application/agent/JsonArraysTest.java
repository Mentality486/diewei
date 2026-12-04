package com.diewei.application.agent;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link JsonArrays} 的编解码与容错测试。
 *
 * <p>这两个列（{@code personality_traits} / {@code behavior_rules}）在库里是 TEXT，
 * 承载的却是数组语义。写进去的格式一旦和读出来的期望不一致，表现是
 * 「用户保存了三条特质，重新打开只剩一条」——这种缺陷不会报错，只会静默丢数据，
 * 所以必须用测试把往返一致性钉死。
 */
class JsonArraysTest {

    @Test
    @DisplayName("数组往返一致")
    void roundTrip() {
        List<String> traits = List.of("沉稳", "直接", "好奇");
        String json = JsonArrays.encode(traits);
        assertNotNull(json);
        assertEquals(traits, JsonArrays.decode(json));
    }

    @Test
    @DisplayName("null 与空列表都写 null（列可空，空数组是噪音）")
    void emptyWritesNull() {
        assertNull(JsonArrays.encode(null));
        assertNull(JsonArrays.encode(List.of()));
    }

    @Test
    @DisplayName("null 与空白文本读出空列表而非 NPE")
    void decodeBlank() {
        assertEquals(List.of(), JsonArrays.decode(null));
        assertEquals(List.of(), JsonArrays.decode(""));
        assertEquals(List.of(), JsonArrays.decode("   "));
    }

    @Test
    @DisplayName("脏数据退化为空列表，不抛异常")
    void decodeGarbageIsEmpty() {
        // 真实场景：手工改过库、或上一版代码写的是逗号分隔而非 JSON。
        assertEquals(List.of(), JsonArrays.decode("沉稳,直接,好奇"));
        assertEquals(List.of(), JsonArrays.decode("{不是数组}"));
        assertEquals(List.of(), JsonArrays.decode("[1,2,3]"));
    }

    @Test
    @DisplayName("快照往返：全字段")
    void snapshotRoundTrip() {
        String json = JsonArrays.personaSnapshot(
                "你是长期伙伴",
                List.of("沉稳"),
                "背景故事",
                "简洁",
                List.of("不编造"),
                "又见面了。",
                true);
        JsonArrays.Snapshot parsed = JsonArrays.Snapshot.parse(json);
        assertNotNull(parsed);
        assertEquals("你是长期伙伴", parsed.identityText());
        assertEquals(List.of("沉稳"), parsed.personalityTraits());
        assertEquals("背景故事", parsed.backgroundStory());
        assertEquals("简洁", parsed.speakingStyle());
        assertEquals(List.of("不编造"), parsed.behaviorRules());
        assertEquals("又见面了。", parsed.greetingText());
    }

    @Test
    @DisplayName("快照缺失字段返回 null（回滚时据此保持库里现值，而不是清空）")
    void snapshotMissingFieldsAreNull() {
        // 老快照没有 behaviorRules 字段——回滚到它时不该把现存的规则清掉。
        JsonArrays.Snapshot parsed = JsonArrays.Snapshot.parse("{\"identityText\":\"旧身份\"}");
        assertNotNull(parsed);
        assertEquals("旧身份", parsed.identityText());
        assertNull(parsed.behaviorRules());
        assertNull(parsed.greetingText());
    }

    @Test
    @DisplayName("快照解析失败返回 null（调用方据此拒绝回滚而非猜）")
    void snapshotGarbageIsNull() {
        assertNull(JsonArrays.Snapshot.parse("不是 JSON"));
        assertNull(JsonArrays.Snapshot.parse(null));
    }

    @Test
    @DisplayName("熟悉话题按 weight 倒序取 topic")
    void decodeTopicsByWeight() {
        String json = "[{\"topic\":\"后端架构\",\"weight\":12},"
                + "{\"topic\":\"产品设计\",\"weight\":30},"
                + "{\"topic\":\"写作\",\"weight\":3}]";
        assertEquals(List.of("产品设计", "后端架构", "写作"), JsonArrays.decodeTopics(json, 10));
    }

    @Test
    @DisplayName("熟悉话题按 limit 截断")
    void decodeTopicsLimit() {
        String json = "[{\"topic\":\"A\",\"weight\":3},{\"topic\":\"B\",\"weight\":2},"
                + "{\"topic\":\"C\",\"weight\":1}]";
        assertEquals(List.of("A", "B"), JsonArrays.decodeTopics(json, 2));
    }

    @Test
    @DisplayName("熟悉话题兼容纯字符串数组（老数据形态）")
    void decodeTopicsPlainStrings() {
        assertEquals(List.of("后端", "写作"), JsonArrays.decodeTopics("[\"后端\",\"写作\"]", 10));
    }

    @Test
    @DisplayName("熟悉话题空/脏数据返回空列表")
    void decodeTopicsEmpty() {
        assertEquals(List.of(), JsonArrays.decodeTopics(null, 10));
        assertEquals(List.of(), JsonArrays.decodeTopics("坏数据", 10));
        assertEquals(List.of(), JsonArrays.decodeTopics("[]", 10));
    }

    @Test
    @DisplayName("熟悉话题单个元素缺 weight 时不崩")
    void decodeTopicsMissingWeight() {
        String json = "[{\"topic\":\"没权重\"},{\"topic\":\"有权重\",\"weight\":5}]";
        List<String> topics = JsonArrays.decodeTopics(json, 10);
        assertEquals(2, topics.size());
        assertTrue(topics.contains("没权重"));
        assertTrue(topics.contains("有权重"));
    }
}
