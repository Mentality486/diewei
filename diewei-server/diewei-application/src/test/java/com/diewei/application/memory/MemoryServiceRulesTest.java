package com.diewei.application.memory;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.memory.entity.AgentMemory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 记忆域的参数校验、游标与向量字面量的纯规则。
 *
 * <p><b>为什么挑这几组</b>：
 * <ul>
 *   <li>参数校验决定「用户看到的错误码」——{@code memoryType} 传 {@code preference}
 *       小写要能接受，传 {@code ???} 必须是 1001 而不是撞库上的 CHECK 变成 500。</li>
 *   <li>游标格式一旦变化，翻页会静默停在第 2 页（客户端原样回传，没人会报错）。</li>
 *   <li>向量字面量是拼进 SQL 的字符串，维度或小数点写错就会变成
 *       「expected 1536 dimensions」这种看不出根因的 500。</li>
 * </ul>
 *
 * <p>用反射而非放宽可见性：这些是实现细节，为测试改 public 会让 API 面替测试买单
 * （与 {@code ConversationCursorRulesTest} 同一取舍）。
 */
class MemoryServiceRulesTest {

    /** 只测静态/无状态方法，依赖全部给 null。 */
    private static final MemoryService SERVICE =
            new MemoryService(null, null, null, null, null, null, null, null, null, null);

    /**
     * 反射调用。
     *
     * <p>必须把 {@link java.lang.reflect.InvocationTargetException} 的 cause 原样抛出：
     * 被测方法用 {@code BizException} 表达「参数非法」，包装成 IllegalStateException 后
     * 断言看到的就是包装异常，测试变成「在测反射」。
     */
    private static Object invoke(String name, Class<?>[] types, Object... args) {
        try {
            Method m = MemoryService.class.getDeclaredMethod(name, types);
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

    private static String requireMemoryType(String raw) {
        return (String) invoke("requireMemoryType", new Class<?>[]{String.class}, raw);
    }

    private static String requireContent(String raw) {
        return (String) invoke("requireContent", new Class<?>[]{String.class}, raw);
    }

    private static String normalizeKey(String raw) {
        return (String) invoke("normalizeKey", new Class<?>[]{String.class}, raw);
    }

    private static String normalizeLayer(String raw) {
        return (String) invoke("normalizeLayer", new Class<?>[]{String.class}, raw);
    }

    private static String requireQuery(String raw) {
        return (String) invoke("requireQuery", new Class<?>[]{String.class}, raw);
    }

    @SuppressWarnings("unchecked")
    private static List<String> normalizeTypes(List<String> raw) {
        return (List<String>) invoke("normalizeTypes", new Class<?>[]{List.class}, raw);
    }

    private static String requireScope(String raw) {
        return (String) invoke("requireScope", new Class<?>[]{String.class}, raw);
    }

    private static String toVectorLiteral(float[] vector) {
        return (String) invoke("toVectorLiteral", new Class<?>[]{float[].class}, (Object) vector);
    }

    private static int clampLimit(int limit) {
        return (Integer) invoke("clampLimit", new Class<?>[]{int.class}, limit);
    }

    private static long[] parseCursor(String cursor) {
        return (long[]) invoke("parseCursor", new Class<?>[]{String.class}, cursor);
    }

    // ── memoryType ────────────────────────────────────────────────

    @Test
    @DisplayName("memoryType 大小写不敏感，输出统一大写")
    void memoryTypeIsCaseInsensitive() {
        assertEquals("PREFERENCE", requireMemoryType("preference"));
        assertEquals("PREFERENCE", requireMemoryType("  Preference "));
        assertEquals("BASIC_PROFILE", requireMemoryType("basic_profile"));
    }

    @Test
    @DisplayName("memoryType 空值与未知值都是 1001（不能落到库里撞 CHECK 变 500）")
    void memoryTypeRejectsBlankAndUnknown() {
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> requireMemoryType(null)).errorCode().code());
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> requireMemoryType("   ")).errorCode().code());
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> requireMemoryType("MOOD")).errorCode().code());
    }

    @Test
    @DisplayName("八种记忆类型全部被接受（与 ck_memory_type 对齐）")
    void allEightMemoryTypesAccepted() {
        for (String type : List.of("BASIC_PROFILE", "PREFERENCE", "IMPORTANT_FACT", "RELATIONSHIP",
                "GOAL", "HABIT", "BOUNDARY", "EVENT")) {
            assertEquals(type, requireMemoryType(type));
        }
    }

    // ── memoryContent ─────────────────────────────────────────────

    @Test
    @DisplayName("正文两端空白被裁掉，纯空白视为空")
    void contentIsTrimmed() {
        assertEquals("用户叫王冲", requireContent("  用户叫王冲 "));
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> requireContent("    ")).errorCode().code());
    }

    @Test
    @DisplayName("正文 1000 字刚好通过，1001 字拒绝（契约 max=1000）")
    void contentBoundary() {
        String max = "啊".repeat(1000);
        assertEquals(1000, requireContent(max).length());
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> requireContent("啊".repeat(1001))).errorCode().code());
    }

    // ── memoryKey ─────────────────────────────────────────────────

    @Test
    @DisplayName("memoryKey 空值/纯空白归一为 null（表示「无槽位」而不是空串）")
    void keyBlankBecomesNull() {
        assertNull(normalizeKey(null));
        assertNull(normalizeKey("   "));
        assertEquals("diet_preference", normalizeKey(" diet_preference "));
    }

    @Test
    @DisplayName("memoryKey 超过 64 字拒绝（契约 max=64）")
    void keyTooLong() {
        assertEquals("a".repeat(64), normalizeKey("a".repeat(64)));
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> normalizeKey("a".repeat(65))).errorCode().code());
    }

    // ── layerType ─────────────────────────────────────────────────

    @Test
    @DisplayName("layerType 缺省回落 LONG_TERM")
    void layerDefaultsToLongTerm() {
        assertEquals(AgentMemory.LAYER_LONG_TERM, normalizeLayer(null));
        assertEquals(AgentMemory.LAYER_LONG_TERM, normalizeLayer("  "));
    }

    @Test
    @DisplayName("layerType 非法值 1001，合法值统一大写")
    void layerValidates() {
        assertEquals("CORE", normalizeLayer("core"));
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> normalizeLayer("PERMANENT")).errorCode().code());
    }

    // ── query ─────────────────────────────────────────────────────

    @Test
    @DisplayName("检索 query 空值 1001，500 字边界内通过")
    void queryBoundary() {
        assertEquals("我喜欢喝咖啡", requireQuery(" 我喜欢喝咖啡 "));
        assertEquals(500, requireQuery("啊".repeat(500)).length());
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> requireQuery(null)).errorCode().code());
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> requireQuery("啊".repeat(501))).errorCode().code());
    }

    // ── memoryTypes（检索过滤）────────────────────────────────────

    @Test
    @DisplayName("检索类型过滤去重且统一大写")
    void typesAreDeduped() {
        assertEquals(List.of("PREFERENCE", "GOAL"),
                normalizeTypes(List.of("preference", "PREFERENCE", "goal")));
    }

    @Test
    @DisplayName("检索类型过滤空列表表示「不过滤」")
    void emptyTypesMeansNoFilter() {
        assertTrue(normalizeTypes(null).isEmpty());
        assertTrue(normalizeTypes(List.of()).isEmpty());
    }

    @Test
    @DisplayName("检索类型过滤里有非法值就整体 1001（不静默丢弃，否则用户以为过滤生效了）")
    void unknownTypeRejected() {
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class,
                        () -> normalizeTypes(List.of("PREFERENCE", "MOOD"))).errorCode().code());
    }

    // ── scopeType ─────────────────────────────────────────────────

    @Test
    @DisplayName("删除范围只开放 SINGLE_MEMORY / MESSAGE_RANGE")
    void scopeAllowsOnlyTwoKinds() {
        assertEquals("SINGLE_MEMORY", requireScope("single_memory"));
        assertEquals("MESSAGE_RANGE", requireScope("MESSAGE_RANGE"));
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> requireScope("FULL_ACCOUNT")).errorCode().code());
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> requireScope(null)).errorCode().code());
    }

    // ── 向量字面量 ────────────────────────────────────────────────

    @Test
    @DisplayName("向量字面量是 pgvector 的 [a,b,c] 形态且维度不丢")
    void vectorLiteralShape() {
        String literal = toVectorLiteral(new float[]{0.1f, -0.25f, 1.0f});
        assertEquals("[0.1,-0.25,1.0]", literal);
        // 1536 维是 halfvec(1536) 的对齐要求：少一维 PG 会报「expected 1536 dimensions」
        String big = toVectorLiteral(new float[1536]);
        assertEquals(1535, big.chars().filter(c -> c == ',').count());
        assertTrue(big.startsWith("[") && big.endsWith("]"));
    }

    @Test
    @DisplayName("零维向量也要产出合法字面量（而不是空串拼出 SQL 语法错）")
    void emptyVectorStillValid() {
        assertEquals("[]", toVectorLiteral(new float[0]));
    }

    // ── 分页 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("limit 非正回落默认 20，超过 100 截断到 100（上限是保护服务端不是惩罚客户端）")
    void clampLimitRules() {
        assertEquals(20, clampLimit(0));
        assertEquals(20, clampLimit(-5));
        assertEquals(5, clampLimit(5));
        assertEquals(100, clampLimit(100));
        assertEquals(100, clampLimit(10_000));
    }

    @Test
    @DisplayName("游标 {毫秒}_{id} 双向解析")
    void cursorRoundTrip() {
        long[] parsed = parseCursor("1733300000123_456");
        assertEquals(1733300000123L, parsed[0]);
        assertEquals(456L, parsed[1]);
    }

    @Test
    @DisplayName("游标空值返回 null（首页），格式错抛 1001（不静默当首页）")
    void cursorInvalidIsLoud() {
        assertNull(parseCursor(null));
        assertNull(parseCursor("  "));
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> parseCursor("abc")).errorCode().code());
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> parseCursor("123_")).errorCode().code());
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> parseCursor("_456")).errorCode().code());
        assertEquals(ErrorCode.INVALID_PARAM.code(),
                assertThrows(BizException.class, () -> parseCursor("x_y")).errorCode().code());
    }
}
