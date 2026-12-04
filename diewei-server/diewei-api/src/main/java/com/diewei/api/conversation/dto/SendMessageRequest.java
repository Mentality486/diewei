package com.diewei.api.conversation.dto;

import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 发送消息（契约 {@code SendMessageRequest}，api_schemas.py:575）。
 *
 * <p><b>幂等键不在这里</b>：它走 HTTP 头 {@code Idempotency-Key}。放进 body 会让
 * 「重试时忘了带」变成静默重复发送——头是拦截层和客户端 SDK 都会保留的东西。
 *
 * <p><b>{@code content} 刻意不加 {@code @Size}</b>：加了会在参数校验阶段被拦成
 * {@code 1001 INVALID_PARAM}，而契约给这个端点定义的是 {@code 1307 MESSAGE_TOO_LONG}。
 * 长度判定交给 {@code ChatService.validateContent}，它同时能按字符/码点区分处理，
 * 也能把「超长」与「为空」给出不同提示。
 */
public record SendMessageRequest(
        String content,

        @Size(max = 64, message = "clientMessageId 不能超过 64 个字符")
        String clientMessageId,

        @Size(max = 4, message = "单条消息最多附带 4 个媒体")
        List<Long> mediaAssetIds,

        Boolean useKnowledge,

        Long spaceId,

        Boolean stream) {
}
