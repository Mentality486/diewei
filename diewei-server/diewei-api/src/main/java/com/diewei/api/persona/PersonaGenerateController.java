package com.diewei.api.persona;

import com.diewei.api.common.Identity;
import com.diewei.api.memory.dto.PersonaGenerateRequest;
import com.diewei.application.persona.PersonaGenerateService;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.context.TenantContext;
import com.diewei.common.context.TenantPrincipal;
import com.diewei.security.filter.FilterErrorWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 引导式人格生成（契约 {@code POST /api/v1/personas/generate}，SSE）。
 *
 * <p>与 {@code StreamController}（发消息流）的区别：
 * <ul>
 *   <li><b>没有票据</b>：本接口不是 {@code EventSource} 场景——前端用
 *       {@code fetch + ReadableStream} 就能带 Bearer 头，不需要把令牌塞进 URL，
 *       所以不出票据、不透传 {@code /stream} 路径。</li>
 *   <li><b>没有续传</b>：人格生成不落库（D-046），断了就是没生成，重来即可。</li>
 *   <li><b>超时更短</b>：一次人格生成正常 10~30 秒，给 3 分钟足够；
 *       照搬对话的 10 分钟会让用户以为卡死。</li>
 * </ul>
 */
@Slf4j
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class PersonaGenerateController {

    /** 一次生成的 SSE 超时（3 分钟）。 */
    private static final long EMITTER_TIMEOUT_MS = 180_000L;
    /** 心跳间隔（15 秒，与对话流一致：Nginx 默认 60 秒断空闲连接）。 */
    private static final long HEARTBEAT_INTERVAL_MS = 15_000L;

    /** 生成是纯 CPU 等待（上游 IO），用虚拟线程池即可，不必占 Tomcat 工作线程。 */
    private static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private final PersonaGenerateService generateService;
    private final ObjectMapper objectMapper;

    /**
     * 生成人格（{@code text/event-stream}）。
     *
     * <p>参数校验失败要在<b>开流之前</b>返回正常 JSON 错误（1001 等），
     * 否则客户端收到的是 200 + 一个空事件流，前端会一直转圈。
     */
    @PostMapping(value = "/personas/generate", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter generate(@Valid @RequestBody PersonaGenerateRequest request,
                               HttpServletResponse response) {
        TenantPrincipal principal = TenantContext.peek();
        if (principal == null || principal.userId() == null) {
            // 理论上 AuthorizationFilter 已经拦掉了；这里是防御性的：
            // 一旦过滤器顺序被人改坏，宁可 401 也不要拿 null 用户去记账。
            writeEarlyError(response, ErrorCode.UNAUTHENTICATED, null);
            return null;
        }
        Long tenantId = principal.tenantId();
        Long userId = principal.userId();

        List<PersonaGenerateService.PersonaAnswer> answers = new ArrayList<>(request.answers().size());
        for (PersonaGenerateRequest.PersonaAnswer answer : request.answers()) {
            answers.add(new PersonaGenerateService.PersonaAnswer(answer.questionKey(), answer.answer()));
        }

        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        SseSink sink = new SseSink(emitter, objectMapper);
        emitter.onCompletion(sink::markClosed);
        emitter.onTimeout(() -> {
            sink.markClosed();
            emitter.complete();
        });
        emitter.onError(error -> sink.markClosed());

        EXECUTOR.submit(() -> {
            try {
                generateService.generate(tenantId, userId, request.styleHint(), request.modelCode(),
                        PersonaGenerateService.pairs(answers), sink);
            } catch (BizException e) {
                sink.event("error", Map.of("code", e.errorCode().code(), "message", e.displayMessage()));
                sink.complete();
            } catch (RuntimeException e) {
                log.error("人格生成失败 tenantId={}：{}", tenantId, e.getMessage(), e);
                sink.event("error", Map.of("code", "1099", "message", "生成失败，请稍后重试"));
                sink.complete();
            }
        });
        return emitter;
    }

    /**
     * 开流前写错误响应。
     *
     * <p>{@link FilterErrorWriter#write} 声明了 {@code IOException}（它要写 servlet 输出流）。
     * SSE 端点不能把 {@code IOException} 往外抛给框架——框架会再试一次
     * {@code completeWithError}，而此时响应已经提交，最终变成一个「半截 JSON」。
     * 所以这里就地吞掉：写不出去说明连接已经断了，没有别的事可做。
     */
    private void writeEarlyError(HttpServletResponse response, ErrorCode code, String message) {
        try {
            FilterErrorWriter.write(response, code, message);
        } catch (IOException e) {
            log.debug("写人格生成鉴权错误失败：{}", e.getMessage());
        }
    }

    /**
     * SSE 出口。
     *
     * <p>写失败必须<b>吞掉</b>：客户端关页面时 {@code emitter.send} 会抛
     * {@code IllegalStateException}，让它冒到虚拟线程里只会产生一堆
     * 「连接已断开」的 error 日志，而业务侧什么都没做错。
     */
    private static final class SseSink implements PersonaGenerateService.Sink {

        private final SseEmitter emitter;
        private final ObjectMapper objectMapper;
        private volatile boolean closed;

        private SseSink(SseEmitter emitter, ObjectMapper objectMapper) {
            this.emitter = emitter;
            this.objectMapper = objectMapper;
        }

        void markClosed() {
            closed = true;
        }

        @Override
        public void event(String name, Object data) {
            if (closed) {
                return;
            }
            try {
                emitter.send(SseEmitter.event()
                        .name(name)
                        .data(objectMapper.writeValueAsString(data), MediaType.TEXT_PLAIN));
            } catch (IOException | RuntimeException e) {
                closed = true;
            }
        }

        @Override
        public void comment(String text) {
            if (closed) {
                return;
            }
            try {
                emitter.send(SseEmitter.event().comment(text));
            } catch (IOException | RuntimeException e) {
                closed = true;
            }
        }

        @Override
        public void complete() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                emitter.complete();
            } catch (RuntimeException e) {
                // 已经完成或已断开，无需处理
            }
        }

        @Override
        public void error(Throwable error) {
            complete();
        }
    }
}
