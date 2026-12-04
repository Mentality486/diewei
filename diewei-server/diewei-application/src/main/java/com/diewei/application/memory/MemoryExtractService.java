package com.diewei.application.memory;

import com.diewei.application.chat.JsonSupport;
import com.diewei.application.chat.ModelRouteResolver;
import com.diewei.application.usage.ModelUsageRecorder;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.domain.agent.entity.AgentSetting;
import com.diewei.domain.agent.mapper.AgentSettingMapper;
import com.diewei.domain.conversation.entity.Message;
import com.diewei.domain.conversation.mapper.MessageMapper;
import com.diewei.domain.memory.entity.AgentMemory;
import com.diewei.domain.memory.entity.MemoryConflict;
import com.diewei.domain.memory.entity.MemoryConfirmation;
import com.diewei.domain.memory.entity.MemorySource;
import com.diewei.domain.memory.entity.MemoryVersion;
import com.diewei.domain.memory.mapper.AgentMemoryMapper;
import com.diewei.domain.memory.mapper.MemoryConflictMapper;
import com.diewei.domain.memory.mapper.MemoryConfirmationMapper;
import com.diewei.domain.memory.mapper.MemorySourceMapper;
import com.diewei.domain.memory.mapper.MemoryVersionMapper;
import com.diewei.gateway.ModelGateway;
import com.diewei.gateway.provider.ModelProviderAdapter;
import com.diewei.gateway.route.ModelRoute;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 从一轮对话里抽取记忆（{@code MEMORY_EXTRACT}）。
 *
 * <p><b>触发时机</b>（RISK_REGISTER §二 第二条，本轮定夺为「每轮助手回复完成后异步」）：
 * {@code ChatService.settle} 在消息落成 {@code COMPLETED} 之后投一次任务，
 * 去重键 {@code memory-extract:{assistantMessageId}}。选「每轮」而不是「会话结束时」
 * 的理由：会话没有明确的结束动作（用户关掉 App 不算事件），
 * 而「等会话结束」会让记忆永远是空的；选「定时批量」则让用户看不到
 * 「刚说了一句就记住了」的即时反馈。代价是每轮一次上游调用，
 * 因此本服务<b>先判 {@code agent_setting.memory_enabled}</b>，关掉就一次也不调。
 *
 * <p><b>为什么抽出来的记忆默认进待确认</b>（而非直接生效）：契约 FR-MEM-04 规定
 * 「未确认的记忆不进入上下文」。幂等性上也有好处——模型偶尔会抽出「用户今天心情不好」
 * 这种一次性结论，让它先进待确认队列，用户一点就否掉，比让它污染人格便宜得多。
 * 例外是高置信 + 非敏感 + 明确的槽位事实（如姓名、所在地），直接 AUTO_SAVED，
 * 否则「问了三遍名字还是记不住」会被当成功能坏了。
 *
 * <p><b>幂等</b>：同一 assistantMessageId 的抽取结果可能被重投多次。
 * 用「同槽位已存在且内容相同 → 只 reinforce 不新增」来吸收重投；
 * 内容不同则写冲突，而冲突表本身允许多条（用户会看到「有 N 个待决冲突」，
 * 但同一个记忆对不会被写成两条一模一样的 PENDING 冲突，见 {@code existingPendingPair}）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryExtractService {

    /** 抽取提示词。要求模型只输出 JSON 数组，避免它在前面加一段「好的，我来分析」。 */
    private static final String EXTRACT_PROMPT = """
            你是一个记忆抽取器。下面是一轮对话，请从中抽取<b>值得长期记住</b>的用户信息。

            只抽取下列关于「用户本人」的事实：
            - 基本资料（姓名、年龄、性别、所在地、职业、语言）
            - 偏好（喜欢/讨厌什么、风格偏好、口味）
            - 重要事实（家庭、健康、正在做的事）
            - 关系（家人、朋友、同事的关键人物）
            - 目标（想达成什么）
            - 习惯（作息、工作方式、常用工具）
            - 边界禁忌（不要提什么、不要做什么）
            - 事件（有明确时间点、以后可能需要回忆的事）

            不要抽取：
            - 一次性的情绪、天气、闲聊寒暄
            - 助手自己说的内容
            - 从对话里推不出的结论
            - 敏感信息中的证件号、密码、银行卡

            输出格式：一个 JSON 数组，每个元素形如
            {"memoryType":"BASIC_PROFILE","memoryKey":"name","memoryContent":"用户叫王冲","confidence":0.9,"isSensitive":false}
            字段要求：
            - memoryType 必须是这八个之一：BASIC_PROFILE / PREFERENCE / IMPORTANT_FACT / RELATIONSHIP / GOAL / HABIT / BOUNDARY / EVENT
            - memoryKey 是同一类型下的槽位键（小写下划线，如 name / city / diet_preference）；无法归到具体槽位时省略该字段
            - memoryContent 用第三人称陈述句，一句话，不超过 100 字
            - confidence 是 0~1 的小数
            - isSensitive 为 true 表示健康、财务、宗教、性取向等敏感内容
            没有可抽取的内容就输出空数组 []。
            只输出 JSON 数组本身，不要 Markdown 代码块，不要任何解释。
            """;

    /** 一次抽取最多采纳多少条（防止模型列 50 条把待确认队列灌满）。 */
    private static final int MAX_CANDIDATES = 8;
    /** 单条记忆正文上限（与 {@code MemoryService.CONTENT_MAX} 一致）。 */
    private static final int CONTENT_MAX = 1000;
    /** 槽位键上限（与 DDL {@code memory_key VARCHAR(128)} 及契约 ≤64 对齐，取小的那个）。 */
    private static final int KEY_MAX = 64;
    /** 来源摘录上限（DDL {@code memory_source.source_excerpt} 注释：截断 500 字）。 */
    private static final int EXCERPT_MAX = 500;
    /** 自动生效的置信度门槛：低于它一律进待确认。 */
    private static final BigDecimal AUTO_SAVE_CONFIDENCE = new BigDecimal("0.850");
    /** 抽取用的温度：要稳定、可复现，不要发挥。 */
    private static final double TEMPERATURE = 0.20;
    /** 抽取的输出上限：8 条 × 约 120 字，2048 token 足够且不浪费。 */
    private static final int MAX_TOKENS = 2048;

    private final MessageMapper messageMapper;
    private final AgentSettingMapper settingMapper;
    private final AgentMemoryMapper memoryMapper;
    private final MemorySourceMapper sourceMapper;
    private final MemoryConfirmationMapper confirmationMapper;
    private final MemoryConflictMapper conflictMapper;
    private final MemoryVersionMapper versionMapper;
    private final ModelRouteResolver routeResolver;
    private final ModelGateway modelGateway;
    private final ModelUsageRecorder usageRecorder;

    /**
     * 抽取一轮对话的记忆。
     *
     * <p>{@code @Transactional}：抽取结果（记忆 + 来源 + 确认 + 冲突）必须整体成功或整体失败。
     * 半成功会让「记忆存在但没有来源」，而来源正是「因为你说过这句话」的依据。
     *
     * @param tenantId           租户
     * @param assistantMessageId 助手消息 id（抽取的是它前面那轮用户消息）
     * @return 采纳的记忆条数（供处理器记日志）
     */
    @Transactional
    public int extract(Long tenantId, Long assistantMessageId) {
        Optional<Message> found = messageMapper.findById(tenantId, assistantMessageId);
        if (found.isEmpty()) {
            log.info("消息不存在，跳过记忆抽取 messageId={} tenantId={}", assistantMessageId, tenantId);
            return 0;
        }
        Message assistant = found.get();
        if (!Message.ROLE_ASSISTANT.equals(assistant.getRole())) {
            // 只从助手回复后触发（用户消息在等回复时抽，会把半句话当成事实）
            log.debug("非助手消息，跳过抽取 messageId={} role={}", assistantMessageId, assistant.getRole());
            return 0;
        }

        AgentSetting setting = settingMapper.findByAgentId(assistant.getAgentId(), tenantId);
        if (setting != null && Boolean.FALSE.equals(setting.getMemoryEnabled())) {
            log.debug("Agent 已关闭记忆，跳过抽取 agentId={}", assistant.getAgentId());
            return 0;
        }

        String userText = userTextOf(tenantId, assistant);
        String assistantText = assistant.getContent() == null ? "" : assistant.getContent();
        if (userText.isEmpty()) {
            return 0;
        }

        ModelRoute route;
        try {
            route = routeResolver.resolveForPurpose(tenantId, null, assistant.getAgentId(),
                    AgentModelConfig.PURPOSE_MEMORY_EXTRACT, null);
        } catch (BizException e) {
            // 上游没配模型不是「这条记忆抽取失败」，而是「本租户暂时不能抽取」。
            // 抛出去会让任务重试到死信；这里记 warn 后正常返回，等下次对话再试。
            log.warn("记忆抽取无可用模型，跳过 agentId={}：{}", assistant.getAgentId(), e.displayMessage());
            return 0;
        }

        String prompt = "【用户说】\n" + userText + "\n\n【助手回】\n" + truncate(assistantText, 2000);
        // model_usage.user_id 是 NOT NULL，而 message 行里没有 user_id，
        // 只能经会话反查一次（ownerUserId 走 conversation 表，带 tenant_id 分区裁剪）。
        Long userId = messageMapper.ownerUserId(tenantId, assistant.getConversationId());
        ModelProviderAdapter.ChatCompletion completion;
        long startedAt = System.nanoTime();
        try {
            completion = modelGateway.complete(route, new ModelProviderAdapter.ChatRequest(
                    route.upstreamName(),
                    List.of(new ModelProviderAdapter.GatewayMessage(
                                    ModelProviderAdapter.MessageRole.SYSTEM, EXTRACT_PROMPT),
                            new ModelProviderAdapter.GatewayMessage(
                                    ModelProviderAdapter.MessageRole.USER, prompt)),
                    TEMPERATURE, MAX_TOKENS, false, Map.of()));
        } catch (RuntimeException e) {
            usageRecorder.record(tenantId, userId, assistant.getAgentId(), assistant.getConversationId(),
                    assistantMessageId, route, "MEMORY_EXTRACT", route.isByok()
                            ? ModelUsageRecorder.MODE_BYOK : ModelUsageRecorder.MODE_PLATFORM,
                    null, true, elapsedMs(startedAt), false, ErrorCode.INTERNAL_ERROR.code());
            throw e;
        }
        usageRecorder.record(tenantId, userId, assistant.getAgentId(), assistant.getConversationId(),
                assistantMessageId, route, "MEMORY_EXTRACT", route.isByok()
                        ? ModelUsageRecorder.MODE_BYOK : ModelUsageRecorder.MODE_PLATFORM,
                completion.usage(), completion.usage() == null, elapsedMs(startedAt), true, null);

        List<Candidate> candidates = parseCandidates(completion.content());
        if (candidates.isEmpty()) {
            log.debug("本轮无新记忆 messageId={}", assistantMessageId);
            return 0;
        }

        int accepted = 0;
        for (Candidate candidate : candidates) {
            if (accepted >= MAX_CANDIDATES) {
                break;
            }
            if (apply(tenantId, assistant, candidate, route)) {
                accepted++;
            }
        }
        log.debug("记忆抽取完成 messageId={} candidates={} accepted={}",
                assistantMessageId, candidates.size(), accepted);
        return accepted;
    }

    /**
     * 落一条候选记忆。
     *
     * @return 是否真的写入了变化（冲突与自动生效都算）
     */
    private boolean apply(Long tenantId, Message assistant, Candidate candidate, ModelRoute route) {
        AgentMemory existing = candidate.memoryKey() == null ? null
                : memoryMapper.findBySlot(tenantId, assistant.getAgentId(),
                candidate.memoryType(), candidate.memoryKey());

        if (existing != null && sameContent(existing, candidate)) {
            // 重投或「用户又说了一遍」：只强化，不新增。强化是纯增量，重复执行幂等性差，
            // 但这里已由「内容相同」这一条件挡住重复调用造成的膨胀。
            memoryMapper.reinforce(existing.getId(), tenantId);
            return false;
        }
        if (existing != null) {
            // 同槽位不同值：不是覆盖，而是记一条冲突交用户裁决（FR-MEM-05）。
            recordConflict(tenantId, assistant, existing, candidate);
            return true;
        }

        AgentMemory memory = new AgentMemory();
        memory.setTenantId(tenantId);
        memory.setAgentId(assistant.getAgentId());
        memory.setMemoryType(candidate.memoryType());
        memory.setMemoryKey(candidate.memoryKey());
        memory.setMemoryContent(candidate.content());
        memory.setConfidence(candidate.confidence());
        memory.setLayerType(AgentMemory.LAYER_LONG_TERM);
        memory.setFactStatus(AgentMemory.FACT_ACTIVE);
        memory.setConfirmationStatus(decideConfirmation(candidate));
        memory.setSourceMessageId(assistant.getId());
        memory.setSourceType(AgentMemory.SOURCE_MESSAGE);
        memory.setIsLocked(false);
        memory.setIsSensitive(candidate.sensitive());
        memory.setReinforceCount(1);
        memory.setVersionNo(1);
        memoryMapper.insert(memory);

        writeSource(tenantId, memory, assistant, route);
        // 版本快照必须与记忆本体在同一个事务里落：memory_version 挂 append-only 触发器，
        // 但「记忆存在却查不到它的第一版」会让版本历史接口直接返回空——
        // 用户点开「这条记忆怎么来的」看到的是空白页。
        writeVersion(tenantId, memory);
        if (AgentMemory.CONFIRM_PENDING.equals(memory.getConfirmationStatus())) {
            writeConfirmation(tenantId, memory);
        }
        return true;
    }

    /**
     * 写 CREATE 版本快照。
     *
     * <p>不复用 {@code MemoryService.writeVersion}：那个方法是包级可见且绑着
     * {@code MemoryService} 的字段，跨类调用会把 <b>service 之间</b>塞进一层依赖，
     * 而这里只需要往 {@code memory_version} 插一行。
     */
    private void writeVersion(Long tenantId, AgentMemory memory) {
        MemoryVersion version = new MemoryVersion();
        version.setTenantId(tenantId);
        version.setMemoryId(memory.getId());
        version.setVersionNo(memory.getVersionNo() == null ? 1 : memory.getVersionNo());
        version.setContentSnapshot(memory.getMemoryContent());
        version.setConfidence(memory.getConfidence());
        version.setChangeType(MemoryVersion.CHANGE_CREATE);
        // 抽取是系统行为，没有「谁改的」；记 null 而不是硬编一个系统用户 id。
        version.setChangedBy(null);
        version.setChangeReason("记忆抽取自动创建");
        versionMapper.insert(version);
    }

    /**
     * 决定新记忆是「自动生效」还是「等用户确认」。
     *
     * <p>敏感内容<b>永远</b>进待确认：健康、财务这类东西即使模型很有把握，
     * 让用户点一下的成本也远低于记错的代价。
     */
    private static String decideConfirmation(Candidate candidate) {
        if (candidate.sensitive()) {
            return AgentMemory.CONFIRM_PENDING;
        }
        if (candidate.memoryKey() != null && candidate.confidence().compareTo(AUTO_SAVE_CONFIDENCE) >= 0) {
            return AgentMemory.CONFIRM_AUTO_SAVED;
        }
        return AgentMemory.CONFIRM_PENDING;
    }

    private void writeSource(Long tenantId, AgentMemory memory, Message assistant, ModelRoute route) {
        MemorySource source = new MemorySource();
        source.setTenantId(tenantId);
        source.setMemoryId(memory.getId());
        source.setSourceMessageId(assistant.getId());
        source.setSourceExcerpt(truncate(userTextOf(tenantId, assistant), EXCERPT_MAX));
        source.setSourceRole(Message.ROLE_USER);
        source.setExtractedAt(Instant.now());
        source.setExtractModelId(route == null ? null : route.modelId());
        sourceMapper.insert(source);
    }

    private void writeConfirmation(Long tenantId, AgentMemory memory) {
        MemoryConfirmation confirmation = new MemoryConfirmation();
        confirmation.setTenantId(tenantId);
        confirmation.setAgentId(memory.getAgentId());
        confirmation.setMemoryId(memory.getId());
        confirmation.setQuestionText(truncate("我记住了：" + memory.getMemoryContent() + "，对吗？", 512));
        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("memoryType", memory.getMemoryType());
        candidate.put("slot", memory.getMemoryKey());
        candidate.put("value", memory.getMemoryContent());
        candidate.put("confidence", memory.getConfidence());
        confirmation.setCandidate(JsonSupport.toJson(candidate));
        confirmation.setStatus(MemoryConfirmation.STATUS_PENDING);
        confirmationMapper.insert(confirmation);
    }

    /** 写冲突。已有同一个 PENDING 对时不再重复写（重投保护）。 */
    private void recordConflict(Long tenantId, Message assistant, AgentMemory existing, Candidate candidate) {
        if (conflictMapper.countPendingOf(existing.getId(), tenantId) > 0) {
            log.debug("已有待决冲突，跳过 memoryId={}", existing.getId());
            return;
        }
        MemoryConflict conflict = new MemoryConflict();
        conflict.setTenantId(tenantId);
        conflict.setAgentId(assistant.getAgentId());
        conflict.setExistingMemoryId(existing.getId());
        conflict.setIncomingMemoryId(null);
        conflict.setConflictType(MemoryConflict.TYPE_VALUE_DIFF);
        conflict.setExistingContent(existing.getMemoryContent());
        conflict.setIncomingContent(candidate.content());
        conflict.setResolution(MemoryConflict.RES_PENDING);
        conflict.setSourceMessageId(assistant.getId());
        conflictMapper.insert(conflict);
    }

    private static boolean sameContent(AgentMemory existing, Candidate candidate) {
        String a = existing.getMemoryContent() == null ? "" : existing.getMemoryContent().trim();
        return a.equals(candidate.content());
    }

    /**
     * 取本轮用户消息正文。
     *
     * <p>用 {@code afterSeq = assistant.seq - 2} 反查不划算（要再查一次 seq），
     * 这里直接按「助手消息 seq 的上一条」语义：{@code beforeSeq = assistant.seq}
     * 倒序取 1 条，再确认它是 USER。
     */
    private String userTextOf(Long tenantId, Message assistant) {
        Long beforeSeq = assistant.getSeq() == null ? null : assistant.getSeq() - 1;
        if (beforeSeq == null || beforeSeq < 1) {
            return "";
        }
        List<Message> rows = messageMapper.listBySeq(tenantId, assistant.getConversationId(),
                beforeSeq + 1, null, true, 1);
        if (rows.isEmpty()) {
            return "";
        }
        Message previous = rows.get(0);
        if (!Message.ROLE_USER.equals(previous.getRole())) {
            return "";
        }
        return previous.getContent() == null ? "" : previous.getContent().trim();
    }

    /** 解析模型输出；任何解析失败都当作「没抽到」而不是抛异常（重试也不会变好）。 */
    private List<Candidate> parseCandidates(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String json = stripCodeFence(raw.trim());
        JsonNode root = JsonSupport.readTree(json);
        if (root == null) {
            // 模型偶尔会在 JSON 前后加一句话，取第一个 [ 到最后一个 ] 再试一次
            int start = json.indexOf('[');
            int end = json.lastIndexOf(']');
            if (start >= 0 && end > start) {
                root = JsonSupport.readTree(json.substring(start, end + 1));
            }
        }
        if (root == null || !root.isArray()) {
            log.warn("记忆抽取输出不是 JSON 数组，已忽略：{}", truncate(raw, 200));
            return List.of();
        }
        List<Candidate> out = new ArrayList<>(root.size());
        for (JsonNode node : root) {
            Candidate candidate = toCandidate(node);
            if (candidate != null) {
                out.add(candidate);
            }
        }
        return out;
    }

    private Candidate toCandidate(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        String type = textOf(node, "memoryType");
        String content = textOf(node, "memoryContent");
        if (type == null || content == null || content.isEmpty()) {
            return null;
        }
        String upper = type.trim().toUpperCase(java.util.Locale.ROOT);
        if (!MemoryService.MEMORY_TYPES.contains(upper)) {
            // 模型编了个类型：宁可丢掉这一条，也不要让非法值撞 CHECK 约束把整批回滚
            log.debug("忽略未知记忆类型 type={}", type);
            return null;
        }
        String key = normalizeKey(textOf(node, "memoryKey"));
        String body = truncate(content.trim(), CONTENT_MAX);
        if (body.isEmpty()) {
            return null;
        }
        BigDecimal confidence = BigDecimal.valueOf(0.5);
        JsonNode confidenceNode = node.get("confidence");
        if (confidenceNode != null && confidenceNode.isNumber()) {
            double value = confidenceNode.asDouble();
            if (value >= 0 && value <= 1) {
                confidence = BigDecimal.valueOf(value);
            }
        }
        JsonNode sensitiveNode = node.get("isSensitive");
        boolean sensitive = sensitiveNode != null && sensitiveNode.asBoolean(false);
        return new Candidate(upper, key, body, confidence, sensitive);
    }

    private static String normalizeKey(String key) {
        if (key == null) {
            return null;
        }
        String text = key.trim().toLowerCase(java.util.Locale.ROOT);
        if (text.isEmpty()) {
            return null;
        }
        // 模型可能给出带空格或超长的键：转成合法标识符再截断，而不是整条丢弃
        text = text.replaceAll("[^a-z0-9_]", "_");
        return text.length() > KEY_MAX ? text.substring(0, KEY_MAX) : text;
    }

    private static String stripCodeFence(String text) {
        if (!text.startsWith("```")) {
            return text;
        }
        int firstLineEnd = text.indexOf('\n');
        if (firstLineEnd < 0) {
            return text;
        }
        int end = text.lastIndexOf("```");
        return end > firstLineEnd ? text.substring(firstLineEnd + 1, end).trim() : text;
    }

    private static String textOf(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return text == null || text.isBlank() ? null : text;
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max) + "…";
    }

    private static int elapsedMs(long startedAt) {
        return (int) ((System.nanoTime() - startedAt) / 1_000_000L);
    }

    /** 一个候选记忆（模型输出解析后的强类型形态）。 */
    private record Candidate(String memoryType, String memoryKey, String content,
                             BigDecimal confidence, boolean sensitive) {
    }
}
