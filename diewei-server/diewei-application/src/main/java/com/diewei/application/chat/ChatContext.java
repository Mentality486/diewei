package com.diewei.application.chat;

import java.util.List;

/**
 * 已解析的对话上下文：发给模型的 system prompt + 历史消息。
 *
 * <p>单独成型是因为「拼 prompt」这件事有三处要用（同步回复、SSE、重生成），
 * 而它涉及人格、行为规则、设置项、历史截断四份数据。三处各写一遍必然
 * 出现「同步回复带了人格、SSE 忘了带」这种只有用户能发现的不一致。
 *
 * @param systemPrompt 人格 + 行为规则 + 额外提示词拼成的系统提示
 * @param history      历史轮次，按 seq 升序，已按 {@code history_message_limit} 截断
 */
public record ChatContext(String systemPrompt, List<ChatTurn> history) {

    /** 一轮历史。role 只可能是 {@code USER}/{@code ASSISTANT}。 */
    public record ChatTurn(String role, String content) {
    }
}
