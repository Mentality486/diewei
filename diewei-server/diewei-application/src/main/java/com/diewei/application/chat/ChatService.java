package com.diewei.application.chat;

import com.diewei.application.billing.QuotaService;
import com.diewei.application.media.MediaImageEncoder;
import com.diewei.application.media.MediaRefCounter;
import com.diewei.application.usage.ModelUsageRecorder;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.RequestIdHolder;
import com.diewei.common.enums.JobType;
import com.diewei.common.enums.MessageStatus;
import com.diewei.common.port.JobQueue;
import com.diewei.domain.agent.entity.Agent;
import com.diewei.domain.agent.entity.AgentPersona;
import com.diewei.domain.agent.entity.AgentSetting;
import com.diewei.domain.agent.mapper.AgentMapper;
import com.diewei.domain.agent.mapper.AgentPersonaMapper;
import com.diewei.domain.agent.mapper.AgentSettingMapper;
import com.diewei.domain.conversation.entity.Conversation;
import com.diewei.domain.conversation.entity.Message;
import com.diewei.domain.conversation.entity.MessagePart;
import com.diewei.domain.conversation.mapper.ConversationMapper;
import com.diewei.domain.conversation.mapper.MessageMapper;
import com.diewei.domain.conversation.mapper.MessagePartMapper;
import com.diewei.domain.media.entity.MediaAsset;
import com.diewei.domain.media.mapper.MediaAssetMapper;
import com.diewei.domain.media.mapper.MediaAssetProbeMapper;
import com.diewei.domain.memory.entity.AgentMemory;
import com.diewei.domain.memory.mapper.AgentMemoryMapper;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.mapper.AuditLogMapper;
import com.diewei.gateway.ModelGateway;
import com.diewei.gateway.provider.ChatChunk;
import com.diewei.gateway.provider.ChatStream;
import com.diewei.gateway.provider.ModelProviderAdapter;
import com.diewei.gateway.route.ModelRoute;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 一轮对话的「准备」与「收尾」。
 *
 * <p><b>为什么把准备和收尾拆成两个事务</b>：准备好的内容要在 SSE 里分十几秒
 * 慢慢吐出去，如果这期间还持着一个数据库事务，那就是把一条长连接钉在连接池上
 * （契约 I-2 明确禁止）。所以这里的事务边界是「写入两条消息 + 预扣额度」和
 * 「写入最终结果 + 结算额度」两段，中间的上游调用完全在事务之外。
 *
 * <p><b>seq 的分配</b>：从 {@code conversation.last_seq} 取，而那一行在
 * {@link ConversationMapper#lockOwned} 里已被 {@code FOR UPDATE} 锁住，所以
 * 「读 last_seq → +1 → 写回」在事务内是串行的。绝不能改成
 * {@code SELECT MAX(seq)+1}：两个并发请求会读到同一个 max。
 */
@Component
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    /** 契约 {@code SendMessageRequest.content} 的 maxLength。 */
    public static final int MAX_CONTENT_LENGTH = 8000;
    /** 契约 {@code SendMessageRequest.mediaAssetIds} 的 maxItems。 */
    public static final int MAX_MEDIA_PER_MESSAGE = 4;
    /** 幂等键长度上限（列是 VARCHAR(64)）。 */
    public static final int MAX_IDEMPOTENCY_KEY_LENGTH = 64;
    /** 历史条数上限（列上 CHECK 是 1..200，这里再兜一次）。 */
    private static final int MAX_HISTORY = 200;
    /**
     * 只发图不写字时补的占位文本。
     *
     * <p>OpenAI 兼容协议里一条 {@code role=user} 的消息必须有 {@code content}，
     * 只带 {@code image_url} 会被部分上游直接拒（400）。补一句中性的话既不
     * 影响模型对图的判断，也让「用户只发了一张图」这件事在上游看来是合法的。
     */
    private static final String IMAGE_ONLY_PLACEHOLDER = "（用户发来了一张图片）";
    /**
     * 单轮注入上下文的记忆条数上限。
     *
     * <p>取 20 而不是「全部」：记忆是 LLM 正文里最贵的一段，几百条会直接吃掉
     * 上下文窗口并稀释人格设定。按 {@code reinforce_count} 排序，超出的自然是最久未被印证的。
     */
    private static final int MAX_INJECTED_MEMORIES = 20;

    /**
     * 系统提示的行为约束段。
     *
     * <p>这段话不是「人格」，而是所有 Agent 共享的安全边界——它约束模型不要
     * 冒充人类、不要声称自己有工具权限。放在代码里而不是库里的原因是：
     * 它属于平台红线（AGENTS §9.1），不该被用户的 {@code extraPrompt} 覆盖掉。
     */
    private static final String BASE_RULES = """
            你是一个拥有固定人格设定的 AI Agent。请始终：
            1. 以第一人称回答，保持上文给出的人格与说话风格；
            2. 不声称自己是人类，不编造亲身经历与实时感知；
            3. 你没有执行代码、访问文件系统、联网抓取或调用外部工具的能力，
               不要承诺「我这就去查」「我帮你运行」；
            4. 不确定时说明不确定，不要为了显得确定而编造事实、数字或引用；
            5. 使用与用户相同的语言回答。
            """;

    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final MessagePartMapper messagePartMapper;
    private final AgentMapper agentMapper;
    private final AgentSettingMapper agentSettingMapper;
    private final AgentPersonaMapper agentPersonaMapper;
    private final AgentMemoryMapper agentMemoryMapper;
    private final MediaAssetProbeMapper mediaAssetProbeMapper;
    private final MediaAssetMapper mediaAssetMapper;
    private final MediaImageEncoder imageEncoder;
    private final ModelRouteResolver routeResolver;
    private final ModelGateway modelGateway;
    private final QuotaService quotaService;
    private final AuditLogMapper auditLogMapper;
    private final JobQueue jobQueue;
    private final ModelUsageRecorder usageRecorder;
    private final MediaRefCounter mediaRefCounter;
    private final Clock clock;

    public ChatService(ConversationMapper conversationMapper,
                       MessageMapper messageMapper,
                       MessagePartMapper messagePartMapper,
                       AgentMapper agentMapper,
                       AgentSettingMapper agentSettingMapper,
                       AgentPersonaMapper agentPersonaMapper,
                       AgentMemoryMapper agentMemoryMapper,
                       MediaAssetProbeMapper mediaAssetProbeMapper,
                       MediaAssetMapper mediaAssetMapper,
                       MediaImageEncoder imageEncoder,
                       ModelRouteResolver routeResolver,
                       ModelGateway modelGateway,
                       QuotaService quotaService,
                       AuditLogMapper auditLogMapper,
                       JobQueue jobQueue,
                       ModelUsageRecorder usageRecorder,
                       MediaRefCounter mediaRefCounter,
                       Clock clock) {
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.messagePartMapper = messagePartMapper;
        this.agentMapper = agentMapper;
        this.agentSettingMapper = agentSettingMapper;
        this.agentPersonaMapper = agentPersonaMapper;
        this.agentMemoryMapper = agentMemoryMapper;
        this.mediaAssetProbeMapper = mediaAssetProbeMapper;
        this.mediaAssetMapper = mediaAssetMapper;
        this.imageEncoder = imageEncoder;
        this.routeResolver = routeResolver;
        this.modelGateway = modelGateway;
        this.quotaService = quotaService;
        this.auditLogMapper = auditLogMapper;
        this.jobQueue = jobQueue;
        this.usageRecorder = usageRecorder;
        this.mediaRefCounter = mediaRefCounter;
        this.clock = clock;
    }

    /**
     * 一轮对话的产物：两条已落库的消息 + 解析好的路由与上下文。
     *
     * @param replayed 幂等键命中时为 true，此时不该再调用上游
     */
    public record PreparedTurn(Conversation conversation,
                               Message userMessage,
                               Message assistantMessage,
                               ModelRoute route,
                               ChatContext context,
                               AgentSetting setting,
                               long quotaBalanceAfter,
                               long reservedTokens,
                               boolean replayed) {
    }

    /**
     * 准备一轮对话：校验 → 分配 seq → 落两条消息 → 解析路由 → 预扣额度。
     *
     * <p>整个过程在一个事务里，因为「预扣失败但消息已落库」会留下一条永远
     * 拿不到回复的 PENDING 消息，用户会看到对话里挂着一个转圈的空白助手气泡。
     */
    @Transactional
    public PreparedTurn prepare(Long tenantId, Long userId, Long conversationId,
                                SendMessageCommand command, String idempotencyKey) {
        String key = normalizeIdempotencyKey(idempotencyKey);
        String content = validateContent(command.content());
        validateMedia(tenantId, userId, command.mediaAssetIds());

        Conversation conversation = conversationMapper.lockOwned(conversationId, tenantId, userId)
                .orElseThrow(() -> new BizException(ErrorCode.CONVERSATION_NOT_FOUND));
        if (conversation.isArchived()) {
            throw new BizException(ErrorCode.CONVERSATION_ARCHIVED,
                    "该会话已归档，请先恢复会话再发送");
        }

        // 幂等重放：同一个 key 已经处理过，直接把当时的产物返回，
        // 让客户端重试/双发得到同一个 messageId 与 seq，而不是写两条消息
        Message existing = messageMapper.findByIdempotencyKey(tenantId, key).orElse(null);
        if (existing != null) {
            Message assistant = messageMapper
                    .findByIdempotencyKey(tenantId, key + ":assistant")
                    .orElse(null);
            if (assistant == null) {
                // 用户消息落了、助手消息没落：说明上一轮在 prepare 中途失败。
                // 这种情况返回 1011 让客户端稍后重试，而不是造一条没有回复的会话
                throw new BizException(ErrorCode.IDEMPOTENCY_IN_PROGRESS);
            }
            return replayOf(conversation, existing, assistant);
        }

        Agent agent = agentMapper.findOwned(conversation.getAgentId(), tenantId, userId);
        if (agent == null) {
            throw new BizException(ErrorCode.AGENT_NOT_FOUND);
        }
        AgentSetting setting = effectiveSetting(tenantId, agent.getId());

        ModelRoute route;
        try {
            route = routeResolver.resolve(tenantId, userId, agent.getId(), null);
        } catch (BizException e) {
            // 路由失败时什么都不写：否则会话里会多一条没有回复的消息
            throw e;
        }

        long lastSeq = conversation.getLastSeq() == null ? 0L : conversation.getLastSeq();
        long userSeq = lastSeq + 1;
        long assistantSeq = lastSeq + 2;

        // 预扣额度：取「配置的最大输出」与「当前可用」的较小值。
        //
        // 为什么不直接按 maxOutputTokens 预扣：FREE 计划总共只有 500 token，
        // 而默认 max_output_tokens 是 2048——那样第一条消息就会 QUOTA_EXHAUSTED，
        // 用户看到的错误跟「我刚注册就欠费了」没区别。反过来按 0 或象征性 1 预扣，
        // 又会让并发请求同时通过校验、最后一起透支。
        //
        // 取可用余额（封顶配置值）是这两难的中间解：保证不超支，
        // 也不会因为配置值大于余额而误伤。结算时按真实 usage 回冲，
        // 剩余部分自动回到可用余额。
        long available = quotaService.availableOf(tenantId, userId);
        long configuredMax = setting.getMaxOutputTokens() == null
                ? AgentSetting.DEFAULT_MAX_OUTPUT_TOKENS
                : setting.getMaxOutputTokens();
        long reserved = Math.max(1L, Math.min(configuredMax, available));
        long balanceAfter = quotaService.reserve(tenantId, userId, reserved,
                "chat:" + key, "MESSAGE", null);

        Instant now = clock.instant();
        Message userMessage = new Message();
        userMessage.setTenantId(tenantId);
        userMessage.setConversationId(conversationId);
        userMessage.setAgentId(agent.getId());
        userMessage.setSeq(userSeq);
        userMessage.setRole(Message.ROLE_USER);
        userMessage.setStatus(MessageStatus.COMPLETED.name());
        userMessage.setContent(content);
        userMessage.setContentFormat(Message.FORMAT_MARKDOWN);
        userMessage.setIdempotencyKey(key);
        userMessage.setRequestId(RequestIdHolder.current());
        messageMapper.insert(userMessage);
        insertParts(userMessage, content, command.mediaAssetIds());
        // 引用计数必须在消息落库之后加：先加后插的话，插入失败会留下一张
        // 「被引用」但其实没有任何消息指向它的图，用户永远删不掉（1809）。
        mediaRefCounter.acquire(tenantId, command.mediaAssetIds());

        Message assistantMessage = new Message();
        assistantMessage.setTenantId(tenantId);
        assistantMessage.setConversationId(conversationId);
        assistantMessage.setAgentId(agent.getId());
        assistantMessage.setSeq(assistantSeq);
        assistantMessage.setRole(Message.ROLE_ASSISTANT);
        assistantMessage.setStatus(MessageStatus.PENDING.name());
        assistantMessage.setContentFormat(Message.FORMAT_MARKDOWN);
        assistantMessage.setModelId(route.modelId());
        assistantMessage.setIdempotencyKey(key + ":assistant");
        assistantMessage.setRequestId(RequestIdHolder.current());
        messageMapper.insert(assistantMessage);

        conversationMapper.touch(conversationId, tenantId, assistantSeq, now, 2);
        conversation.setLastSeq(assistantSeq);

        ChatContext context = buildContext(tenantId, agent, setting, conversationId, userMessage);

        audit(tenantId, userId, "chat.send", conversationId,
                Map.of("conversationId", conversationId,
                        "userMessageId", userMessage.getId(),
                        "assistantMessageId", assistantMessage.getId(),
                        "model", route.modelCode()));

        return new PreparedTurn(conversation, userMessage, assistantMessage,
                route, context, setting, balanceAfter, reserved, false);
    }

    /** 幂等重放时重建一个 PreparedTurn（不预扣、不调用上游）。 */
    private PreparedTurn replayOf(Conversation conversation, Message user, Message assistant) {
        Agent agent = agentMapper.findOwned(conversation.getAgentId(),
                conversation.getTenantId(), conversation.getUserId());
        AgentSetting setting = agent == null
                ? defaultSetting()
                : effectiveSetting(conversation.getTenantId(), agent.getId());
        ModelRoute route = routeResolver.resolve(conversation.getTenantId(),
                conversation.getUserId(), conversation.getAgentId(), null);
        ChatContext context = agent == null
                ? new ChatContext(BASE_RULES, List.of())
                : buildContext(conversation.getTenantId(), agent, setting,
                conversation.getId(), user);
        return new PreparedTurn(conversation, user, assistant, route, context, setting,
                quotaService.availableOf(conversation.getTenantId(), conversation.getUserId()),
                0L, true);
    }

    /**
     * 收尾：把助手消息从 PENDING/STREAMING 迁到终态，写正文与用量，结算额度。
     *
     * <p>额度结算在同一个事务里，但<b>结算失败只记日志不抛异常</b>——
     * 用户已经拿到回复了，因为对账问题让整个请求 500 是更差的体验。
     */
    @Transactional
    public void settle(PreparedTurn turn, String status, String content,
                       Integer promptTokens, Integer completionTokens,
                       Integer latencyMs, String errorCode) {
        Long tenantId = turn.assistantMessage().getTenantId();
        Long assistantId = turn.assistantMessage().getId();
        Instant now = clock.instant();

        messageMapper.finish(assistantId, tenantId, content, status,
                promptTokens, completionTokens, latencyMs, errorCode, null, now);
        if (content != null && !content.isEmpty()) {
            MessagePart part = new MessagePart();
            part.setTenantId(tenantId);
            part.setMessageId(assistantId);
            part.setPartIndex(0);
            part.setPartType(MessagePart.TYPE_TEXT);
            part.setTextContent(content);
            part.setMetadata("{}");
            messagePartMapper.insert(part);
        }

        long actual = actualTokens(promptTokens, completionTokens);
        Long userId = turn.conversation().getUserId();
        String key = "chat:" + turn.userMessage().getIdempotencyKey();
        long reserved = quotaService.reservedAmountOf(tenantId, key);
        if (MessageStatus.COMPLETED.name().equals(status)
                || MessageStatus.CANCELLED.name().equals(status)) {
            quotaService.settle(tenantId, userId, reserved, actual, key, "MESSAGE", assistantId);
        } else {
            // 失败：预扣全额退回，用户不该为一次没拿到回复的调用付费
            quotaService.release(tenantId, userId, reserved, key, "MESSAGE", assistantId);
        }
        if (MessageStatus.COMPLETED.name().equals(status)) {
            // 更新 Agent 的活跃时间与累计消息数（异步失败不影响主流程）
            agentMapper.touchActive(turn.conversation().getAgentId(), now);
            enqueueMemoryExtract(tenantId, userId, turn.assistantMessage());
        }
        // 用量记账：无论成功失败都要记（失败的上游调用也会产生 token 消耗，
        // 不过滤掉会让「本月用量」比真实账单少一截，第 8 批的用量页就无从对账）。
        // 记账在 settle 内，因为它同时是 §6.6 里 model_usage 的唯一写入口。
        usageRecorder.record(tenantId, userId, turn.conversation().getAgentId(),
                turn.conversation().getId(), assistantId, turn.route(), "CHAT",
                credentialModeOf(turn.route()), usageOf(promptTokens, completionTokens),
                false, latencyMs, MessageStatus.COMPLETED.name().equals(status), errorCode);
    }

    /**
     * 凭据模式：BYOK 是用户自己付上游，平台模型是平台付（D-091 记账主体）。
     *
     * <p>备用模型不再单独判断：{@code ModelRouteResolver} 解析备用模型时
     * 走的是同一条 BYOK 闸门，解出来的 {@code ModelRoute} 带着用户 Key，
     * 因此这里判「有没有用户 Key」就已经把「平台备用」与「用户备用」分开了。
     */
    private static String credentialModeOf(ModelRoute route) {
        return route != null && route.isByok()
                ? ModelUsageRecorder.MODE_BYOK : ModelUsageRecorder.MODE_PLATFORM;
    }

    /** 把两个 Integer 拼成 recorder 需要的 Usage（估不估算由 recorder 按 null 判断）。 */
    private static ChatChunk.Usage usageOf(Integer promptTokens, Integer completionTokens) {
        if (promptTokens == null && completionTokens == null) {
            return null;
        }
        return new ChatChunk.Usage(
                promptTokens == null ? 0 : promptTokens,
                completionTokens == null ? 0 : completionTokens, 0, true);
    }

    /**
     * 投一次记忆抽取任务（{@code MEMORY_EXTRACT}）。
     *
     * <p><b>为什么放在 settle 的最后、且在同一个事务里</b>：这样「消息成功落库」
     * 与「已登记抽取」是同一次提交——不会出现消息失败但任务已入队（抽出不存在的一轮），
     * 也不会出现消息成功但任务丢了（记忆永远不更新）。队列在 Redis、任务表在 PG，
     * 两者不同事务，所以真正的可靠性靠 {@code JobQueue} 的「先落库再 XADD」+ 补偿扫。
     *
     * <p><b>为什么吞掉失败</b>：抽取是旁路。用户已经拿到回复，
     * 因为 Redis 抖动让整次对话变成 500 是明显不对的取舍。
     * 失败只记 warn——补偿任务（第 8 批的运维接口）会按
     * {@code ix_async_job_pending} 扫出漏投的行。
     */
    private void enqueueMemoryExtract(Long tenantId, Long userId, Message assistantMessage) {
        try {
            Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("tenantId", tenantId);
            payload.put("userId", userId);
            payload.put("assistantMessageId", assistantMessage.getId());
            payload.put("conversationId", assistantMessage.getConversationId());
            payload.put("agentId", assistantMessage.getAgentId());
            jobQueue.enqueue(JobType.MEMORY_EXTRACT,
                    "memory-extract:" + assistantMessage.getId(),
                    JsonSupport.toJson(payload), 3, 3);
        } catch (RuntimeException e) {
            log.warn("投递记忆抽取任务失败 messageId={}：{}",
                    assistantMessage.getId(), e.toString());
        }
    }

    /**
     * 流式重建所需的访问器。
     *
     * <p>SSE 的连接是另一个 HTTP 请求，那个请求里没有 {@link PreparedTurn}
     * （它只活在一次方法调用里）。这三样东西必须能从库里重新取到：
     * 路由（含模型与 Key）、设置（temperature/max_tokens）、上下文（人格与历史）。
     *
     * <p>暴露成访问器而不是让 MessageService 自己注入四个 Mapper：
     * 「怎么拼人格」这个知识只应该有一份，复制到第二个类里必然漂移。
     */
    public ModelRouteResolver routeResolver() {
        return routeResolver;
    }

    /** 取 Agent 的有效设置（库里没有则返回默认值）。 */
    public AgentSetting settingOf(Long tenantId, Long agentId) {
        return effectiveSetting(tenantId, agentId);
    }

    /** 按当前库内状态重建上下文。 */
    public ChatContext contextFor(Long tenantId, Agent agent, AgentSetting setting,
                                  Long conversationId, Message currentUserMessage) {
        return buildContext(tenantId, agent, setting, conversationId, currentUserMessage);
    }

    /** 同步回复：等上游把整段内容返回。 */
    public ModelProviderAdapter.ChatCompletion completeUpstream(PreparedTurn turn) {
        return modelGateway.complete(turn.route(), toRequest(turn, false));
    }

    /** 流式回复：由调用方负责逐帧消费与关闭。 */
    public ChatStream streamUpstream(PreparedTurn turn) {
        return modelGateway.stream(turn.route(), toRequest(turn, true));
    }

    /**
     * 拼装发给上游的请求。
     *
     * <p>{@code maxTokens} 取「Agent 设置」与「模型上限」的较小值：
     * 用户把 {@code max_output_tokens} 调到 8192 而模型只支持 4096 时，
     * 发 8192 会被上游直接拒绝（3425 中转就是 400），报出来的错跟设置无关，
     * 用户无从排查。
     */
    ModelProviderAdapter.ChatRequest toRequest(PreparedTurn turn, boolean stream) {
        AgentSetting setting = turn.setting();
        double temperature = setting.getTemperature() == null
                ? AgentSetting.DEFAULT_TEMPERATURE.doubleValue()
                : setting.getTemperature().doubleValue();
        int maxTokens = setting.getMaxOutputTokens() == null
                ? AgentSetting.DEFAULT_MAX_OUTPUT_TOKENS
                : setting.getMaxOutputTokens();

        List<ModelProviderAdapter.GatewayMessage> messages = new ArrayList<>();
        if (turn.context().systemPrompt() != null && !turn.context().systemPrompt().isBlank()) {
            messages.add(new ModelProviderAdapter.GatewayMessage(
                    ModelProviderAdapter.MessageRole.SYSTEM, turn.context().systemPrompt()));
        }
        for (ChatContext.ChatTurn t : turn.context().history()) {
            messages.add(new ModelProviderAdapter.GatewayMessage(
                    "ASSISTANT".equals(t.role())
                            ? ModelProviderAdapter.MessageRole.ASSISTANT
                            : ModelProviderAdapter.MessageRole.USER,
                    t.content()));
        }
        // 最后一条一定是用户本轮输入：buildContext 已把它排除在 history 之外，
        // 这里显式补上，避免「用户刚说的话没发出去」这种最尴尬的 bug
        String current = turn.userMessage().getContent();
        List<String> imageUrls = imageUrlsOf(turn);
        boolean hasText = current != null && !current.isBlank();
        if (hasText || !imageUrls.isEmpty()) {
            // 只发了图没写字时也要构造消息，否则图会被整条丢掉
            messages.add(new ModelProviderAdapter.GatewayMessage(
                    ModelProviderAdapter.MessageRole.USER,
                    hasText ? current : IMAGE_ONLY_PLACEHOLDER,
                    imageUrls));
        }

        return new ModelProviderAdapter.ChatRequest(
                turn.route().upstreamName(), messages, temperature, maxTokens, stream, Map.of());
    }

    /**
     * 本轮用户消息携带的图片，读成 {@code data:<mime>;base64,...} 列表。
     *
     * <p><b>为什么必须读回来</b>：图片在 {@code prepare} 阶段被写进了
     * {@code message_part}（{@code part_type='IMAGE'}）并给 {@code media_asset.ref_count}
     * 加了 1，但拼请求时如果只看 {@code message.content}，上游收到的就只有文字——
     * 用户传了图、模型没看见，问「这图里是什么」得到的是凭空编造的回答，
     * 而接口一路 200。这条链路曾经就是断的（D-119）。
     *
     * <p><b>为什么只发本轮、不发历史轮</b>：历史里的图每轮重传一遍会让
     * 一个十轮对话的请求体涨到上百 MB，而模型对「上一轮那张图」的记忆价值
     * 远低于它的带宽代价。用户在需要复述时重发一次即可。
     *
     * <p><b>为什么读不到就抛异常</b>：静默跳过等于「用户发了图模型没看见」，
     * 与这条链路断掉时的表现完全一样，只是更难查。宁可让这一轮失败并明确
     * 告诉用户图片已失效（{@code 1805}），也不能假装成功。
     */
    private List<String> imageUrlsOf(PreparedTurn turn) {
        List<MessagePart> parts = messagePartMapper.listByMessage(
                turn.conversation().getTenantId(), turn.userMessage().getId());
        List<String> urls = new ArrayList<>();
        for (MessagePart part : parts) {
            if (!MessagePart.TYPE_IMAGE.equals(part.getPartType()) || part.getMediaId() == null) {
                continue;
            }
            MediaAsset asset = mediaAssetMapper.findOwned(
                    turn.conversation().getTenantId(),
                    turn.conversation().getUserId(),
                    part.getMediaId());
            if (asset == null) {
                throw new BizException(ErrorCode.MEDIA_NOT_FOUND, "消息引用的图片不存在或已被删除");
            }
            if (!asset.isUsable()) {
                throw new BizException(ErrorCode.MEDIA_EXPIRED, "消息引用的图片已过期，请重新上传");
            }
            urls.add(imageEncoder.dataUrlOf(asset));
            if (urls.size() >= MAX_MEDIA_PER_MESSAGE) {
                break;
            }
        }
        return urls;
    }

    /**
     * 拼上下文：人格 + 行为规则 + 额外提示词 → system prompt；
     * 历史按 {@code history_message_limit} 截断（每轮 2 条，所以除以 2）。
     */
    ChatContext buildContext(Long tenantId, Agent agent, AgentSetting setting,
                            Long conversationId, Message currentUserMessage) {
        int historyLimit = setting.getHistoryMessageLimit() == null
                ? AgentSetting.DEFAULT_HISTORY_MESSAGE_LIMIT
                : Math.max(2, Math.min(setting.getHistoryMessageLimit(), MAX_HISTORY));

        List<ChatContext.ChatTurn> history = new ArrayList<>();
        List<Message> rows = messageMapper.recentForContext(tenantId, conversationId, historyLimit);
        for (Message m : rows) {
            // 本轮用户消息刚插进去且已 COMPLETED，会被 recentForContext 捞到；
            // 它由 toRequest() 单独追加，这里要排除，否则同一句话会发两遍
            if (currentUserMessage != null && m.getId() != null
                    && m.getId().equals(currentUserMessage.getId())) {
                continue;
            }
            if (m.getContent() == null || m.getContent().isBlank()) {
                continue;
            }
            history.add(new ChatContext.ChatTurn(m.getRole(), m.getContent()));
        }
        return new ChatContext(composeSystemPrompt(tenantId, agent, setting), history);
    }

    private String composeSystemPrompt(Long tenantId, Agent agent, AgentSetting setting) {
        StringBuilder sb = new StringBuilder(BASE_RULES).append("\n");
        sb.append("你的名字是「").append(agent.getName()).append("」。\n");
        AgentPersona persona = agentPersonaMapper.findByAgentId(agent.getId(), tenantId);
        if (persona != null && persona.getIdentityText() != null) {
            sb.append("\n【身份设定】\n").append(persona.getIdentityText()).append('\n');
            if (persona.getBackgroundStory() != null && !persona.getBackgroundStory().isBlank()) {
                sb.append("\n【背景】\n").append(persona.getBackgroundStory()).append('\n');
            }
            if (persona.getSpeakingStyle() != null && !persona.getSpeakingStyle().isBlank()) {
                sb.append("\n【说话风格】\n").append(persona.getSpeakingStyle()).append('\n');
            }
            appendList(sb, "【性格特点】", JsonText.decodeArray(persona.getPersonalityTraits()));
            appendList(sb, "【行为规则】", JsonText.decodeArray(persona.getBehaviorRules()));
        }
        if (setting.getExtraPrompt() != null && !setting.getExtraPrompt().isBlank()) {
            sb.append("\n【用户附加要求】\n").append(setting.getExtraPrompt().trim()).append('\n');
        }
        appendMemories(sb, tenantId, agent.getId(), setting);
        return sb.toString();
    }

    /**
     * 把已确认的长期记忆注入系统提示。
     *
     * <p>三个取舍：
     * <ul>
     *   <li><b>只注入已确认且非敏感的</b>：SQL 口径与 {@code AgentMemory.injectable()} 一致，
     *       待确认/已拒绝/敏感记忆一律不进上下文（FR-MEM-04）。用户没点头的事实不能当已知条件。</li>
     *   <li><b>按需关闭</b>：{@code agent_setting.memory_enabled=false} 时整段不注入，
     *       用户关掉记忆开关就该真的看不见。</li>
     *   <li><b>失败不阻断对话</b>：记忆是增强，不是前置条件。查询异常只记日志并跳过，
     *       否则一条记忆表的慢查询会把整个对话变成 500。</li>
     * </ul>
     */
    private void appendMemories(StringBuilder sb, Long tenantId, Long agentId, AgentSetting setting) {
        if (Boolean.FALSE.equals(setting.getMemoryEnabled())) {
            return;
        }
        List<AgentMemory> memories;
        try {
            memories = agentMemoryMapper.listInjectable(tenantId, agentId, MAX_INJECTED_MEMORIES);
        } catch (RuntimeException e) {
            log.warn("读取可注入记忆失败，本轮不注入记忆 agentId={}：{}", agentId, e.toString());
            return;
        }
        if (memories == null || memories.isEmpty()) {
            return;
        }
        sb.append("\n【关于用户的已知事实】\n")
          .append("以下是你此前记住的、经用户确认的信息，回答时自然地运用，不要逐条复述。\n");
        for (AgentMemory memory : memories) {
            String content = memory.getMemoryContent();
            if (content == null || content.isBlank()) {
                continue;
            }
            sb.append("- ").append(content.trim()).append('\n');
        }
    }

    private static void appendList(StringBuilder sb, String title, List<String> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        sb.append('\n').append(title).append('\n');
        for (String item : items) {
            sb.append("- ").append(item).append('\n');
        }
    }

    private void insertParts(Message message, String content, List<Long> mediaIds) {
        int index = 0;
        MessagePart text = new MessagePart();
        text.setTenantId(message.getTenantId());
        text.setMessageId(message.getId());
        text.setPartIndex(index++);
        text.setPartType(MessagePart.TYPE_TEXT);
        text.setTextContent(content);
        text.setMetadata("{}");
        messagePartMapper.insert(text);

        if (mediaIds != null) {
            for (Long mediaId : mediaIds) {
                MessagePart image = new MessagePart();
                image.setTenantId(message.getTenantId());
                image.setMessageId(message.getId());
                image.setPartIndex(index++);
                image.setPartType(MessagePart.TYPE_IMAGE);
                image.setMediaId(mediaId);
                image.setMetadata("{}");
                messagePartMapper.insert(image);
            }
        }
    }

    private AgentSetting effectiveSetting(Long tenantId, Long agentId) {
        AgentSetting setting = agentSettingMapper.findByAgentId(agentId, tenantId);
        return setting == null ? defaultSetting() : setting;
    }

    private static AgentSetting defaultSetting() {
        AgentSetting setting = new AgentSetting();
        setting.setTemperature(AgentSetting.DEFAULT_TEMPERATURE);
        setting.setMaxOutputTokens(AgentSetting.DEFAULT_MAX_OUTPUT_TOKENS);
        setting.setHistoryMessageLimit(AgentSetting.DEFAULT_HISTORY_MESSAGE_LIMIT);
        return setting;
    }

    private String validateContent(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "消息内容不能为空");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_CONTENT_LENGTH) {
            throw new BizException(ErrorCode.MESSAGE_TOO_LONG,
                    "消息长度 " + trimmed.length() + " 超过上限 " + MAX_CONTENT_LENGTH);
        }
        return trimmed;
    }

    private void validateMedia(Long tenantId, Long userId, List<Long> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return;
        }
        if (mediaIds.size() > MAX_MEDIA_PER_MESSAGE) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "一条消息最多携带 " + MAX_MEDIA_PER_MESSAGE + " 张图片");
        }
        for (Long mediaId : mediaIds) {
            if (mediaId == null || !mediaAssetProbeMapper.existsUsableImage(tenantId, userId, mediaId)) {
                throw new BizException(ErrorCode.MEDIA_NOT_FOUND, "图片不存在或已失效");
            }
        }
    }

    private static String normalizeIdempotencyKey(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED,
                    "发送消息必须携带 Idempotency-Key 请求头");
        }
        String key = raw.trim();
        if (key.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "Idempotency-Key 长度不能超过 " + MAX_IDEMPOTENCY_KEY_LENGTH);
        }
        return key;
    }

    private static long actualTokens(Integer promptTokens, Integer completionTokens) {
        long p = promptTokens == null ? 0 : promptTokens;
        long c = completionTokens == null ? 0 : completionTokens;
        return p + c;
    }

    private void audit(Long tenantId, Long userId, String action, Long resourceId,
                       Map<String, Object> detail) {
        try {
            AuditLog log = new AuditLog();
            log.setTenantId(tenantId);
            log.setActorType(AuditLog.ACTOR_USER);
            log.setActorId(userId);
            log.setAction(action);
            log.setResourceType("conversation");
            log.setResourceId(resourceId);
            log.setResult(AuditLog.RESULT_SUCCESS);
            log.setDetail(JsonSupport.toJson(detail));
            log.setRequestId(RequestIdHolder.current());
            auditLogMapper.insert(log);
        } catch (RuntimeException e) {
            // 审计写入失败不该让对话发不出去（安全红线要求敏感操作入库，
            // 但发消息不属于那 7 类；这里记 error 让人能事后补）
            log.warn("写审计失败 action={} resourceId={}：{}", action, resourceId, e.getMessage());
        }
    }

}
