package com.diewei.application.chat;

import java.util.List;

/**
 * 消息分页视图。
 *
 * <p>{@code nextCursor} 是「继续往前翻」的 seq。历史上用 seq 做游标是安全的：
 * seq 在一个会话内单调递增且唯一（{@code ux_message_conv_seq}），不会像
 * 时间戳那样因为并发出现重复值。
 */
public record MessageListView(
        List<MessageView> items,
        String nextCursor,
        boolean hasMore) {
}
