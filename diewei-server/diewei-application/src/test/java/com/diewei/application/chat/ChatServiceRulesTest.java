package com.diewei.application.chat;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.conversation.entity.Message;
import com.diewei.domain.model.entity.UserApiKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第 5 批里几组「不查库也能判对」的规则：Key 状态映射、掩码、幂等键规范化、
 * 完成时间推导、错误码归类。
 *
 * <p>这些规则每一条错了都不会让接口 500，只会让<b>语义</b>错：
 * 未验证的 Key 显示成「已验证」、重复取消报成 500、失败消息被当成「还没完」。
 * 端到端只能验到其中一部分（比如「重放返回同一 id」），剩下的靠这里钉住。
 */
class ChatServiceRulesTest {

    private static final ApiKeyService API_KEY_SERVICE =
            new ApiKeyService(null, null, null, null, null, null, null);

    /**
     * 反射调用静态方法，并把被调方法抛出的运行时异常<b>原样</b>抛出。
     *
     * <p>包装成 IllegalStateException 会让「缺幂等键应报 1013」这类断言失效——
     * 测试看到的是反射层的包装异常，断言永远对不上真实错误码。
     */
    private static Object invokeStatic(Class<?> owner, String name, Class<?>[] types, Object... args) {
        try {
            Method m = owner.getDeclaredMethod(name, types);
            m.setAccessible(true);
            return m.invoke(null, args);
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

    private static String contractStatusOf(UserApiKey key) {
        return (String) invokeStatic(ApiKeyService.class, "contractStatusOf",
                new Class<?>[]{UserApiKey.class}, key);
    }

    private static String mask(String last4) {
        return (String) invokeStatic(ApiKeyService.class, "mask", new Class<?>[]{String.class}, last4);
    }

    private static String last4(String plaintext) {
        return (String) invokeStatic(ApiKeyService.class, "last4",
                new Class<?>[]{String.class}, plaintext);
    }

    private static String normalizeIdempotencyKey(String raw) {
        return (String) invokeStatic(ChatService.class, "normalizeIdempotencyKey",
                new Class<?>[]{String.class}, raw);
    }

    private static String errorCodeOf(RuntimeException e) {
        return (String) invokeStatic(MessageService.class, "errorCodeOf",
                new Class<?>[]{RuntimeException.class}, e);
    }

    private static Instant parseInstant(String raw) {
        return (Instant) invokeStatic(MessageService.class, "parseInstant",
                new Class<?>[]{String.class}, raw);
    }

    private static UserApiKey key(String status, Instant lastVerifiedAt) {
        UserApiKey k = new UserApiKey();
        k.setStatus(status);
        k.setLastVerifiedAt(lastVerifiedAt);
        return k;
    }

    // ------------------------------------------------------------------
    // Key 状态：库 ACTIVE/INVALID/DISABLED → 契约 UNVERIFIED/VERIFIED/INVALID（D-088）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("库 ACTIVE + 从未验证 → 契约 UNVERIFIED（不是 VERIFIED）")
    void activeButNeverVerifiedIsUnverified() {
        assertEquals("UNVERIFIED", contractStatusOf(key(UserApiKey.STATUS_ACTIVE, null)));
    }

    @Test
    @DisplayName("库 ACTIVE + 有 last_verified_at → 契约 VERIFIED")
    void activeAndVerifiedIsVerified() {
        assertEquals("VERIFIED",
                contractStatusOf(key(UserApiKey.STATUS_ACTIVE, Instant.now())));
    }

    @Test
    @DisplayName("库 INVALID / DISABLED → 契约 INVALID（契约里没有 DISABLED 这个值）")
    void invalidAndDisabledMapToInvalid() {
        assertEquals("INVALID", contractStatusOf(key(UserApiKey.STATUS_INVALID, null)));
        assertEquals("INVALID",
                contractStatusOf(key(UserApiKey.STATUS_DISABLED, Instant.now())),
                "DISABLED 即使验证过也报 INVALID——它现在不能用");
    }

    @Test
    @DisplayName("掩码只给后四位；没有后四位时给 ****，不给 null")
    void maskNeverReturnsNull() {
        assertEquals("****abcd", mask("abcd"));
        assertEquals("****", mask(null));
        assertEquals("****", mask(""));
    }

    @Test
    @DisplayName("后四位：短明文全给，长明文取尾部四位")
    void last4Rules() {
        assertEquals("1234", last4("sk-abc-1234"));
        assertEquals("abc", last4("abc"));
        assertEquals("abcd", last4("abcd"));
    }

    // ------------------------------------------------------------------
    // 幂等键
    // ------------------------------------------------------------------

    @Test
    @DisplayName("缺幂等键 → 1013（不是笼统的 1001）")
    void missingIdempotencyKeyIs1013() {
        for (String raw : new String[]{null, "", "   "}) {
            BizException e = assertThrows(BizException.class, () -> normalizeIdempotencyKey(raw));
            assertEquals(ErrorCode.IDEMPOTENCY_KEY_REQUIRED, e.errorCode());
            assertEquals("1013", e.errorCode().code());
        }
    }

    @Test
    @DisplayName("幂等键两端空白被裁掉，长度上限 64")
    void idempotencyKeyIsTrimmedAndBounded() {
        assertEquals("abc-123", normalizeIdempotencyKey("  abc-123  "));
        assertEquals("x".repeat(64), normalizeIdempotencyKey("x".repeat(64)));
        BizException e = assertThrows(BizException.class,
                () -> normalizeIdempotencyKey("x".repeat(65)));
        assertEquals(ErrorCode.INVALID_PARAM, e.errorCode());
    }

    // ------------------------------------------------------------------
    // 错误码归类
    // ------------------------------------------------------------------

    @Test
    @DisplayName("BizException 保留自己的错误码（1309 归档不能变成 1007）")
    void bizExceptionKeepsItsCode() {
        assertEquals("1309", errorCodeOf(new BizException(ErrorCode.CONVERSATION_ARCHIVED)));
        assertEquals("1702", errorCodeOf(new BizException(ErrorCode.QUOTA_EXHAUSTED)));
    }

    @Test
    @DisplayName("上游异常保留上游映射码（1603 超时不能变成 1007）")
    void upstreamExceptionKeepsItsCode() {
        com.diewei.gateway.error.ModelUpstreamException up =
                new com.diewei.gateway.error.ModelUpstreamException(
                        ErrorCode.MODEL_UPSTREAM_TIMEOUT, "timeout", 0, null, true, null);
        assertEquals("1603", errorCodeOf(up));
    }

    @Test
    @DisplayName("其它异常一律 1007，不把内部异常类型泄给客户端")
    void unknownExceptionIsInternalError() {
        assertEquals("1007", errorCodeOf(new IllegalStateException("boom")));
    }

    // ------------------------------------------------------------------
    // contentFormat 词表（D-090）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("库 TEXT → 契约 PLAIN；库 MARKDOWN → MARKDOWN")
    void contentFormatMapsToContractVocabulary() {
        assertEquals("PLAIN", MessageService.contractContentFormat("TEXT"));
        assertEquals("MARKDOWN", MessageService.contractContentFormat("MARKDOWN"));
    }

    @Test
    @DisplayName("contentFormat 为空或未知值：落回 MARKDOWN，绝不透传契约外的枚举")
    void unknownContentFormatFallsBack() {
        assertEquals("MARKDOWN", MessageService.contractContentFormat(null));
        assertEquals("MARKDOWN", MessageService.contractContentFormat("RTF"),
                "契约枚举是闭集 MARKDOWN/PLAIN，透传 RTF 会让客户端 switch 落空");
    }

    // ------------------------------------------------------------------
    // Last-Event-ID 时间解析
    // ------------------------------------------------------------------

    @Test
    @DisplayName("ISO-8601 带偏移量可解析为 Instant")
    void parseOffsetDateTime() {
        assertEquals(Instant.parse("2026-12-04T09:00:00Z"),
                parseInstant("2026-12-04T17:00:00+08:00"));
    }

    @Test
    @DisplayName("无法解析的 Last-Event-ID 返回 null（当作从头开始，不报错）")
    void unparsableEventIdIsNull() {
        assertNull(parseInstant(null));
        assertNull(parseInstant(""));
        assertNull(parseInstant("not-a-time"));
        assertNull(parseInstant("12345"));
    }

    // ------------------------------------------------------------------
    // 完成时间推导
    // ------------------------------------------------------------------

    @Test
    @DisplayName("终态消息的 finishedAt 取 updated_at；未完成返回 null")
    void finishedAtOnlyForTerminalStates() {
        Instant updated = Instant.parse("2026-12-04T09:00:00Z");
        for (String status : new String[]{"COMPLETED", "FAILED", "CANCELLED"}) {
            Message m = new Message();
            m.setStatus(status);
            m.setUpdatedAt(updated);
            assertEquals(updated, invokeStatic(MessageService.class, "finishedAtOf",
                    new Class<?>[]{Message.class}, m), status + " 应有 finishedAt");
        }
        for (String status : new String[]{"PENDING", "STREAMING"}) {
            Message m = new Message();
            m.setStatus(status);
            m.setUpdatedAt(updated);
            assertNull(invokeStatic(MessageService.class, "finishedAtOf",
                    new Class<?>[]{Message.class}, m), status + " 不应有 finishedAt");
        }
    }

    @Test
    @DisplayName("消息状态迁移表：终态无出边，同状态幂等")
    void messageStateMachineMatchesRules() {
        assertTrue(com.diewei.domain.conversation.MessageStateMachine
                .canTransit(com.diewei.common.enums.MessageStatus.COMPLETED,
                        com.diewei.common.enums.MessageStatus.COMPLETED),
                "同状态幂等");
        assertTrue(!com.diewei.domain.conversation.MessageStateMachine
                .canTransit(com.diewei.common.enums.MessageStatus.COMPLETED,
                        com.diewei.common.enums.MessageStatus.STREAMING),
                "COMPLETED 不能回到 STREAMING");
        assertTrue(!com.diewei.domain.conversation.MessageStateMachine
                .canTransit(com.diewei.common.enums.MessageStatus.CANCELLED,
                        com.diewei.common.enums.MessageStatus.COMPLETED),
                "CANCELLED 不能变回 COMPLETED");
    }
}
