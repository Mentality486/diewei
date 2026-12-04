package com.diewei.application.memory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 记忆抽取的模型输出解析规则。
 *
 * <p><b>为什么这组最值得钉住</b>：抽取是「大模型自由发挥 → 我们解析」的边界，
 * 它有三种失败不会被别的测试发现：
 * <ol>
 *   <li>模型把 JSON 包在 ```json 代码块里（实测很常见）；</li>
 *   <li>模型在 JSON 前后加一句「好的，我分析如下：」；</li>
 *   <li>模型编一个不存在的 {@code memoryType} 出来。</li>
 * </ol>
 * 前两种必须能救回来（否则每轮都抽不到东西，看起来像「记忆功能没做完」），
 * 第三种必须丢掉那一条（否则非法值撞 {@code ck_memory_type}，
 * 整批事务回滚，一条合法记忆都存不下）。
 *
 * <p>这些方法都是 private，用反射调用（与 {@code ConversationCursorRulesTest} 同一取舍）。
 */
class MemoryExtractRulesTest {

    private static final MemoryExtractService SERVICE =
            new MemoryExtractService(null, null, null, null, null, null, null, null, null, null);

    private static Object invoke(String name, Class<?>[] types, Object... args) {
        try {
            Method m = MemoryExtractService.class.getDeclaredMethod(name, types);
            m.setAccessible(true);
            return m.invoke(SERVICE, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("调用 " + name + " 失败", cause);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("调用 " + name + " 失败", e);
        }
    }

    /** {@code Candidate} 是 private record，字段用 record 的访问器反射读。 */
    private static List<?> parseCandidates(String raw) {
        return (List<?>) invoke("parseCandidates", new Class<?>[]{String.class}, raw);
    }

    private static String field(Object candidate, String name) {
        try {
            Method m = candidate.getClass().getDeclaredMethod(name);
            m.setAccessible(true);
            Object value = m.invoke(candidate);
            return value == null ? null : value.toString();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("读取 " + name + " 失败", e);
        }
    }

    private static String stripCodeFence(String text) {
        return (String) invoke("stripCodeFence", new Class<?>[]{String.class}, text);
    }

    private static String normalizeKey(String key) {
        return (String) invoke("normalizeKey", new Class<?>[]{String.class}, key);
    }

    // ── 解析 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("裸 JSON 数组正常解析")
    void parsesPlainArray() {
        List<?> list = parseCandidates("""
                [{"memoryType":"BASIC_PROFILE","memoryKey":"name","memoryContent":"用户叫王冲","confidence":0.92}]
                """);
        assertEquals(1, list.size());
        assertEquals("BASIC_PROFILE", field(list.get(0), "memoryType"));
        assertEquals("name", field(list.get(0), "memoryKey"));
        assertEquals("用户叫王冲", field(list.get(0), "content"));
    }

    @Test
    @DisplayName("```json 代码块包裹也能解析（模型最常见的输出形态）")
    void parsesFencedJson() {
        List<?> list = parseCandidates("""
                ```json
                [{"memoryType":"PREFERENCE","memoryContent":"用户喜欢喝美式","confidence":0.8}]
                ```
                """);
        assertEquals(1, list.size());
        assertEquals("PREFERENCE", field(list.get(0), "memoryType"));
    }

    @Test
    @DisplayName("JSON 前后夹带人话也能救回来（取第一个 [ 到最后一个 ]）")
    void parsesJsonWithChatter() {
        List<?> list = parseCandidates(
                "好的，我分析如下：\n[{\"memoryType\":\"GOAL\",\"memoryContent\":\"用户想三个月内跑完半马\"}]\n希望有帮助。");
        assertEquals(1, list.size());
        assertEquals("GOAL", field(list.get(0), "memoryType"));
    }

    @Test
    @DisplayName("不是数组/完全不是 JSON 时返回空列表而不是抛异常（重试不会变好）")
    void unparsableBecomesEmpty() {
        assertTrue(parseCandidates("我觉得今天天气不错").isEmpty());
        assertTrue(parseCandidates("{\"memoryType\":\"GOAL\"}").isEmpty());
        assertTrue(parseCandidates("").isEmpty());
        assertTrue(parseCandidates(null).isEmpty());
    }

    @Test
    @DisplayName("空数组输出 [] 也返回空列表（模型判定无可抽取内容）")
    void emptyArray() {
        assertTrue(parseCandidates("[]").isEmpty());
    }

    @Test
    @DisplayName("未知 memoryType 的那一条被丢弃，其余保留（防止整批撞 CHECK 回滚）")
    void unknownTypeDroppedButOthersKept() {
        List<?> list = parseCandidates("""
                [
                  {"memoryType":"MOOD","memoryContent":"用户今天心情不好"},
                  {"memoryType":"HABIT","memoryContent":"用户每天早上跑步"}
                ]
                """);
        assertEquals(1, list.size());
        assertEquals("HABIT", field(list.get(0), "memoryType"));
    }

    @Test
    @DisplayName("缺 memoryContent 或内容为空的那一条被丢弃")
    void missingContentDropped() {
        List<?> list = parseCandidates("""
                [
                  {"memoryType":"GOAL"},
                  {"memoryType":"GOAL","memoryContent":"   "},
                  {"memoryType":"GOAL","memoryContent":"用户想学钢琴"}
                ]
                """);
        assertEquals(1, list.size());
        assertEquals("用户想学钢琴", field(list.get(0), "content"));
    }

    @Test
    @DisplayName("confidence 越界时退化为 0.5，而不是让 NUMERIC(4,3) 撞 CHECK")
    void confidenceOutOfRangeFallsBack() {
        List<?> list = parseCandidates("""
                [
                  {"memoryType":"GOAL","memoryContent":"a","confidence":1.5},
                  {"memoryType":"GOAL","memoryContent":"b","confidence":-0.1}
                ]
                """);
        assertEquals(2, list.size());
        assertEquals("0.5", field(list.get(0), "confidence"));
        assertEquals("0.5", field(list.get(1), "confidence"));
    }

    @Test
    @DisplayName("isSensitive=true 被读出来（它决定这条记忆永远进待确认队列）")
    void sensitiveFlagRead() {
        List<?> list = parseCandidates("""
                [{"memoryType":"IMPORTANT_FACT","memoryContent":"用户有高血压","isSensitive":true}]
                """);
        assertEquals(1, list.size());
        assertEquals("true", field(list.get(0), "sensitive"));
    }

    // ── 槽位键规范化 ──────────────────────────────────────────────

    @Test
    @DisplayName("memoryKey 会被转成小写下划线标识符（模型常给 'Diet Preference'）")
    void keyIsNormalized() {
        assertEquals("diet_preference", normalizeKey("Diet Preference"));
        assertEquals("diet_preference", normalizeKey("  diet-preference  "));
        assertEquals("name", normalizeKey("NAME"));
    }

    @Test
    @DisplayName("memoryKey 空值为 null，超长按 64 截断（截断而不是丢弃整条）")
    void keyBlankAndTooLong() {
        assertEquals(null, normalizeKey(null));
        assertEquals(null, normalizeKey("   "));
        assertEquals(64, normalizeKey("k".repeat(200)).length());
    }

    // ── 代码块剥离 ────────────────────────────────────────────────

    @Test
    @DisplayName("stripCodeFence 只处理真正的 ``` 包裹，普通文本原样返回")
    void stripCodeFenceRules() {
        assertEquals("[1,2]", stripCodeFence("```json\n[1,2]\n```"));
        assertEquals("[1,2]", stripCodeFence("```\n[1,2]\n```"));
        assertEquals("[1,2]", stripCodeFence("[1,2]"));
        // 反引号开了但没闭合：原样返回，交给上层「取 [ 到 ]」兜底，而不是切出半截
        assertEquals("```json\n[1,2]", stripCodeFence("```json\n[1,2]"));
    }
}
