package com.diewei.application.chat;

import java.util.List;

/**
 * 发消息命令。
 *
 * @param content         正文，已由 Controller 做长度校验（≤8000）
 * @param clientMessageId 客户端本地 id，用于「发送失败重试时去重」，与
 *                        HTTP 头的 {@code Idempotency-Key} 是两层：
 *                        前者防「同一个气泡点两次」，后者防「网络重传」
 * @param mediaAssetIds   媒体 id，本批只支持图片（VISION 校验用）
 * @param useKnowledge    是否检索知识库，本批未实现检索（第 6 批），先记下
 * @param spaceId         知识空间，配合 useKnowledge
 * @param stream          是否走 SSE；false 时本接口同步等完整结果
 */
public record SendMessageCommand(
        String content,
        String clientMessageId,
        List<Long> mediaAssetIds,
        Boolean useKnowledge,
        Long spaceId,
        Boolean stream) {
}
