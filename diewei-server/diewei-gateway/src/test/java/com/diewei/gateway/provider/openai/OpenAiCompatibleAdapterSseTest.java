package com.diewei.gateway.provider.openai;

import com.diewei.common.api.ErrorCode;
import com.diewei.gateway.error.ModelUpstreamException;
import com.diewei.gateway.provider.ChatChunk;
import com.diewei.gateway.provider.ChatStream;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OpenAI 兼容适配器的纯解析规则。
 *
 * <p>为什么单独钉这几条而不是靠端到端：SSE 解析里每一条都对应一个<b>只有上游
 * 真这么发时才会出现</b>的分支——推理模型先吐 {@code reasoning_content}、
 * 兼容层不发 {@code [DONE]}、末帧只带 usage 不带 choices。这些分支在冒烟里
 * 只有恰好选中对应模型时才会被走到，靠运气覆盖。
 *
 * <p>本机 3425 网关的 {@code workbuddy/hy4flash-free} 实测就是「先吐 400 字思考
 * 再吐 79 字正文」，而 {@code group/never-stuck} 完全不吐 reasoning——
 * 两种行为都必须被正确处理。
 */
class OpenAiCompatibleAdapterSseTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 用反射拿私有构造器：SseChatStream 是 private static final class，不该为测试放宽可见性。 */
    private static ChatStream streamOf(String sse) {
        InputStream in = new ByteArrayInputStream(sse.getBytes(StandardCharsets.UTF_8));
        try {
            var ctor = Class.forName(
                            "com.diewei.gateway.provider.openai.OpenAiCompatibleAdapter$SseChatStream")
                    .getDeclaredConstructor(InputStream.class, ObjectMapper.class);
            ctor.setAccessible(true);
            return (ChatStream) ctor.newInstance(in, MAPPER);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("无法构造 SseChatStream", e);
        }
    }

    private static List<ChatChunk> drain(ChatStream stream) {
        List<ChatChunk> chunks = new ArrayList<>();
        try (stream) {
            ChatChunk chunk;
            while ((chunk = stream.next()) != null) {
                chunks.add(chunk);
            }
        }
        return chunks;
    }

    private static String frame(String deltaJson) {
        return "data: {\"choices\":[{\"index\":0,\"delta\":" + deltaJson + ",\"finish_reason\":null}]}\n\n";
    }

    private static String finishFrame(String reason) {
        return "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"" + reason + "\"}]}\n\n";
    }

    // ------------------------------------------------------------------
    // reasoning_content 隔离（本机 3425 网关的真实行为）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("正文与推理混流：只下发正文，推理内容一个字都不进 delta")
    void reasoningIsNotLeakedIntoDelta() {
        String sse = frame("{\"role\":\"assistant\"}")
                + frame("{\"reasoning_content\":\"用户要求三句话，我需要保持人格。\"}")
                + frame("{\"content\":\"西湖在杭州。\"}")
                + finishFrame("stop")
                + "data: [DONE]\n\n";

        List<ChatChunk> chunks = drain(streamOf(sse));
        StringBuilder body = new StringBuilder();
        for (ChatChunk c : chunks) {
            if (c.hasDelta()) {
                body.append(c.delta());
            }
        }
        assertEquals("西湖在杭州。", body.toString());
        assertFalse(body.toString().contains("保持人格"), "推理内容不得出现在正文里");
    }

    @Test
    @DisplayName("只有推理没有正文：把推理当兜底正文吐出，且终止帧仍然到达")
    void reasoningOnlyFallsBackToBody() {
        // 实测 hy4flash-free 在 max_tokens=200 时就是这样：思考吃满预算，正文 0 字
        String sse = frame("{\"role\":\"assistant\"}")
                + frame("{\"reasoning_content\":\"我先想想这个问题\"}")
                + finishFrame("length")
                + "data: [DONE]\n\n";

        List<ChatChunk> chunks = drain(streamOf(sse));
        StringBuilder body = new StringBuilder();
        String finish = null;
        int lastIndex = -1;
        for (int i = 0; i < chunks.size(); i++) {
            ChatChunk c = chunks.get(i);
            if (c.hasDelta()) {
                body.append(c.delta());
            }
            if (c.last()) {
                finish = c.finishReason();
                lastIndex = i;
            }
        }
        assertEquals("我先想想这个问题", body.toString());
        assertEquals("length", finish);
        assertEquals(chunks.size() - 1, lastIndex, "终止帧必须是最后一个分片");
    }

    @Test
    @DisplayName("兜底正文之后紧跟终止帧：两个分片都要吐出来，不能被 close 吞掉")
    void fallbackBodyDoesNotSwallowTerminalChunk() {
        String sse = frame("{\"reasoning_content\":\"思考\"}") + finishFrame("length");
        List<ChatChunk> chunks = drain(streamOf(sse));
        assertEquals(2, chunks.size(), "应为 [兜底正文, 终止帧] 两个分片");
        assertEquals("思考", chunks.get(0).delta());
        assertFalse(chunks.get(0).last());
        assertTrue(chunks.get(1).last());
        assertEquals("length", chunks.get(1).finishReason());
    }

    // ------------------------------------------------------------------
    // usage 提取
    // ------------------------------------------------------------------

    @Test
    @DisplayName("末帧只带 usage 不带 choices：usage 被缓存进终止帧，不单独成帧")
    void usageOnlyFrameIsAttachedToTerminalChunk() {
        String sse = frame("{\"content\":\"你好\"}")
                + finishFrame("stop")
                + "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":16,\"completion_tokens\":2,\"total_tokens\":18}}\n\n"
                + "data: [DONE]\n\n";

        List<ChatChunk> chunks = drain(streamOf(sse));
        ChatChunk terminal = chunks.get(chunks.size() - 1);
        assertTrue(terminal.last());
        assertNotNull(terminal.usage(), "终止帧必须带 usage");
        assertEquals(16, terminal.usage().inputTokens());
        assertEquals(2, terminal.usage().outputTokens());
        assertEquals(18, terminal.usage().totalTokens());
    }

    @Test
    @DisplayName("cached_tokens 从 prompt_tokens_details 取，缺失时回退 prompt_cache_hit_tokens")
    void cachedTokensFallback() {
        JsonNode withDetails = MAPPER.createObjectNode()
                .put("prompt_tokens", 10).put("completion_tokens", 5);
        ((com.fasterxml.jackson.databind.node.ObjectNode) withDetails)
                .putObject("prompt_tokens_details").put("cached_tokens", 7);
        ChatChunk.Usage u1 = OpenAiCompatibleAdapter.parseUsage(withDetails, false);
        assertNotNull(u1);
        assertEquals(7, u1.cachedTokens());

        JsonNode withFlat = MAPPER.createObjectNode()
                .put("prompt_tokens", 10).put("completion_tokens", 5)
                .put("prompt_cache_hit_tokens", 4);
        ChatChunk.Usage u2 = OpenAiCompatibleAdapter.parseUsage(withFlat, false);
        assertNotNull(u2);
        assertEquals(4, u2.cachedTokens());
    }

    @Test
    @DisplayName("usage 全 0 视为没有 usage（返回 null），不要造一个假的 0 用量")
    void zeroUsageIsNull() {
        JsonNode zero = MAPPER.createObjectNode()
                .put("prompt_tokens", 0).put("completion_tokens", 0);
        assertNull(OpenAiCompatibleAdapter.parseUsage(zero, false));
        assertNull(OpenAiCompatibleAdapter.parseUsage(null, false));
    }

    // ------------------------------------------------------------------
    // 断流与坏帧
    // ------------------------------------------------------------------

    @Test
    @DisplayName("上游没有 [DONE] 就断流：按 error 收尾，不假装 stop")
    void truncatedStreamFinishesAsError() {
        String sse = frame("{\"content\":\"说了一半\"}");
        List<ChatChunk> chunks = drain(streamOf(sse));
        ChatChunk terminal = chunks.get(chunks.size() - 1);
        assertTrue(terminal.last());
        assertEquals("error", terminal.finishReason(),
                "断流不能报 stop——那会让用户以为回答完整");
    }

    @Test
    @DisplayName("断流但已收到 finish_reason：用真实的 finish_reason 收尾")
    void truncatedStreamKeepsKnownFinishReason() {
        String sse = frame("{\"content\":\"完整\"}") + finishFrame("stop");
        List<ChatChunk> chunks = drain(streamOf(sse));
        assertEquals("stop", chunks.get(chunks.size() - 1).finishReason());
    }

    @Test
    @DisplayName("单帧 JSON 坏掉只跳过该帧，不整条流失败")
    void badFrameIsSkipped() {
        String sse = "data: {not json}\n\n"
                + frame("{\"content\":\"好\"}")
                + finishFrame("stop");
        List<ChatChunk> chunks = drain(streamOf(sse));
        StringBuilder body = new StringBuilder();
        for (ChatChunk c : chunks) {
            if (c.hasDelta()) {
                body.append(c.delta());
            }
        }
        assertEquals("好", body.toString());
    }

    @Test
    @DisplayName("心跳注释行映射成保活分片")
    void heartbeatCommentBecomesKeepalive() {
        String sse = ": keepalive\n\n" + frame("{\"content\":\"x\"}") + finishFrame("stop");
        List<ChatChunk> chunks = drain(streamOf(sse));
        assertTrue(chunks.get(0).delta() == null || chunks.get(0).delta().isEmpty(),
                "心跳分片不应带正文");
        assertFalse(chunks.get(0).last());
    }

    @Test
    @DisplayName("读取两次后 close 幂等，不抛异常")
    void closeIsIdempotent() {
        ChatStream stream = streamOf(frame("{\"content\":\"x\"}") + finishFrame("stop"));
        stream.next();
        stream.close();
        stream.close();
        assertNull(stream.next(), "关闭后 next() 返回 null");
    }

    // ------------------------------------------------------------------
    // URL 与错误映射
    // ------------------------------------------------------------------

    @Test
    @DisplayName("joinUrl：baseUrl 带尾斜杠、path 不带前导斜杠都能拼对")
    void joinUrlVariants() {
        assertEquals("http://127.0.0.1:3425/v1/chat/completions",
                OpenAiCompatibleAdapter.joinUrl("http://127.0.0.1:3425/v1", "/chat/completions"));
        assertEquals("http://127.0.0.1:3425/v1/chat/completions",
                OpenAiCompatibleAdapter.joinUrl("http://127.0.0.1:3425/v1/", "/chat/completions"));
        assertEquals("http://127.0.0.1:3425/v1/chat/completions",
                OpenAiCompatibleAdapter.joinUrl("http://127.0.0.1:3425/v1", "chat/completions"));
        assertEquals("http://127.0.0.1:3425/v1/chat/completions",
                OpenAiCompatibleAdapter.joinUrl("http://127.0.0.1:3425/v1", null),
                "path 缺省时用 /chat/completions");
    }

    @Test
    @DisplayName("库协议常量与 Java 枚举的差异被显式声明（OPENAI_COMPATIBLE vs OPENAI）")
    void dbProtocolConstantIsDeclared() {
        assertEquals("OPENAI_COMPATIBLE", OpenAiCompatibleAdapter.DB_PROTOCOL_OPENAI_COMPATIBLE,
                "库里的协议值是 OPENAI_COMPATIBLE，枚举是 OPENAI——任何地方都不能 valueOf");
    }

    @Test
    @DisplayName("404 映射成 MODEL_NOT_AVAILABLE 且不重试")
    void unknownModelMapsToNotAvailable() {
        OpenAiCompatibleAdapter adapter = newAdapter();
        ModelUpstreamException e = adapter.toUpstreamException(404,
                "{\"error\":{\"type\":\"not_found_error\",\"message\":\"magpie knows no model \\\"x\\\"\"}}",
                "chat");
        assertEquals(ErrorCode.MODEL_NOT_AVAILABLE, e.errorCode());
        assertFalse(e.retryable(), "模型不存在重试也不会成功");
        assertEquals(404, e.upstreamStatus());
        assertEquals("not_found_error", e.upstreamCode());
    }

    @Test
    @DisplayName("429 映射成 MODEL_RATE_LIMITED 且可重试")
    void rateLimitIsRetryable() {
        OpenAiCompatibleAdapter adapter = newAdapter();
        ModelUpstreamException e = adapter.toUpstreamException(429, "{\"error\":{\"message\":\"slow down\"}}", "chat");
        assertEquals(ErrorCode.MODEL_RATE_LIMITED, e.errorCode());
        assertTrue(e.retryable());
    }

    @Test
    @DisplayName("401/402 不重试：重试只会让用户被多扣一次或继续被拒")
    void authAndQuotaAreNotRetryable() {
        OpenAiCompatibleAdapter adapter = newAdapter();
        assertEquals(ErrorCode.APIKEY_INVALID,
                adapter.toUpstreamException(401, "{}", "chat").errorCode());
        assertFalse(adapter.toUpstreamException(401, "{}", "chat").retryable());
        assertEquals(ErrorCode.APIKEY_QUOTA,
                adapter.toUpstreamException(402, "{}", "chat").errorCode());
        assertFalse(adapter.toUpstreamException(402, "{}", "chat").retryable());
    }

    @Test
    @DisplayName("5xx 映射成 MODEL_UPSTREAM_ERROR 且可重试")
    void serverErrorIsRetryable() {
        OpenAiCompatibleAdapter adapter = newAdapter();
        ModelUpstreamException e = adapter.toUpstreamException(503, "upstream boom", "chat");
        assertEquals(ErrorCode.MODEL_UPSTREAM_ERROR, e.errorCode());
        assertTrue(e.retryable());
    }

    @Test
    @DisplayName("异常摘要不含密钥：describe() 只截上游正文")
    void describeIsSafe() {
        OpenAiCompatibleAdapter adapter = newAdapter();
        ModelUpstreamException e = adapter.toUpstreamException(500,
                "x".repeat(1000), "chat");
        String desc = e.describe();
        assertTrue(desc.length() < 400, "摘要必须截断，避免整段上游正文进日志");
    }

    private static OpenAiCompatibleAdapter newAdapter() {
        return new OpenAiCompatibleAdapter(
                java.net.http.HttpClient.newBuilder().build(),
                MAPPER,
                "diewei-test/1.0");
    }
}
