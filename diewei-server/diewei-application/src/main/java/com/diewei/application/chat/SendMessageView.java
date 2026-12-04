package com.diewei.application.chat;

/**
 * 发消息响应（对应契约 {@code SendMessageResponse}）。
 *
 * <p>{@code streamTicket}/{@code streamUrl} 只在 {@code stream=true} 时给。
 * 票据是<b>一次性</b>的：SSE 的鉴权不能放 Query 里的长期 Token（会进
 * 浏览器历史、代理日志、Referer），所以先换一张只能用一次的短票据。
 *
 * @param estimatedCost      <b>预估消耗的 token 数</b>（契约 {@code estimatedCost} 是 int32）。
 *                           取的是实际预扣的额度，不是「单价 × 猜的 token 数」——
 *                           后者对没有定价的模型只能编，编出来的数字比没有更糟
 * @param quotaBalanceAfter  预扣后的可用额度
 */
public record SendMessageView(
        Long messageId,
        long seq,
        Long assistantMessageId,
        String streamTicket,
        String streamUrl,
        Integer estimatedCost,
        Long quotaBalanceAfter) {
}
