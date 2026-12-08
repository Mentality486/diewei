package com.diewei.application.chat;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.enums.MessageStatus;
import com.diewei.common.port.ExpiringStore;
import com.diewei.domain.conversation.entity.Message;
import com.diewei.domain.conversation.mapper.MessageMapper;
import com.diewei.gateway.error.ModelUpstreamException;
import com.diewei.gateway.provider.ChatChunk;
import com.diewei.gateway.provider.ChatStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 流式生成的编排：并发闸、票据、增量转发、取消感知、断线续传缓冲。
 *
 * <p><b>为什么并发闸在这里而不是限流过滤器</b>：{@code chat.stream} 在
 * {@code tools/api/api_endpoints.py} 里是 {@code CONCURRENCY} 型策略，
 * 而 {@code RateLimitFilter} 对并发型策略<b>直接放行</b>——它拿不到「流结束」的
 * 时刻，也无法在连接被掐断时可靠归还许可。所以 1310 必须由持有着流的这一层管。
 *
 * <p><b>为什么不给 SSE 套事务</b>（架构约束 I-2）：一条流可能挂 10 分钟，
 * 期间持续持有数据库连接会把连接池耗尽、并让 MVCC 快照长期不回收。
 * 所以只有「写助手消息状态」那几次短暂操作各自开事务，转发阶段一个事务都不开。
 *
 * <p><b>取消怎么感知</b>：不能每收到一个分片就查一次库（一次对话几百次查询）。
 * 用「最多每秒查一次」的节流：用户点取消到生效最多晚 1 秒，
 * 而代价是每条流过百次查询降到十几次。
 */
@Service
public class ChatStreamService {

    private static final Logger log = LoggerFactory.getLogger(ChatStreamService.class);

    /** 每用户同时最多几条流（与契约的 {@code chat.stream} 一致）。 */
    public static final int MAX_CONCURRENT_PER_USER = 3;
    /** 连接上限：契约明写 10 分钟。 */
    public static final Duration MAX_CONNECTION_DURATION = Duration.ofMinutes(10);
    /** 续传缓冲保留 1 小时（契约）。 */
    private static final Duration BUFFER_TTL = Duration.ofHours(1);
    /** 心跳间隔：契约 15 秒。中间代理常见的空闲超时是 30~60 秒。 */
    private static final long HEARTBEAT_INTERVAL_MS = 15_000L;
    /** 取消检查的最小间隔。 */
    private static final long CANCEL_CHECK_INTERVAL_MS = 1_000L;
    /** 缓冲刷盘间隔：逐 token 写 Redis 会把 Redis 打满。 */
    private static final long BUFFER_FLUSH_INTERVAL_MS = 600L;

    private static final String BUFFER_PREFIX = "stream:";
    private static final String DONE_SUFFIX = ":done";
    private static final String ACTIVE_SUFFIX = ":active";

    /** 每用户当前在跑的流数。单实例内存计数：本批是模块化单体，没有跨节点需求。 */
    private final ConcurrentHashMap<Long, AtomicInteger> inFlight = new ConcurrentHashMap<>();

    private final MessageService messageService;
    private final ChatService chatService;
    private final MessageMapper messageMapper;
    private final ExpiringStore store;

    public ChatStreamService(MessageService messageService,
                             ChatService chatService,
                             MessageMapper messageMapper,
                             ExpiringStore store) {
        this.messageService = messageService;
        this.chatService = chatService;
        this.messageMapper = messageMapper;
        this.store = store;
    }

    /**
     * 一条流的事件出口。
     *
     * <p>用接口而不是直接依赖 {@code SseEmitter}：应用层不该知道 MVC 的传输细节，
     * 也方便单测里用一个记录用的假实现验证事件序列。
     */
    public interface EventSink {

        /** 发一个具名事件，{@code id} 是本连接内的事件序号。 */
        void event(long id, String name, Object data);

        /** 发心跳注释行（{@code :keepalive}）。 */
        void comment(String text);

        /** 正常结束。 */
        void complete();

        /** 异常结束：{@code SseEmitter} 需要拿到异常才会关闭连接。 */
        void error(Throwable t);
    }

    /**
     * 开流所需的解析结果。
     *
     * <p>{@code tenantId}/{@code userId} 由 {@link #open} 决定：带 Bearer 时是登录主体，
     * 只带票据时是票据里的主体。后续 {@link #run} 一律用这两个值查库，
     * 不再碰 {@code TenantContext}——SSE 在异步线程里跑，那里已经没有请求上下文了。
     */
    public record StreamHandle(Long messageId, Long conversationId, long seq, String modelCode,
                               Long tenantId, Long userId) {
    }

    /**
     * 校验并开一条流。
     *
     * <p>校验顺序即失败时的报错顺序，刻意如此：先确认会话归属（1301），
     * 再确认会话可写（1309），最后才占并发名额（1310）——否则一个已经归档的会话
     * 会先把用户的 3 个并发名额吃掉 1 个。
     *
     * @param ticket 一次性票据。<b>有票据时以票据里的主体为准</b>，{@code tenantId}/
     *               {@code userId} 传 null 即可——浏览器原生 {@code EventSource}
     *               不能设请求头，这条路必须能只凭票据走通
     */
    public StreamHandle open(Long tenantId, Long userId, Long conversationId,
                             String ticket, Long resumeMessageId) {
        Long effectiveTenant = tenantId;
        Long effectiveUser = userId;

        Message assistant;
        if (resumeMessageId != null) {
            // 续传按当前登录主体鉴权（此时一定已经过 Bearer 校验）
            if (effectiveTenant == null || effectiveUser == null) {
                throw new BizException(ErrorCode.STREAM_TICKET_INVALID,
                        "续传必须带登录令牌，或改用票据");
            }
            assistant = messageMapper.findById(effectiveTenant, resumeMessageId)
                    .filter(m -> Message.ROLE_ASSISTANT.equals(m.getRole()))
                    .filter(m -> conversationId.equals(m.getConversationId()))
                    .orElseThrow(() -> new BizException(ErrorCode.MESSAGE_NOT_FOUND,
                            "resumeMessageId 不属于该会话"));
        } else {
            MessageService.StreamTicket parsed = effectiveTenant == null || effectiveUser == null
                    ? messageService.consumeTicket(ticket)
                    : messageService.consumeTicket(effectiveTenant, effectiveUser, ticket);
            if (!conversationId.equals(parsed.conversationId())) {
                throw new BizException(ErrorCode.STREAM_TICKET_INVALID,
                        "票据与路径中的会话不一致");
            }
            // 票据里的主体就是本次请求的主体（无论是票据独鉴还是 Bearer + 票据）
            effectiveTenant = parsed.tenantId();
            effectiveUser = parsed.userId();
            assistant = messageMapper.findById(effectiveTenant, parsed.assistantId())
                    .orElseThrow(() -> new BizException(ErrorCode.MESSAGE_NOT_FOUND));
        }

        // 归属校验放在拿到主体之后：路径里的会话必须属于该主体，否则 A 能读 B 的会话
        messageService.requireStreamable(effectiveTenant, effectiveUser, conversationId);

        // 同一个助手消息只能有一条流在跑：两条流会各写各的缓冲，最终落库内容互相覆盖
        if (!claimActive(assistant.getId())) {
            throw new BizException(ErrorCode.STREAM_ALREADY_ACTIVE,
                    "该消息已有一条进行中的流");
        }
        return new StreamHandle(assistant.getId(), conversationId,
                assistant.getSeq() == null ? 0L : assistant.getSeq(), null,
                effectiveTenant, effectiveUser);
    }

    /**
     * 占用并发名额。失败抛 1310。
     *
     * <p>用 {@code compute} 原子地「加一并判断」，而不是先 get 再 put：
     * 后者在并发 5 个请求同时进来时会全部读到 2，然后全部放行。
     */
    public void acquireSlot(Long userId) {
        AtomicInteger holder = inFlight.computeIfAbsent(userId, k -> new AtomicInteger());
        if (holder.incrementAndGet() > MAX_CONCURRENT_PER_USER) {
            holder.decrementAndGet();
            throw new BizException(ErrorCode.STREAM_CONCURRENCY_LIMIT,
                    "同时进行的流式对话已达上限（" + MAX_CONCURRENT_PER_USER + " 条）");
        }
    }

    /** 归还并发名额与「进行中」标记。必须放 finally，否则连接异常时名额永久泄漏。 */
    public void releaseSlot(Long userId, Long messageId) {
        AtomicInteger holder = inFlight.get(userId);
        if (holder != null) {
            holder.updateAndGet(v -> v > 0 ? v - 1 : 0);
        }
        if (messageId != null) {
            store.delete(bufferKey(messageId) + ACTIVE_SUFFIX);
        }
    }

    /**
     * 执行一条流。
     *
     * <p>三种情形：
     * <ol>
     *   <li>消息已是终态：只回放缓冲内容 + 一个 done 事件（刷新页面时的常见情况）。</li>
     *   <li>消息未开始（PENDING）：真正调上游，边收边发边攒缓冲。</li>
     *   <li>消息进行中但本进程没有对应的流：说明上一个连接断了，
     *       回放缓冲后按「等待缓冲增长」的方式续传。</li>
     * </ol>
     */
    public void run(Long tenantId, Long userId, Long conversationId, Long messageId,
                    EventSink sink) {
        Message assistant = messageMapper.findById(tenantId, messageId)
                .orElseThrow(() -> new BizException(ErrorCode.MESSAGE_NOT_FOUND));
        String status = assistant.getStatus();
        boolean terminal = MessageStatus.COMPLETED.name().equals(status)
                || MessageStatus.FAILED.name().equals(status)
                || MessageStatus.CANCELLED.name().equals(status);

        if (terminal) {
            replayOnly(tenantId, messageId, assistant, sink);
            return;
        }
        if (MessageStatus.STREAMING.name().equals(status)) {
            // 上一个连接已断（ACTIVE 标记刚被本方法 claim 走），续传而不是重跑：
            // 重跑会让用户看到已生成的内容被整段重来，且多花一次额度
            tailBuffer(tenantId, messageId, sink);
            return;
        }
        generate(tenantId, userId, conversationId, messageId, sink);
    }

    // ==================== 三条路径 ====================

    /** 终态消息：纯回放，不打上游。 */
    private void replayOnly(Long tenantId, Long messageId, Message assistant, EventSink sink) {
        long id = 1;
        sink.event(id++, "meta", metaOf(assistant, tenantId));
        String buffered = store.get(bufferKey(messageId)).orElse("");
        if (!buffered.isEmpty()) {
            sink.event(id++, "delta", java.util.Map.of("text", buffered));
        }
        String content = assistant.getContent();
        if (buffered.isEmpty() && content != null && !content.isEmpty()) {
            // 缓冲已经过期（1 小时后），用落库正文兜底
            sink.event(id++, "delta", java.util.Map.of("text", content));
        }
        sendUsage(sink, id++, assistant.getPromptTokens(), assistant.getCompletionTokens());
        sink.event(id, "done", java.util.Map.of(
                "finishReason", finishReasonOf(assistant.getStatus()),
                "messageId", messageId));
        sink.complete();
    }

    /** 只跟随缓冲：适用于「另一个连接正在生成」或「本进程重启后续传」。 */
    private void tailBuffer(Long tenantId, Long messageId, EventSink sink) {
        Message assistant = messageMapper.findById(tenantId, messageId)
                .orElseThrow(() -> new BizException(ErrorCode.MESSAGE_NOT_FOUND));
        long eventId = 1;
        sink.event(eventId++, "meta", metaOf(assistant, tenantId));

        String sent = "";
        long deadline = System.currentTimeMillis() + MAX_CONNECTION_DURATION.toMillis();
        long lastHeartbeat = System.currentTimeMillis();
        try {
            while (System.currentTimeMillis() < deadline) {
                String buffered = store.get(bufferKey(messageId)).orElse("");
                if (buffered.length() > sent.length()) {
                    String delta = buffered.substring(sent.length());
                    sent = buffered;
                    sink.event(eventId++, "delta", java.util.Map.of("text", delta));
                }
                Message current = messageMapper.findById(tenantId, messageId).orElse(assistant);
                String st = current.getStatus();
                if (MessageStatus.COMPLETED.name().equals(st)
                        || MessageStatus.FAILED.name().equals(st)
                        || MessageStatus.CANCELLED.name().equals(st)) {
                    // 收尾前再拉一次缓冲，把最后一段（可能还没到刷盘点）补上
                    String finalBuf = store.get(bufferKey(messageId)).orElse("");
                    if (finalBuf.length() > sent.length()) {
                        sink.event(eventId++, "delta",
                                java.util.Map.of("text", finalBuf.substring(sent.length())));
                    }
                    sendUsage(sink, eventId++, current.getPromptTokens(),
                            current.getCompletionTokens());
                    sink.event(eventId, "done", java.util.Map.of(
                            "finishReason", finishReasonOf(st), "messageId", messageId));
                    sink.complete();
                    return;
                }
                long now = System.currentTimeMillis();
                if (now - lastHeartbeat >= HEARTBEAT_INTERVAL_MS) {
                    sink.comment("keepalive");
                    lastHeartbeat = now;
                }
                sleepQuietly(300L);
            }
            // 超出连接上限时明确收尾：不 complete 的话客户端会一直等
            sink.event(eventId, "done", java.util.Map.of(
                    "finishReason", "cancelled", "messageId", messageId));
            sink.complete();
        } catch (RuntimeException e) {
            log.warn("续传流中断 messageId={}：{}", messageId, e.getMessage());
            sink.error(e);
        }
    }

    /** 真正调上游生成。 */
    private void generate(Long tenantId, Long userId, Long conversationId, Long messageId,
                          EventSink sink) {
        ChatService.PreparedTurn turn;
        try {
            turn = messageService.rebuildTurn(tenantId, userId,
                    new MessageService.StreamTicket(tenantId, userId, conversationId, messageId));
        } catch (RuntimeException e) {
            failEarly(tenantId, userId, messageId, e, sink);
            return;
        }

        // PENDING → STREAMING。状态机不允许从 PENDING 直接跳 COMPLETED，
        // 这一步也是「这条消息确实开始过」的凭据
        int moved = messageMapper.transitionStatus(messageId, tenantId,
                MessageStatus.PENDING.name(), MessageStatus.STREAMING.name(),
                java.time.Instant.now());
        if (moved == 0) {
            // 并发：另一个连接已经把它推进去了，或者已被取消
            Message fresh = messageMapper.findById(tenantId, messageId).orElse(null);
            if (fresh != null) {
                replayOnly(tenantId, messageId, fresh, sink);
                return;
            }
            sink.error(new BizException(ErrorCode.MESSAGE_NOT_FOUND));
            return;
        }

        long eventId = 1;
        sink.event(eventId++, "meta", java.util.Map.of(
                "messageId", messageId,
                "conversationId", conversationId,
                "seq", turn.assistantMessage().getSeq() == null ? 0L : turn.assistantMessage().getSeq(),
                "model", turn.route().modelCode()));

        StringBuilder collected = new StringBuilder();
        long start = System.currentTimeMillis();
        long lastCancelCheck = start;
        long lastFlush = start;
        long lastHeartbeat = start;
        long deadline = start + MAX_CONNECTION_DURATION.toMillis();

        Integer promptTokens = null;
        Integer completionTokens = null;
        String finishReason = null;
        String failureCode = null;
        boolean cancelled = false;

        ChatChunk.Usage usage = null;
        try (ChatStream stream = chatService.streamUpstream(turn)) {
            ChatChunk chunk;
            while ((chunk = stream.next()) != null) {
                if (chunk.hasDelta()) {
                    collected.append(chunk.delta());
                    sink.event(eventId++, "delta", java.util.Map.of("text", chunk.delta()));
                }
                if (chunk.usage() != null) {
                    usage = chunk.usage();
                }
                if (chunk.finishReason() != null) {
                    finishReason = chunk.finishReason();
                }

                long now = System.currentTimeMillis();
                if (now - lastFlush >= BUFFER_FLUSH_INTERVAL_MS) {
                    flush(messageId, collected);
                    lastFlush = now;
                }
                if (now - lastCancelCheck >= CANCEL_CHECK_INTERVAL_MS) {
                    lastCancelCheck = now;
                    if (isCancelled(tenantId, messageId)) {
                        cancelled = true;
                        break;
                    }
                }
                if (now - lastHeartbeat >= HEARTBEAT_INTERVAL_MS) {
                    sink.comment("keepalive");
                    lastHeartbeat = now;
                }
                if (now > deadline) {
                    finishReason = "length";
                    break;
                }
            }
        } catch (ModelUpstreamException e) {
            failureCode = e.errorCode().code();
            log.warn("流式生成失败 messageId={} code={}：{}", messageId, failureCode, e.describe());
        } catch (RuntimeException e) {
            failureCode = ErrorCode.INTERNAL_ERROR.code();
            log.error("流式生成异常 messageId={}：{}", messageId, e.getMessage());
        }

        if (usage != null) {
            promptTokens = usage.inputTokens() > 0 ? usage.inputTokens() : null;
            completionTokens = usage.outputTokens() > 0 ? usage.outputTokens() : null;
        }
        flush(messageId, collected);

        String content = collected.toString();
        int latency = (int) (System.currentTimeMillis() - start);
        String finalStatus;
        if (cancelled) {
            finalStatus = MessageStatus.CANCELLED.name();
            finishReason = "cancelled";
        } else if (failureCode != null) {
            finalStatus = MessageStatus.FAILED.name();
            finishReason = "error";
        } else {
            finalStatus = MessageStatus.COMPLETED.name();
            finishReason = finishReason == null ? "stop" : normalizeFinishReason(finishReason);
        }

        try {
            chatService.settle(turn, finalStatus, content.isEmpty() ? null : content,
                    promptTokens, completionTokens, latency, failureCode);
        } catch (RuntimeException e) {
            log.error("流式收尾落库失败 messageId={}：{}", messageId, e.getMessage());
        }

        sendUsage(sink, eventId++, promptTokens, completionTokens);
        if (failureCode != null) {
            sink.event(eventId++, "error", java.util.Map.of(
                    "code", failureCode,
                    "message", "生成失败，预扣额度已退回"));
        }
        sink.event(eventId, "done", java.util.Map.of(
                "finishReason", finishReason, "messageId", messageId));
        store.set(bufferKey(messageId) + DONE_SUFFIX, finishReason, BUFFER_TTL);
        sink.complete();
    }

    /**
     * 连上游之前就失败：把消息标 FAILED 并退额度，再把错误推给客户端。
     *
     * <p><b>必须在这里退额度</b>：这条路径发生在 {@code rebuildTurn} 抛异常时，
     * 消息还没进 STREAMING，也永远不会走到 {@code settle}。而
     * {@code StaleTurnReaper} 只扫 PENDING——把消息标成 FAILED 之后，
     * 就再没有任何机制会碰它的预扣了，额度会永久占着直到用户注销。
     */
    private void failEarly(Long tenantId, Long userId, Long messageId, RuntimeException e,
                           EventSink sink) {
        String code = e instanceof BizException biz ? biz.errorCode().code()
                : e instanceof ModelUpstreamException up ? up.errorCode().code()
                : ErrorCode.INTERNAL_ERROR.code();
        try {
            Message assistant = messageMapper.findById(tenantId, messageId).orElse(null);
            if (assistant != null) {
                messageMapper.finish(messageId, tenantId, null, MessageStatus.FAILED.name(),
                        null, null, null, code, null, java.time.Instant.now());
                messageService.releaseReservation(tenantId, userId, assistant);
            }
        } catch (RuntimeException ex) {
            log.error("标记失败状态出错 messageId={}：{}", messageId, ex.getMessage());
        }
        sink.event(1, "error", java.util.Map.of("code", code, "message", messageOf(e)));
        sink.event(2, "done", java.util.Map.of("finishReason", "error", "messageId", messageId));
        sink.complete();
    }

    // ==================== 辅助 ====================

    private static java.util.Map<String, Object> metaOf(Message assistant, Long tenantId) {
        return java.util.Map.of(
                "messageId", assistant.getId(),
                "conversationId", assistant.getConversationId(),
                "seq", assistant.getSeq() == null ? 0L : assistant.getSeq(),
                "model", assistant.getModelId() == null ? "" : String.valueOf(assistant.getModelId()));
    }

    private static void sendUsage(EventSink sink, long eventId, Integer prompt, Integer completion) {
        boolean estimated = prompt == null && completion == null;
        sink.event(eventId, "usage", java.util.Map.of(
                "inputTokens", prompt == null ? 0 : prompt,
                "outputTokens", completion == null ? 0 : completion,
                "estimated", estimated));
    }

    private boolean isCancelled(Long tenantId, Long messageId) {
        return messageMapper.findById(tenantId, messageId)
                .map(m -> MessageStatus.CANCELLED.name().equals(m.getStatus())
                        || MessageStatus.FAILED.name().equals(m.getStatus()))
                .orElse(false);
    }

    /**
     * 中止一条「已占用（claimActive 成功）但永远不会真正运行」的流：
     * 典型场景是 {@code open()} 成功后 {@code acquireSlot()} 抛 1310（单用户并发已满）。
     *
     * <p><b>为什么必须有它（本次 B1b 压测发现）</b>：{@code send(stream=true)} 在发票据时
     * 就已经 {@code quotaService.reserve} 预扣了额度，而 {@code open()} 又用
     * {@code claimActive} 占了「进行中」标记。若紧接着 {@code acquireSlot()} 因并发上限失败，
     * 这条消息既没有流会来 settle，也没人退它的预扣——{@code reserved_amount} 会一直占着，
     * 直到 {@code StaleTurnReaper}（PENDING 5 分钟 / STREAMING 15 分钟）才回收。
     * 用户连续触发并发上限 3 次以上，就能在几分钟内让可用额度凭空缩水。
     *
     * <p>这里立刻做两件事：把消息标 FAILED 并退预扣（复用
     * {@link MessageService#releaseReservation}），再归还并发/进行中标记。重复调用是安全的
     * （{@code release} 有「一笔预扣只终结一次」的闸，{@code releaseSlot} 见 0 归 0）。
     *
     * <p><b>只在「open 成功之后」调用</b>：open 失败（票据无效/过期/并发已占用标记）
     * 时 ticket 可能未被消费，此时消息仍是 PENDING，交给 StaleTurnReaper 更合适——
     * 贸然标 FAILED 会把一条本可被合法重放取走票据的消息打死。
     */
    public void abortClaimed(Long tenantId, Long userId, Long messageId) {
        try {
            Message assistant = messageMapper.findById(tenantId, messageId).orElse(null);
            if (assistant != null) {
                // 只把非终态的消息收尾，避免覆盖另一条并发流可能已写入的 COMPLETED
                messageMapper.finish(messageId, tenantId, null, MessageStatus.FAILED.name(),
                        null, null, null, ErrorCode.STREAM_CONCURRENCY_LIMIT.code(),
                        null, java.time.Instant.now());
                messageService.releaseReservation(tenantId, userId, assistant);
            }
        } catch (RuntimeException e) {
            log.warn("中止未启动流时收尾失败 messageId={}：{}", messageId, e.getMessage());
        } finally {
            releaseSlot(userId, messageId);
        }
    }

    private void flush(Long messageId, StringBuilder content) {
        try {
            store.set(bufferKey(messageId), content.toString(), BUFFER_TTL);
        } catch (RuntimeException e) {
            // 缓冲写失败不影响本次推送：用户照样能看到流，只是断线后无法续传
            log.warn("续传缓冲写入失败 messageId={}：{}", messageId, e.getMessage());
        }
    }

    private boolean claimActive(Long messageId) {
        String key = bufferKey(messageId) + ACTIVE_SUFFIX;
        // increment 返回新值：等于 1 说明这次才是第一个
        long n = store.increment(key, MAX_CONNECTION_DURATION);
        return n <= 1;
    }

    private static String bufferKey(Long messageId) {
        return BUFFER_PREFIX + messageId;
    }

    private static String normalizeFinishReason(String raw) {
        return switch (raw) {
            case "stop", "length", "content_filter", "tool_calls" -> raw;
            default -> "stop";
        };
    }

    private static String finishReasonOf(String status) {
        return switch (status) {
            case "COMPLETED" -> "stop";
            case "CANCELLED" -> "cancelled";
            default -> "error";
        };
    }

    private static String messageOf(RuntimeException e) {
        if (e instanceof BizException biz) {
            return biz.displayMessage();
        }
        if (e instanceof ModelUpstreamException up) {
            return "上游调用失败，请稍后重试";
        }
        return "服务内部错误";
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
