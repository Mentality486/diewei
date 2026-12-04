package com.diewei.api.conversation;

import com.diewei.api.common.Identity;
import com.diewei.api.conversation.dto.RegenerateRequest;
import com.diewei.api.conversation.dto.SendMessageRequest;
import com.diewei.application.chat.MessageListView;
import com.diewei.application.chat.MessageService;
import com.diewei.application.chat.MessageView;
import com.diewei.application.chat.SendMessageCommand;
import com.diewei.application.chat.SendMessageView;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 消息接口（API_SPEC §5.2，5 个端点）+ 会话下挂的两个消息端点。
 *
 * <p><b>{@code Idempotency-Key} 是必填的</b>（契约明写，1013 {@code IDEMPOTENCY_KEY_REQUIRED}）。
 * 客户端重试、网络抖动重发、用户连点两次发送，这三个场景都会产生重复请求；
 * 没有幂等键就只能靠「内容相同」去猜，而「同一句话问两遍」是完全合法的用法。
 *
 * <p><b>为什么 {@code @RequestHeader(required = false)} 而不是 {@code required = true}</b>：
 * 交给 {@code required=true} 的话，缺头会变成 Spring 的
 * {@code MissingRequestHeaderException}，被兜底异常处理器转成 1007/400，
 * 而契约要求的是 1013 + 明确文案。只有自己判、自己抛，才能给出正确的业务码。
 */
@RestController
@RequestMapping("/api/v1")
public class MessageController {

    private final MessageService messageService;

    public MessageController(MessageService messageService) {
        this.messageService = messageService;
    }

    /** 消息列表。{@code order=asc|desc}，游标是 seq。 */
    @GetMapping("/conversations/{id}/messages")
    public ApiResponse<MessageListView> list(@PathVariable Long id,
                                             @RequestParam(required = false) String order,
                                             @RequestParam(required = false) Long beforeSeq,
                                             @RequestParam(required = false) Long afterSeq,
                                             @RequestParam(defaultValue = "30") int limit) {
        return ApiResponse.ok(messageService.list(
                Identity.tenantId(), Identity.userId(), id, order, beforeSeq, afterSeq, limit));
    }

    /**
     * 发送消息。
     *
     * <p>{@code stream=true} 返回票据，客户端随后建 SSE；{@code stream=false}
     * 同步等上游返回完整结果。
     */
    @PostMapping("/conversations/{id}/messages")
    public ApiResponse<SendMessageView> send(
            @PathVariable Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody SendMessageRequest request) {
        requireIdempotencyKey(idempotencyKey);
        SendMessageView view = messageService.send(
                Identity.tenantId(), Identity.userId(), id,
                new SendMessageCommand(
                        request.content(),
                        request.clientMessageId(),
                        request.mediaAssetIds() == null ? java.util.List.of() : request.mediaAssetIds(),
                        request.useKnowledge(),
                        request.spaceId(),
                        request.stream()),
                idempotencyKey.trim());
        return ApiResponse.ok(view);
    }

    /** 消息详情。 */
    @GetMapping("/messages/{id}")
    public ApiResponse<MessageView> get(@PathVariable Long id) {
        return ApiResponse.ok(messageService.get(Identity.tenantId(), Identity.userId(), id));
    }

    /** 取消生成。已生成的部分保留，状态置 CANCELLED。 */
    @PostMapping("/messages/{id}/cancel")
    public ApiResponse<MessageView> cancel(@PathVariable Long id) {
        return ApiResponse.ok(messageService.cancel(Identity.tenantId(), Identity.userId(), id));
    }

    /**
     * 重新生成。
     *
     * <p>幂等键优先取请求头，缺省回退到 body 里的 {@code idempotencyKey}
     * （契约在 body 里也声明了它，老客户端可能只传 body）。
     */
    @PostMapping("/messages/{id}/regenerate")
    public ApiResponse<SendMessageView> regenerate(
            @PathVariable Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String headerKey,
            @Valid @RequestBody(required = false) RegenerateRequest request) {
        String key = headerKey != null && !headerKey.isBlank()
                ? headerKey.trim()
                : (request == null ? null : request.idempotencyKey());
        requireIdempotencyKey(key);
        String modelCode = request == null ? null : request.modelCode();
        return ApiResponse.ok(messageService.regenerate(
                Identity.tenantId(), Identity.userId(), id, modelCode, key));
    }

    /** 删除消息。只允许删失败/已取消的（1312）。 */
    @DeleteMapping("/messages/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        messageService.delete(Identity.tenantId(), Identity.userId(), id);
        return ApiResponse.ok();
    }

    private static void requireIdempotencyKey(String key) {
        if (key == null || key.isBlank()) {
            throw new BizException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED,
                    "缺少 Idempotency-Key 请求头");
        }
    }
}
