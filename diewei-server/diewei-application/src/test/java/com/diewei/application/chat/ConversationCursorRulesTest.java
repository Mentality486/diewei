package com.diewei.application.chat;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.conversation.entity.Conversation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 会话分页游标与标题规范化的纯规则。
 *
 * <p>挑这两组的理由：游标是「客户端原样回传」的东西，任何格式变化都会让
 * 翻页静默停在第 2 页；标题规范化则决定「用户输入超长标题」时是报错还是截断——
 * 报错会让用户丢掉整个会话，截断只是难看。两者都不查库，单独钉住最快。
 *
 * <p>用反射而非放宽可见性：这些方法是实现细节，为测试改成 public 会让
 * API 面替测试买单（与 {@code ModelServiceRulesTest} 同一取舍）。
 */
class ConversationCursorRulesTest {

    private static final ConversationService SERVICE =
            new ConversationService(null, null, null, null, null, null);

    /**
     * 反射调用。
     *
     * <p>必须把 {@link InvocationTargetException} 的 cause 原样抛出：被调方法用
     * {@code BizException} 表达「游标非法」，若包装成 IllegalStateException，
     * 断言看到的是包装异常而不是 1001，测试就变成「在测反射」而不是「在测规则」。
     */
    private static Object invoke(String name, Class<?>[] types, Object... args) {
        try {
            Method m = ConversationService.class.getDeclaredMethod(name, types);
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

    private static long[] parseCursor(String cursor) {
        return (long[]) invoke("parseCursor", new Class<?>[]{String.class}, cursor);
    }

    private static String normalizeTitle(String raw) {
        return (String) invoke("normalizeTitle", new Class<?>[]{String.class}, raw);
    }

    private static String preview(String content) {
        return (String) invoke("preview", new Class<?>[]{String.class}, content);
    }

    private static int clampLimit(int limit) {
        return (int) invoke("clampLimit", new Class<?>[]{int.class}, limit);
    }

    private static Conversation conversation(Long id, Instant lastMessageAt, Instant createdAt) {
        Conversation c = new Conversation();
        c.setId(id);
        c.setLastMessageAt(lastMessageAt);
        c.setCreatedAt(createdAt);
        return c;
    }

    // ------------------------------------------------------------------
    // 游标
    // ------------------------------------------------------------------

    @Test
    @DisplayName("游标格式为 {毫秒}_{id}，可用 lastMessageAt 生成")
    void cursorUsesLastMessageAt() {
        Instant at = Instant.ofEpochMilli(1_796_370_000_000L);
        Conversation c = conversation(42L, at, Instant.ofEpochMilli(1L));
        assertEquals("1796370000000_42", ConversationService.cursorOf(c));
    }

    @Test
    @DisplayName("没有消息的会话用 createdAt 作游标——否则新会话永远排不进第二页")
    void cursorFallsBackToCreatedAt() {
        Instant created = Instant.ofEpochMilli(1_796_370_111_000L);
        Conversation c = conversation(7L, null, created);
        assertEquals("1796370111000_7", ConversationService.cursorOf(c));
    }

    @Test
    @DisplayName("游标可往返解析")
    void cursorRoundTrips() {
        Instant at = Instant.ofEpochMilli(1_796_370_000_123L);
        String cursor = ConversationService.cursorOf(conversation(99L, at, Instant.EPOCH));
        long[] parsed = parseCursor(cursor);
        assertEquals(1_796_370_000_123L, parsed[0]);
        assertEquals(99L, parsed[1]);
    }

    @Test
    @DisplayName("非法游标一律 1001，绝不落到 PG 的类型转换 500")
    void invalidCursorIs1001() {
        for (String bad : new String[]{"", "abc", "123", "_", "123_", "_456", "abc_def", "1_2_3x"}) {
            BizException e = assertThrows(BizException.class, () -> parseCursor(bad),
                    "游标应被拒：" + bad);
            assertEquals(ErrorCode.INVALID_PARAM, e.errorCode(), "游标非法应报 1001：" + bad);
        }
    }

    @Test
    @DisplayName("游标里含下划线但 id 段非数字：报 1001 而不是当成合法 id")
    void cursorWithNonNumericIdIsRejected() {
        assertThrows(BizException.class, () -> parseCursor("1796370000000_abc"));
    }

    @Test
    @DisplayName("分页上限 1..50：0 和负数被抬到 1，超 50 被压到 50")
    void limitIsClamped() {
        assertEquals(1, clampLimit(0));
        assertEquals(1, clampLimit(-5));
        assertEquals(20, clampLimit(20));
        assertEquals(50, clampLimit(50));
        assertEquals(50, clampLimit(1000));
    }

    // ------------------------------------------------------------------
    // 标题
    // ------------------------------------------------------------------

    @Test
    @DisplayName("null / 空白标题回落到「新对话」，不报错")
    void blankTitleFallsBackToDefault() {
        assertEquals(Conversation.DEFAULT_TITLE, normalizeTitle(null));
        assertEquals(Conversation.DEFAULT_TITLE, normalizeTitle(""));
        assertEquals(Conversation.DEFAULT_TITLE, normalizeTitle("   "));
    }

    @Test
    @DisplayName("标题两端空白被裁掉")
    void titleIsTrimmed() {
        assertEquals("项目讨论", normalizeTitle("  项目讨论  "));
    }

    @Test
    @DisplayName("超长标题截断到 128 而不是报错——报错会让用户丢掉整个会话")
    void longTitleIsTruncated() {
        String longTitle = "标".repeat(200);
        String normalized = normalizeTitle(longTitle);
        assertEquals(Conversation.MAX_TITLE_LENGTH, normalized.length());
        assertTrue(longTitle.startsWith(normalized), "截断应保留前缀");
    }

    @Test
    @DisplayName("恰好 128 字的标题原样保留（边界不误伤）")
    void exactlyMaxLengthIsKept() {
        String title = "标".repeat(Conversation.MAX_TITLE_LENGTH);
        assertEquals(title, normalizeTitle(title));
    }

    // ------------------------------------------------------------------
    // 预览
    // ------------------------------------------------------------------

    @Test
    @DisplayName("预览把换行压成空格并裁到 80 字")
    void previewIsFlattenedAndTruncated() {
        assertEquals("第一行 第二行", preview("第一行\n第二行"));
        String longText = "字".repeat(200);
        String p = preview(longText);
        assertTrue(p.length() <= 81, "预览不应超过 80 字加一个省略号");
        assertTrue(p.endsWith("…"));
    }

    @Test
    @DisplayName("空内容没有预览（返回 null，不是空串——空串会让前端画出一个空气泡）")
    void emptyContentHasNoPreview() {
        assertNull(preview(null));
        assertNull(preview(""));
        assertNull(preview("   \n\t  "));
    }
}
