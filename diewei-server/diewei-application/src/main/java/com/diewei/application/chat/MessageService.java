package com.diewei.application.chat;

import com.diewei.application.billing.QuotaService;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.enums.MessageStatus;
import com.diewei.common.port.ExpiringStore;
import com.diewei.common.util.OpaqueTokens;
import com.diewei.domain.agent.entity.Agent;
import com.diewei.domain.agent.entity.AgentSetting;
import com.diewei.domain.agent.mapper.AgentMapper;
import com.diewei.domain.conversation.entity.Conversation;
import com.diewei.domain.conversation.entity.Message;
import com.diewei.domain.conversation.entity.MessagePart;
import com.diewei.domain.conversation.mapper.ConversationMapper;
import com.diewei.domain.conversation.mapper.MessageMapper;
import com.diewei.domain.conversation.mapper.MessagePartMapper;
import com.diewei.domain.model.entity.ModelDefinition;
import com.diewei.domain.model.mapper.ModelDefinitionMapper;
import com.diewei.gateway.provider.ModelProviderAdapter;
import com.diewei.gateway.route.ModelRoute;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 消息的服务编排：发送、分页、取消、重生成、删除。
 *
 * <p><b>为什么「发送」不在一个事务里做完</b>：一次发送包含
 * 「落库 + 调上游（几秒到几十秒）+ 落结果」，把上游调用包进事务会让数据库连接
 * 被占满整个生成时长。所以 {@link ChatService#prepare} 是一个短事务，
 * 上游调用完全在事务外，{@link ChatService#settle} 是另一个短事务。
 *
 * <p><b>流式与同步的差别只在「谁来消费上游」</b>：同步路径 present 里直接跑完；
 * 流式路径只落一条票据，真正的上游调用发生在客户端另开的 SSE 连接里。
 * 两条路共用同一份 {@code prepare/settle}，避免「同步带人格、流式忘带」的偏差。
 */
@Component
public class MessageService {

    private static final Logger log = LoggerFactory.getLogger(MessageService.class);

    /** 票据 TTL：契约写 300 秒。 */
    private static final Duration TICKET_TTL = Duration.ofSeconds(300);
    /** 票据键前缀。 */
    private static final String TICKET_PREFIX = "stream:ticket:";
    /** 分页上限。 */
    private static final int MAX_PAGE = 100;

    private final ChatService chatService;
    private final ConversationService conversationService;
    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final MessagePartMapper messagePartMapper;
    private final AgentMapper agentMapper;
    private final QuotaService quotaService;
    private final ExpiringStore expiringStore;
    private final ModelDefinitionMapper modelDefinitionMapper;
    private final Clock clock;

    public MessageService(ChatService chatService,
                          ConversationService conversationService,
                          ConversationMapper conversationMapper,
                          MessageMapper messageMapper,
                          MessagePartMapper messagePartMapper,
                          AgentMapper agentMapper,
                          QuotaService quotaService,
                          ExpiringStore expiringStore,
                          ModelDefinitionMapper modelDefinitionMapper,
                          Clock clock) {
        this.chatService = chatService;
        this.conversationService = conversationService;
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.messagePartMapper = messagePartMapper;
        this.agentMapper = agentMapper;
        this.quotaService = quotaService;
        this.expiringStore = expiringStore;
        this.modelDefinitionMapper = modelDefinitionMapper;
        this.clock = clock;
    }

    /**
     * 发送消息。
     *
     * <p>{@code stream=true} 时只返回票据，真正的内容在 SSE 端点里产生；
     * {@code stream=false} 时同步等上游返回，把结果落库后一起返回。
     */
    public SendMessageView send(Long tenantId, Long userId, Long conversationId,
                                SendMessageCommand command, String idempotencyKey) {
        ChatService.PreparedTurn turn =
                chatService.prepare(tenantId, userId, conversationId, command, idempotencyKey);

        if (turn.replayed()) {
            // 幂等重放：不产生新票据、不再调上游。客户端拿到的 assistantMessageId
            // 与上次一致，它可以用 GET /messages/{id} 拉结果或重新取票据
            return viewOf(turn, null);
        }

        boolean stream = Boolean.TRUE.equals(command.stream());
        if (stream) {
            String ticket = issueTicket(turn);
            return viewOf(turn, ticket);
        }

        // 同步：直接在请求线程里跑完，好处是客户端一次拿到完整结果，
        // 坏处是长回复会占满一个 Tomcat 线程（所以默认推荐流式）
        long start = System.currentTimeMillis();
        ModelProviderAdapter.ChatCompletion completion;
        try {
            completion = chatService.completeUpstream(turn);
        } catch (RuntimeException e) {
            chatService.settle(turn, MessageStatus.FAILED.name(), null, null, null,
                    (int) (System.currentTimeMillis() - start), errorCodeOf(e));
            throw translateFailure(e);
        }
        Integer prompt = completion.usage() == null ? null : completion.usage().inputTokens();
        Integer output = completion.usage() == null ? null : completion.usage().outputTokens();
        chatService.settle(turn, MessageStatus.COMPLETED.name(), completion.content(),
                prompt, output, (int) (System.currentTimeMillis() - start), null);

        return new SendMessageView(
                turn.userMessage().getId(), turn.userMessage().getSeq(),
                turn.assistantMessage().getId(), null, null,
                // 契约的 estimatedCost 是「预估消耗 token」，直接报预扣额：
                // 那是有账可查的真实数字，而「单价 × 猜的 token」只能编
                (int) Math.min(Integer.MAX_VALUE, turn.reservedTokens()),
                quotaService.availableOf(tenantId, userId));
    }

    /**
     * 生成流式票据。
     *
     * <p>票据内容是一行用 {@code |} 分隔的租户/用户/会话/消息 id。选这种土办法而不是
     * JSON 是因为它只在服务端内部流转、几百字节、不需要版本演进；用 JSON 反而要
     * 处理「客户端伪造畸形 JSON」的解析分支。
     */
    private String issueTicket(ChatService.PreparedTurn turn) {
        String ticket = OpaqueTokens.newToken();
        String payload = turn.conversation().getTenantId() + "|"
                + turn.conversation().getUserId() + "|"
                + turn.conversation().getId() + "|"
                + turn.assistantMessage().getId();
        expiringStore.set(TICKET_PREFIX + ticket, payload, TICKET_TTL);
        return ticket;
    }

    /**
     * 消费票据（一次性，取走即删）。
     *
     * <p>「取走即删」是这里唯一的安全要求：票据出现在 URL 查询串里，
     * 会被浏览器历史、代理日志、Referer 记录下来。允许重放就等于允许
     * 任何看到日志的人开一条能读用户对话的流。
     */
    public StreamTicket consumeTicket(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            throw new BizException(ErrorCode.STREAM_TICKET_INVALID, "缺少 stream ticket");
        }
        String key = TICKET_PREFIX + ticket;
        String payload = expiringStore.get(key)
                .orElseThrow(() -> new BizException(ErrorCode.STREAM_TICKET_EXPIRED,
                        "票据已过期或已被使用，请重新发送消息"));
        // 先删再解析：解析失败也不能让票据留在那里被重试
        expiringStore.delete(key);

        String[] parts = payload.split("\\|");
        if (parts.length != 4) {
            throw new BizException(ErrorCode.STREAM_TICKET_INVALID, "票据内容损坏");
        }
        try {
            return new StreamTicket(Long.parseLong(parts[0]), Long.parseLong(parts[1]),
                    Long.parseLong(parts[2]), Long.parseLong(parts[3]));
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.STREAM_TICKET_INVALID, "票据内容损坏");
        }
    }

    /**
     * 消费票据并核对登录主体。
     *
     * <p>票据不是令牌：它只代表「这一次发送」，不代表身份。带了 Bearer 的调用方
     * 仍要核对主体一致，否则 A 拿到 B 的票据就能读 B 的回复。
     * <b>不带 Bearer 时只能靠票据本身鉴权</b>——这正是票据存在的理由，
     * 见 {@link #consumeTicket(String)}。
     */
    public StreamTicket consumeTicket(Long tenantId, Long userId, String ticket) {
        StreamTicket t = consumeTicket(ticket);
        if (!t.tenantId().equals(tenantId) || !t.userId().equals(userId)) {
            throw new BizException(ErrorCode.STREAM_TICKET_INVALID, "票据与当前登录主体不匹配");
        }
        return t;
    }

    /**
     * 票据解析结果。
     *
     * <p>{@code tenantId}/{@code userId} 也带出来，因为 SSE 端点要支持
     * 「只凭票据鉴权」：浏览器原生 {@code EventSource} 不能设 {@code Authorization} 头，
     * App 端也常把 SSE 交给系统网络库。若坚持要求 Bearer，票据就失去了全部意义。
     */
    public record StreamTicket(Long tenantId, Long userId, Long conversationId, Long assistantId) {
    }

    /** 消息分页。 */
    public MessageListView list(Long tenantId, Long userId, Long conversationId,
                                String order, Long beforeSeq, Long afterSeq, int limit) {
        conversationService.requireOwned(tenantId, userId, conversationId);
        boolean desc = "desc".equalsIgnoreCase(order);
        int size = Math.max(1, Math.min(limit, MAX_PAGE));
        List<Message> rows = messageMapper.listBySeq(
                tenantId, conversationId, beforeSeq, afterSeq, desc, size + 1);
        boolean hasMore = rows.size() > size;
        List<Message> page = hasMore ? new ArrayList<>(rows.subList(0, size)) : rows;

        List<MessageView> items = new ArrayList<>(page.size());
        if (!page.isEmpty()) {
            List<Long> ids = page.stream().map(Message::getId).toList();
            Map<Long, List<MessagePartView>> partsByMessage = partsOf(tenantId, ids);
            Map<Long, String> modelCodes = modelCodesOf(tenantId, page);
            for (Message m : page) {
                items.add(toView(m, partsByMessage.get(m.getId()), modelCodes.get(m.getModelId())));
            }
        }
        // 游标是「本页最后一条的 seq」，方向由调用方下次请求时的 order 决定
        String nextCursor = null;
        if (hasMore && !page.isEmpty()) {
            nextCursor = String.valueOf(page.get(page.size() - 1).getSeq());
        }
        return new MessageListView(items, nextCursor, hasMore);
    }

    public MessageView get(Long tenantId, Long userId, Long messageId) {
        Message m = messageMapper.findOwned(messageId, tenantId, userId)
                .orElseThrow(() -> new BizException(ErrorCode.MESSAGE_NOT_FOUND));
        Map<Long, List<MessagePartView>> parts = partsOf(tenantId, List.of(m.getId()));
        return toView(m, parts.get(m.getId()), modelCodeOf(tenantId, m.getModelId()));
    }

    /**
     * 取消生成。
     *
     * <p>契约要求「已生成的内容保留并标 CANCELLED」，且
     * <b>「额度按实际已产生 token 结算」</b>（API_SPEC §取消生成）。所以退不退预扣
     * 取决于「还有没有人会替这一轮结算」：
     *
     * <ul>
     *   <li><b>STREAMING</b>：SSE 那条连接还活着，它收尾时会按 {@code cancelled}
     *       走 {@link ChatService#settle}，用真实 usage 结算。这里<b>不能</b>退预扣——
     *       一退一结就把 {@code reserved_amount} 多减一份，减掉的是别人的预扣
     *       （实测：取消后 reserved 6144 → 4096 → 2048，用户凭空多出 2048）。</li>
     *   <li><b>PENDING</b>：还没有任何连接接管，{@code StaleTurnReaper} 也只会扫
     *       PENDING——一旦这里把它推到 CANCELLED，就再没有人会替它释放了，
     *       预扣会永久占着。所以必须由本方法退。</li>
     * </ul>
     *
     * <p>两条路都已被 {@link QuotaService#release}/{@link QuotaService#settle}
     * 的终态闸兜住，即便判断失误也不会重复扣减。
     */
    @Transactional
    public MessageView cancel(Long tenantId, Long userId, Long messageId) {
        Message m = messageMapper.findOwned(messageId, tenantId, userId)
                .orElseThrow(() -> new BizException(ErrorCode.MESSAGE_NOT_FOUND));
        if (!Message.ROLE_ASSISTANT.equals(m.getRole())) {
            throw new BizException(ErrorCode.MESSAGE_NOT_CANCELLABLE, "只能取消助手消息");
        }
        if (MessageStatus.COMPLETED.name().equals(m.getStatus())) {
            throw new BizException(ErrorCode.MESSAGE_NOT_CANCELLABLE, "该消息已生成完毕");
        }
        if (MessageStatus.FAILED.name().equals(m.getStatus())
                || MessageStatus.CANCELLED.name().equals(m.getStatus())) {
            // 已经是终态，重复取消按幂等处理，返回当前状态而不是报错
            return get(tenantId, userId, messageId);
        }
        // 只有「从 PENDING 取消」才由本方法退额度；STREAMING 交给流自己按实际用量结算。
        // 用 transitionStatus 抢锁：抢不到说明流刚好收尾了，它会负责结算，这里什么都不做。
        int moved = messageMapper.transitionStatus(m.getId(), tenantId,
                MessageStatus.PENDING.name(), MessageStatus.CANCELLED.name(), clock.instant());
        if (moved == 1) {
            releaseReservation(tenantId, userId, m);
            return get(tenantId, userId, messageId);
        }
        messageMapper.transitionStatus(m.getId(), tenantId,
                MessageStatus.STREAMING.name(), MessageStatus.CANCELLED.name(), clock.instant());
        return get(tenantId, userId, messageId);
    }

    /**
     * 退回某条助手消息对应的预扣额度。
     *
     * <p>助手消息的幂等键是 {@code <用户键>:assistant}，而预扣流水用的键是
     * {@code chat:<用户键>}——两者要在这里对齐。找不到流水（例如旧数据）时静默跳过。
     *
     * <p><b>公开的原因</b>：{@code ChatStreamService.failEarly} 也要用同一套键推导。
     * 两处各写一遍必然有一天只改一处（这正是本次额度泄漏的来源之一）。
     * 重复调用是安全的：{@link QuotaService#release} 有「一笔预扣只终结一次」的闸。
     */
    public void releaseReservation(Long tenantId, Long userId, Message assistant) {
        String assistantKey = assistant.getIdempotencyKey();
        if (assistantKey == null || !assistantKey.endsWith(":assistant")) {
            return;
        }
        String userKey = "chat:"
                + assistantKey.substring(0, assistantKey.length() - ":assistant".length());
        long reserved = quotaService.reservedAmountOf(tenantId, userKey);
        if (reserved > 0) {
            quotaService.release(tenantId, userId, reserved, userKey, "MESSAGE", assistant.getId());
        }
    }

    /**
     * 重生成：为指定助手消息创建一条新的助手消息。
     *
     * <p>不做「原地重写」——历史里那条旧的失败/不满意的回复要留着，
     * 否则用户翻回去会发现对话对不上。所以这里新插一条，
     * 父消息的定位靠 {@code beforeSeq} 找到上一条 USER 消息的内容。
     */
    public SendMessageView regenerate(Long tenantId, Long userId, Long messageId,
                                     String modelCode, String idempotencyKey) {
        Message target = messageMapper.findOwned(messageId, tenantId, userId)
                .orElseThrow(() -> new BizException(ErrorCode.MESSAGE_NOT_FOUND));
        if (!Message.ROLE_ASSISTANT.equals(target.getRole())) {
            throw new BizException(ErrorCode.INVALID_PARAM, "只能对助手消息重新生成");
        }
        // 找到本轮的用户输入：seq 比它小的最近一条 USER 消息
        List<Message> before = messageMapper.listBySeq(
                tenantId, target.getConversationId(), target.getSeq(), null, true, 5);
        String userContent = before.stream()
                .filter(m -> Message.ROLE_USER.equals(m.getRole()))
                .map(Message::getContent)
                .filter(c -> c != null && !c.isBlank())
                .findFirst()
                .orElseThrow(() -> new BizException(ErrorCode.MESSAGE_NOT_FOUND,
                        "找不到对应的用户消息，无法重新生成"));

        SendMessageCommand command = new SendMessageCommand(
                userContent, null, List.of(), null, null, Boolean.TRUE);
        return send(tenantId, userId, target.getConversationId(), command,
                idempotencyKey == null || idempotencyKey.isBlank()
                        ? "regen:" + target.getId() + ":" + clock.millis()
                        : idempotencyKey);
    }

    /**
     * 删除消息。
     *
     * <p>只允许删「没成功」的消息（FAILED / CANCELLED）：删掉一条 COMPLETED 的消息
     * 会让它后面的 seq 出现空洞，上下文拼接时用户会看到「答不对问」。
     * 要清理整段对话请用 {@code DELETE /conversations/{id}}。
     */
    @Transactional
    public void delete(Long tenantId, Long userId, Long messageId) {
        Message m = messageMapper.findOwned(messageId, tenantId, userId)
                .orElseThrow(() -> new BizException(ErrorCode.MESSAGE_NOT_FOUND));
        String status = m.getStatus();
        boolean deletable = MessageStatus.FAILED.name().equals(status)
                || MessageStatus.CANCELLED.name().equals(status);
        if (!deletable) {
            throw new BizException(ErrorCode.MESSAGE_NOT_DELETABLE,
                    "只能删除失败或已取消的消息");
        }
        Instant now = clock.instant();
        messagePartMapper.softDeleteByMessage(tenantId, messageId, now);
        messageMapper.softDelete(messageId, tenantId, now);
    }

    /** 归档态校验：给 SSE 用，流开始前必须确认会话还能写。 */
    public Conversation requireStreamable(Long tenantId, Long userId, Long conversationId) {
        Conversation c = conversationService.requireOwned(tenantId, userId, conversationId);
        if (c.isArchived()) {
            throw new BizException(ErrorCode.CONVERSATION_ARCHIVED, "会话已归档");
        }
        return c;
    }

    /** 取流式要用的上下文（SSE 端点在另一个请求里重建）。 */
    public ChatService.PreparedTurn rebuildTurn(Long tenantId, Long userId,
                                                StreamTicket ticket) {
        Message assistant = messageMapper.findById(tenantId, ticket.assistantId())
                .orElseThrow(() -> new BizException(ErrorCode.MESSAGE_NOT_FOUND));
        Message user = messageMapper.listBySeq(tenantId, ticket.conversationId(),
                        assistant.getSeq(), null, true, 5).stream()
                .filter(m -> Message.ROLE_USER.equals(m.getRole()))
                .findFirst()
                .orElseThrow(() -> new BizException(ErrorCode.MESSAGE_NOT_FOUND,
                        "找不到对应的用户消息"));
        Conversation conversation = conversationMapper
                .findOwned(ticket.conversationId(), tenantId, userId)
                .orElseThrow(() -> new BizException(ErrorCode.CONVERSATION_NOT_FOUND));
        Agent agent = agentMapper.findOwned(conversation.getAgentId(), tenantId, userId);
        if (agent == null) {
            throw new BizException(ErrorCode.AGENT_NOT_FOUND);
        }
        ModelRoute route = chatService.routeResolver()
                .resolve(tenantId, userId, agent.getId(), null);
        AgentSetting setting = chatService.settingOf(tenantId, agent.getId());
        ChatContext context = chatService.contextFor(tenantId, agent, setting,
                ticket.conversationId(), user);
        return new ChatService.PreparedTurn(conversation, user, assistant, route, context,
                setting, quotaService.availableOf(tenantId, userId),
                quotaService.reservedAmountOf(tenantId,
                        "chat:" + user.getIdempotencyKey()), false);
    }

    private SendMessageView viewOf(ChatService.PreparedTurn turn, String ticket) {
        return new SendMessageView(
                turn.userMessage().getId(), turn.userMessage().getSeq(),
                turn.assistantMessage().getId(),
                ticket,
                ticket == null ? null : "/api/v1/conversations/"
                        + turn.conversation().getId() + "/messages/stream?ticket=" + ticket,
                null, turn.quotaBalanceAfter());
    }


    private Map<Long, List<MessagePartView>> partsOf(Long tenantId, List<Long> messageIds) {
        List<MessagePart> rows = messagePartMapper.listByMessages(tenantId, messageIds);
        Map<Long, List<MessagePartView>> map = new LinkedHashMap<>();
        for (MessagePart p : rows) {
            map.computeIfAbsent(p.getMessageId(), k -> new ArrayList<>())
                    .add(new MessagePartView(p.getPartIndex() == null ? 0 : p.getPartIndex(),
                            p.getPartType(), p.getTextContent(), p.getMediaId(), null,
                            JsonSupport.readTree(p.getMetadata()) == null
                                    ? Map.of()
                                    : JsonSupport.MAPPER.convertValue(
                                    JsonSupport.readTree(p.getMetadata()), Map.class)));
        }
        return map;
    }

    private Map<Long, String> modelCodesOf(Long tenantId, List<Message> messages) {
        Map<Long, String> map = new LinkedHashMap<>();
        for (Message m : messages) {
            if (m.getModelId() != null && !map.containsKey(m.getModelId())) {
                map.put(m.getModelId(), modelCodeOf(tenantId, m.getModelId()));
            }
        }
        return map;
    }

    /**
     * 模型 code（响应里的 {@code modelCode}）。
     *
     * <p>库里消息只存 {@code model_id}；客户端要的是 {@code deepseek-v4.1} 这种
     * 可读标识。多一次查表，但只在「读消息」这种低频路径上发生。
     */
    private String modelCodeOf(Long tenantId, Long modelId) {
        if (modelId == null) {
            return null;
        }
        ModelDefinition definition = modelDefinitionMapper.findById(modelId);
        return definition == null ? null : definition.getCode();
    }

    private static MessageView toView(Message m, List<MessagePartView> parts, String modelCode) {
        return new MessageView(
                m.getId(), m.getConversationId(), m.getSeq() == null ? 0L : m.getSeq(),
                m.getRole(), m.getStatus(), m.getContent(),
                contractContentFormat(m.getContentFormat()),
                parts == null ? List.of() : parts,
                modelCode, m.getPromptTokens(), m.getCompletionTokens(), m.getLatencyMs(),
                m.getErrorCode(), m.getCreatedAt(), finishedAtOf(m));
    }

    /**
     * 库词表 → 契约词表（D-090）。
     *
     * <p>库上 {@code ck_message_format} 是 {@code ('TEXT','MARKDOWN')}，而契约
     * {@code contentFormat} 的枚举是 {@code ["MARKDOWN","PLAIN"]}——两个集合只有
     * {@code MARKDOWN} 相交。直接透传的话，一旦有 {@code TEXT} 行，响应里就会冒出
     * 一个契约里不存在的枚举值，客户端按枚举 switch 会走进 default 分支（渲染成纯文本
     * 还算好的，类型严格的客户端直接抛错）。
     *
     * <p>当前库里 115 行全是 {@code MARKDOWN}（第 5 批实测），所以这条映射<b>暂时
     * 不影响任何可见行为</b>；它存在的意义是「将来真有 TEXT 行时不会静默出错」。
     * 不选「改库约束」的理由：V2 已交付，改它要新建迁移重写 CHECK，而契约与库
     * 谁该让步还没定（同 D-074 的 IMAGE/VISION 处理方式：不擅自统一词表）。
     */
    static String contractContentFormat(String dbValue) {
        if (dbValue == null) {
            return Message.FORMAT_MARKDOWN;
        }
        return switch (dbValue) {
            case Message.FORMAT_TEXT -> "PLAIN";
            case Message.FORMAT_MARKDOWN -> Message.FORMAT_MARKDOWN;
            // 未知值不原样透传：契约是闭集，透传等于给客户端一个无法处理的枚举。
            // 落回默认值并告警，让问题在日志里可见而不是在客户端崩。
            default -> {
                log.warn("未知的 content_format 库值 {}，按 MARKDOWN 出口", dbValue);
                yield Message.FORMAT_MARKDOWN;
            }
        };
    }

    /**
     * 完成时间取 {@code updated_at}。
     *
     * <p>库里没有专门的 {@code finished_at} 列，而 {@code updated_at} 在
     * 「最后一次状态迁移」时被写入，对终态消息它等价于完成时间。
     * 未完成的消息返回 null，让客户端知道「还没完」。
     */
    private static Instant finishedAtOf(Message m) {
        if (!MessageStatus.COMPLETED.name().equals(m.getStatus())
                && !MessageStatus.FAILED.name().equals(m.getStatus())
                && !MessageStatus.CANCELLED.name().equals(m.getStatus())) {
            return null;
        }
        return m.getUpdatedAt();
    }

    private static String errorCodeOf(RuntimeException e) {
        if (e instanceof BizException biz) {
            return biz.errorCode().code();
        }
        if (e instanceof com.diewei.gateway.error.ModelUpstreamException up) {
            return up.errorCode().code();
        }
        return ErrorCode.INTERNAL_ERROR.code();
    }

    /**
     * 把上游失败翻译成带业务错误码的异常，交给 {@code GlobalExceptionHandler} 原样出码。
     *
     * <p><b>为什么必须翻译</b>：同步路径此前是 {@code throw e}，而 {@code
     * ModelUpstreamException} 在 {@code diewei-gateway} 里、api 层的
     * {@code GlobalExceptionHandler} 只看 {@code BizException}（它连 gateway 的依赖都没有），
     * 于是 1603/1604/1606/1607 全部塌成 1007「服务器内部错误」。用户看到 1007 只会
     * 反复重试，而真实原因（Key 失效 / 模型不存在 / 上游 5xx）一个字也传不出去。
     * 流式路径没这个问题——它在 {@code ChatStreamService} 里自己推 {@code error} 事件的 code。
     *
     * <p><b>为什么 detail 不用 {@code getMessage()}</b>：{@code ModelUpstreamException.getMessage()}
     * 是上游原始正文，可能包含供应商的英文报错、内部模型名甚至请求片段，直接回显给终端用户
     * 既不可读也泄露平台内部信息。这里用固定文案，原始细节留在 {@code log.warn} 的 {@code describe()}。
     */
    private static RuntimeException translateFailure(RuntimeException e) {
        if (e instanceof BizException) {
            return e;
        }
        if (e instanceof com.diewei.gateway.error.ModelUpstreamException up) {
            log.warn("同步对话上游失败 code={} status={} upstreamCode={}：{}",
                    up.errorCode().code(), up.upstreamStatus(), up.upstreamCode(), up.describe());
            return new BizException(up.errorCode(), userFacingOf(up.errorCode()));
        }
        return e;
    }

    /** 上游错误码 → 给用户看的文案。未列出的回落到 {@link ErrorCode#message()}。 */
    private static String userFacingOf(ErrorCode code) {
        return switch (code) {
            case MODEL_UPSTREAM_TIMEOUT -> "模型服务响应超时，请稍后重试";
            case MODEL_NOT_AVAILABLE -> "所选模型当前不可用，请更换模型或稍后重试";
            case MODEL_LACKS_VISION -> "当前模型不支持图片，请更换支持视觉的模型";
            case MODEL_UPSTREAM_ERROR -> "模型服务返回错误，请稍后重试";
            case MODEL_RATE_LIMITED -> "模型服务限流中，请稍后重试";
            case APIKEY_INVALID, APIKEY_QUOTA -> "模型服务鉴权失败，请检查自有 API Key 或联系平台";
            default -> code.message();
        };
    }

    /** 供 SSE 端点把 {@code Last-Event-ID} 里的时间戳转成 Instant。 */
    static Instant parseInstant(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(raw).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
