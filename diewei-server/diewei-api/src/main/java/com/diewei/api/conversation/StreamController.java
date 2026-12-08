package com.diewei.api.conversation;

import com.diewei.application.chat.ChatStreamService;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.context.TenantContext;
import com.diewei.common.context.TenantPrincipal;
import com.diewei.security.filter.FilterErrorWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 流式对话（SSE）。
 *
 * <p><b>为什么是独立 controller</b>：这个端点返回 {@code text/event-stream}，
 * 不返回 {@code ApiResponse}，异常处理路径也与其余接口完全不同
 * （一旦开始吐流就不能再改状态码，错误只能作为 {@code error} 事件发出）。
 * 混在 {@link MessageController} 里会让那个类的每个方法都要考虑「这个是不是流」。
 *
 * <p><b>为什么用一次性票据而不是只认 Bearer</b>：浏览器原生 {@code EventSource}
 * 不能设请求头，App 端也常把 SSE 交给系统网络库。把长期 Token 放 Query 会进
 * 浏览器历史与代理日志。票据只能用一次、只活 5 分钟、只对一条消息有效。
 *
 * <p><b>票据校验失败发生在开流之前</b>，所以这些错误仍然可以是正常的
 * JSON 响应（1304/1305/1310 都有明确 HTTP 状态码）。只有「流已经开始之后」
 * 的错误才走 {@code error} 事件。
 */
@RestController
@RequestMapping("/api/v1/conversations")
public class StreamController {

    private static final Logger log = LoggerFactory.getLogger(StreamController.class);

    /** SSE 超时：比服务端自己的 10 分钟上限多给 30 秒，让服务端先收尾。 */
    private static final long EMITTER_TIMEOUT_MS = 630_000L;

    /**
     * 虚拟线程执行器。
     *
     * <p>SSE 的关键属性是「一个连接占一个线程，但绝大多数时间在等上游」。
     * 用平台线程池的话 200 个连接就把 Tomcat 线程吃光；虚拟线程可以开到上万。
     * 这正是本项目 {@code spring.threads.virtual.enabled=true} 的用法。
     */
    private static final ExecutorService STREAM_EXECUTOR =
            Executors.newVirtualThreadPerTaskExecutor();

    private final ChatStreamService chatStreamService;
    private final ObjectMapper objectMapper;

    public StreamController(ChatStreamService chatStreamService, ObjectMapper objectMapper) {
        this.chatStreamService = chatStreamService;
        this.objectMapper = objectMapper;
    }

    /**
     * 建立 SSE 连接。
     *
     * <p>{@code resumeMessageId} 与 {@code lastEventId} 都能续传：前者用于「刷新页面后
     * 接着看这条消息」，后者是 {@code EventSource} 自动重连时浏览器自己带的头。
     * 两者同时存在时以 {@code resumeMessageId} 为准（它更明确）。
     */
    @GetMapping(value = "/{id}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable Long id,
                             @RequestParam(required = false) String ticket,
                             @RequestParam(required = false) Long resumeMessageId,
                             @RequestParam(required = false) String lastEventId,
                             HttpServletResponse response) {
        // 这里不能用 Identity.tenantId()/userId()：它们要求 TenantContext 非空，
        // 而「只带票据」的请求恰恰没有 Bearer。主体交给 open(...) 决定
        TenantPrincipal principal = TenantContext.peek();
        Long tenantId = principal == null ? null : principal.tenantId();
        Long userId = principal == null ? null : principal.userId();

        // 开流之前的所有校验都抛 BizException，由全局异常处理器给出正常 JSON 响应。
        // 到了这里还没开始写字节，客户端能正确看到 403/410/429
        ChatStreamService.StreamHandle handle;
        try {
            handle = chatStreamService.open(tenantId, userId, id,
                    ticket, resumeMessageId != null ? resumeMessageId
                            : parseMessageId(lastEventId));
        } catch (BizException e) {
            // open 失败：票据可能未被消费、消息仍是 PENDING，交给 StaleTurnReaper 回收即可，
            // 这里不能标 FAILED（否则一条本可被合法重放的消息被打死）
            try {
                FilterErrorWriter.write(response, e.errorCode(), e.displayMessage());
            } catch (IOException io) {
                log.debug("写流式鉴权错误失败：{}", io.getMessage());
            }
            return null;
        }

        // 到这里 open() 已成功：票据已消费、消息已被 claimActive 占用、且发票据时已预扣额度。
        // 若紧接着占并发名额失败（1310），这条流永远不会 run()，预扣与占用标记必须立刻归还，
        // 否则 reserved_amount 要等 StaleTurnReaper 几分钟后才回收（B1b 压测发现的泄漏）。
        try {
            chatStreamService.acquireSlot(handle.userId());
        } catch (BizException e) {
            chatStreamService.abortClaimed(handle.tenantId(), handle.userId(), handle.messageId());
            try {
                FilterErrorWriter.write(response, e.errorCode(), e.displayMessage());
            } catch (IOException io) {
                log.debug("写流式并发上限错误失败：{}", io.getMessage());
            }
            return null;
        }

        Long messageId = handle.messageId();
        // 主体一律取自 handle：只带票据时它就是票据里的主体，后续查库全靠它
        Long streamTenantId = handle.tenantId();
        Long streamUserId = handle.userId();
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);

        // 三个回调都必须存在：缺 onCompletion 时连接正常关闭不会归还并发名额，
        // 用户连开 3 次对话后就永久 1310
        emitter.onCompletion(() -> chatStreamService.releaseSlot(streamUserId, messageId));
        emitter.onTimeout(() -> {
            chatStreamService.releaseSlot(streamUserId, messageId);
            emitter.complete();
        });
        emitter.onError(t -> chatStreamService.releaseSlot(streamUserId, messageId));

        STREAM_EXECUTOR.execute(() -> {
            try {
                chatStreamService.run(streamTenantId, streamUserId, id, messageId,
                        new SseEventSink(emitter, objectMapper));
            } catch (RuntimeException e) {
                log.error("流式任务异常 conversationId={} messageId={}：{}", id, messageId, e.getMessage());
                try {
                    emitter.completeWithError(e);
                } catch (RuntimeException ignored) {
                    // 连接已断：emitter 自己已经收尾了
                }
            } finally {
                chatStreamService.releaseSlot(streamUserId, messageId);
            }
        });
        return emitter;
    }

    /** {@code Last-Event-ID} 可能是纯数字（消息 id）或「未知」，解析失败按没有处理。 */
    private static Long parseMessageId(String lastEventId) {
        if (lastEventId == null || lastEventId.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(lastEventId.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 把应用层事件写成 SSE 帧。
     *
     * <p>写失败一律吞掉并置 {@code broken}：客户端断线后每一次 {@code send} 都会抛
     * {@code IOException}，如果每次都往上抛，一次断线会在日志里刷出几十行同样的栈。
     * 真正的清理在 {@code onError}/{@code onCompletion}。
     */
    private static final class SseEventSink implements ChatStreamService.EventSink {

        private final SseEmitter emitter;
        private final ObjectMapper objectMapper;
        private volatile boolean broken;

        SseEventSink(SseEmitter emitter, ObjectMapper objectMapper) {
            this.emitter = emitter;
            this.objectMapper = objectMapper;
        }

        @Override
        public void event(long id, String name, Object data) {
            if (broken) {
                return;
            }
            try {
                emitter.send(SseEmitter.event()
                        .id(String.valueOf(id))
                        .name(name)
                        .data(objectMapper.writeValueAsString(data), MediaType.TEXT_PLAIN));
            } catch (IOException | RuntimeException e) {
                broken = true;
            }
        }

        @Override
        public void comment(String text) {
            if (broken) {
                return;
            }
            try {
                // 注释行（冒号开头）不会触发 EventSource 的 message 事件，
                // 只用来阻止中间代理把空闲连接掐掉
                emitter.send(SseEmitter.event().comment(text));
            } catch (IOException | RuntimeException e) {
                broken = true;
            }
        }

        @Override
        public void complete() {
            if (broken) {
                return;
            }
            try {
                emitter.complete();
            } catch (RuntimeException e) {
                broken = true;
            }
        }

        @Override
        public void error(Throwable t) {
            if (broken) {
                return;
            }
            try {
                emitter.completeWithError(t);
            } catch (RuntimeException e) {
                broken = true;
            }
        }
    }
}
