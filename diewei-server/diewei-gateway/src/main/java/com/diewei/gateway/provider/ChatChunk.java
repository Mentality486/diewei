package com.diewei.gateway.provider;

/**
 * 流的一个分片。
 *
 * <p>三类分片：①只带 {@code delta} 的增量；②只带 {@code finishReason} 的终止；
 * ③两者都空的保活（适配器把上游的 `: keepalive` 或空 SSE 帧映射成它，避免上层误判为结束）。
 *
 * @param delta        增量文本；无增量为空串（<b>不是 null</b>，省掉上层判空）
 * @param finishReason 终止原因：{@code stop} / {@code length} / {@code content_filter}；
 *                     未结束为 {@code null}
 * @param usage        token 用量；通常只在最后一片出现
 * @param last         是否为最后一片
 */
public record ChatChunk(String delta, String finishReason, Usage usage, boolean last) {

    /** 归一化后的 token 用量。 */
    public record Usage(int inputTokens, int outputTokens, int cachedTokens, boolean estimated) {

        /** 总 token。 */
        public int totalTokens() {
            return inputTokens + outputTokens;
        }
    }

    /** 保活分片：无增量、未结束。 */
    public static ChatChunk heartbeat() {
        return new ChatChunk("", null, null, false);
    }

    /** 增量分片。 */
    public static ChatChunk delta(String text) {
        return new ChatChunk(text, null, null, false);
    }

    /** 终止分片。 */
    public static ChatChunk done(String finishReason, Usage usage) {
        return new ChatChunk("", finishReason, usage, true);
    }

    /** 是否携带正文增量。 */
    public boolean hasDelta() {
        return delta != null && !delta.isEmpty();
    }
}
