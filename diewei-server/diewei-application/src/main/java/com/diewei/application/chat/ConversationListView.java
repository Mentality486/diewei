package com.diewei.application.chat;

/**
 * 会话列表视图。
 *
 * <p>用户端<b>不返回 total</b>（D-044）：会话会随对话不断新增，返回总数意味着
 * 每次翻页都要多跑一次 {@code count(*)}，而这个数字对用户没有意义——
 * 「你有 37 个会话」不帮助他决定下一步。有没有下一页由 {@code hasMore} 回答。
 */
public record ConversationListView(
        java.util.List<ConversationView> items,
        String nextCursor,
        boolean hasMore) {
}
