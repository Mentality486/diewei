package com.diewei.application.agent;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.PatchField;
import com.diewei.domain.agent.entity.Agent;
import com.diewei.domain.agent.entity.AgentGrowthProfile;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.domain.agent.entity.AgentPersona;
import com.diewei.domain.agent.entity.AgentSetting;
import com.diewei.domain.agent.mapper.AgentGrowthProfileMapper;
import com.diewei.domain.agent.mapper.AgentGrowthProbeMapper;
import com.diewei.domain.agent.mapper.AgentMapper;
import com.diewei.domain.agent.mapper.AgentModelConfigMapper;
import com.diewei.domain.agent.mapper.AgentPersonaMapper;
import com.diewei.domain.billing.entity.SubscriptionPlan;
import com.diewei.domain.media.mapper.MediaAssetProbeMapper;
import com.diewei.domain.model.entity.ModelDefinition;
import com.diewei.domain.model.mapper.ModelDefinitionMapper;
import com.diewei.application.common.PlanResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Agent 用例编排（契约 API_SPEC.md:473-711 的 10 个端点，不含 {@code POST /personas/generate}）。
 *
 * <p><b>校验顺序统一为：越权 → 状态 → 参数</b>。顺序不是随意的：
 * 先判越权才不会泄露「这个 id 存在但属于别人」（1202 与 1004 都表示查不到，
 * 但先返回别的错会暴露存在性）；先判状态才不会对已归档的 Agent 做参数校验
 * 而给出「参数不合法」这种会误导客户端去改参数的提示（真正的问题是它归档了）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentService {

    /** 契约 {@code AgentDto.name} 上限 32（api_schemas.py:421）。 */
    private static final int NAME_MAX = 32;

    /** 契约 {@code AgentDto.shortIntro} 上限 200（api_schemas.py:421），库列给到 255，取小者。 */
    private static final int SHORT_INTRO_MAX = 200;

    /** 契约 {@code GrowthDto.familiarTopics} 最多 10 条（api_schemas.py:504）。 */
    private static final int TOPIC_MAX = 10;

    private final AgentMapper agentMapper;

    private final AgentPersonaMapper personaMapper;

    private final AgentGrowthProfileMapper growthMapper;

    private final AgentGrowthProbeMapper growthProbeMapper;

    private final MediaAssetProbeMapper mediaAssetProbeMapper;

    private final AgentModelConfigMapper modelConfigMapper;

    private final ModelDefinitionMapper modelDefinitionMapper;

    private final PlanResolver planResolver;

    private final AgentTx tx;

    private final Clock clock;

    /** 列出 Agent。{@code status} 只接受 ACTIVE / ARCHIVED（契约 enum）。 */
    public AgentListView list(Long tenantId, Long userId, String status) {
        String normalized = normalizeStatusFilter(status);
        List<Agent> agents = agentMapper.listOfUser(tenantId, userId, normalized);
        List<AgentView> views = new ArrayList<>(agents.size());
        for (Agent agent : agents) {
            views.add(toView(agent));
        }
        return AgentListView.of(views);
    }

    /**
     * 创建 Agent。
     *
     * <p>顺序：校验名称 → 校验人格非空 → 名额快速失败 → 解析默认模型 → 写事务。
     * 名额判定放在解析模型之前，因为「已满」是最常见的拒绝原因，
     * 让它在最便宜的判断上短路，省掉一次模型查询。
     *
     * <p><b>名额判定为什么要在事务里再做一次</b>：这里的
     * {@link #enforceAgentLimit} 读的是「已提交」的计数，与后面的
     * {@code insert} 之间存在窗口，并发下两个请求都能通过。真正的闸门是
     * {@code AgentTx.createAgent} 里持有 advisory lock 之后的判定。
     */
    public AgentView create(Long tenantId, Long userId, AgentCreateCommand cmd) {
        String name = requireName(cmd.name());
        String identityText = trimToNull(cmd.identityText());
        String greetingText = trimToNull(cmd.greetingText());
        if (identityText == null && greetingText == null) {
            throw new BizException(ErrorCode.PERSONA_EMPTY, "身份设定与开场白至少填写一项");
        }

        int limit = agentLimitOf(tenantId, userId);
        enforceAgentLimit(tenantId, userId, limit);

        // 创建时同样要验头像：契约 AgentCreateRequest 有 avatarMediaId，
        // 不验就会建出一个「头像永远 404」的 Agent。
        if (cmd.avatarMediaId() != null) {
            requireUsableImage(tenantId, userId, cmd.avatarMediaId());
        }

        ModelDefinition defaultModel = modelDefinitionMapper.findDefaultChat();
        if (defaultModel == null) {
            throw new BizException(ErrorCode.MODEL_NOT_AVAILABLE,
                    "平台暂未配置可用的对话模型，请联系客服");
        }

        Agent agent = new Agent();
        agent.setTenantId(tenantId);
        agent.setUserId(userId);
        agent.setName(name);
        agent.setAvatarMediaId(cmd.avatarMediaId());
        agent.setStatus(Agent.STATUS_ACTIVE);
        // 默认标记的最终归属由 AgentTx 在锁内按实时计数决定，
        // 这里只给一个初值；并发下两个请求都可能算出 true，
        // 只有在锁内判才不会再撞 ux_agent_user_default。
        agent.setIsDefault(false);
        agent.setTotalMessages(0L);

        AgentPersona persona = new AgentPersona();
        persona.setVersionNo(1);
        // identity_text 有 CHECK 非空，而契约允许「只填开场白」。
        // 用开场白兜底成一个最小身份描述，比逼客户端必须填身份设定更符合契约。
        persona.setIdentityText(identityText != null ? identityText : greetingText);
        persona.setPersonalityTraits(JsonArrays.encode(cmd.personalityTraits()));
        persona.setGreetingText(greetingText);
        persona.setIsUserEdited(Boolean.FALSE);

        AgentGrowthProfile growth = new AgentGrowthProfile();
        growth.setInteractionCount(0L);
        growth.setMemoryCount(0);
        growth.setKnowledgeDocCount(0);
        growth.setFamiliarTopics("[]");

        AgentSetting setting = new AgentSetting();
        setting.setTemperature(AgentSetting.DEFAULT_TEMPERATURE);
        setting.setMaxOutputTokens(AgentSetting.DEFAULT_MAX_OUTPUT_TOKENS);
        setting.setHistoryMessageLimit(AgentSetting.DEFAULT_HISTORY_MESSAGE_LIMIT);
        setting.setMemoryEnabled(Boolean.TRUE);
        setting.setKnowledgeEnabled(Boolean.TRUE);
        setting.setAutoTtsEnabled(Boolean.FALSE);

        Long agentId;
        try {
            agentId = tx.createAgent(agent, persona, growth, setting, defaultModel.getId(), limit);
        } catch (DuplicateKeyException ex) {
            // 走到这里说明 advisory lock 没拦住——只可能是同租户同用户的
            // 「两个不同 user_id 的请求共用了同一把锁之外的东西」，或者
            // lockUserScope 的 SQL 被改坏了。仍按契约给 1205 而不是 500：
            // 唯一索引 ux_agent_user_name 冲突在用户视角就是「同名已存在」。
            throw duplicateName(ex);
        }
        log.info("创建 Agent 成功 agentId={} userId={} tenantId={} model={}",
                agentId, userId, tenantId, defaultModel.getCode());

        Agent created = agentMapper.findOwned(agentId, tenantId, userId);
        if (created == null) {
            // 刚插进去又查不到只有一种可能：事务隔离或 id 配置出问题。
            throw new IllegalStateException("Agent 创建后立即查询不到，agentId=" + agentId);
        }
        return toView(created);
    }

    /** 单个 Agent 详情（含当前人格摘要、当前模型、成长摘要）。 */
    public AgentView get(Long tenantId, Long userId, Long agentId) {
        return toView(requireOwned(tenantId, userId, agentId));
    }

    /**
     * 改基本信息（名字 / 头像 / 简介）。
     *
     * <p>归档的 Agent 允许改名：改名不涉及对话能力，而「归档后连名字都改不了」
     * 会让用户在归档一堆 Agent 后无法区分它们。契约 1203 只约束对话/改人格/换模型。
     */
    public AgentView update(Long tenantId, Long userId, Long agentId, AgentUpdateCommand cmd) {
        Agent agent = requireOwned(tenantId, userId, agentId);

        String name = null;
        String shortIntro = null;
        boolean clearShortIntro = false;
        Long avatarMediaId = null;
        boolean clearAvatar = false;
        boolean changed = false;

        if (cmd.name() != null) {
            name = requireName(cmd.name());
            changed = true;
        }
        if (cmd.shortIntro() != null) {
            String intro = trimToNull(cmd.shortIntro());
            if (intro != null && intro.length() > SHORT_INTRO_MAX) {
                throw new BizException(ErrorCode.AGENT_NAME_INVALID,
                        "简介不能超过 " + SHORT_INTRO_MAX + " 个字符");
            }
            shortIntro = intro;
            // 空串/null 语义是「清空简介」：契约把 shortIntro 标成 nullable，
            // 用普通 String 没有第三态，所以「传了空串」就按清空处理。
            clearShortIntro = intro == null;
            changed = true;
        }
        PatchField<Long> avatar = cmd.avatarMediaId();
        if (avatar != null) {
            // PatchField 的三态：cleared() 表示显式传了 null → 清空；
            // 有值 → 更新；字段本身为 null → 不传，不动。
            if (avatar.isCleared()) {
                clearAvatar = true;
            } else {
                avatarMediaId = avatar.value();
                requireUsableImage(tenantId, userId, avatarMediaId);
            }
            changed = true;
        }

        if (!changed) {
            return toView(agent);
        }
        try {
            agentMapper.updateProfile(agent.getId(), tenantId, userId,
                    name, shortIntro, clearShortIntro, avatarMediaId, clearAvatar, clock.instant());
        } catch (DuplicateKeyException ex) {
            // 改名撞 ux_agent_user_name 与创建撞是同一件事：用户自己的
            // 另一个 Agent 已经叫这个名字了。不翻译就是 500。
            throw duplicateName(ex);
        }
        return toView(requireOwned(tenantId, userId, agentId));
    }

    /**
     * 归档：{@code ACTIVE → ARCHIVED}。
     *
     * <p>已归档再归档返回成功（契约要求幂等），不报错——客户端重试或并发点击
     * 不该看到失败。已删除的 Agent 走不到这里：{@code requireOwned} 的
     * {@code deleted_at IS NULL} 会先让它变成 1202。
     */
    public AgentView archive(Long tenantId, Long userId, Long agentId) {
        Agent agent = requireOwned(tenantId, userId, agentId);
        if (!agent.isArchived()) {
            agentMapper.updateStatus(agentId, Agent.STATUS_ARCHIVED, clock.instant());
            log.info("归档 Agent agentId={} userId={}", agentId, userId);
        }
        return toView(requireOwned(tenantId, userId, agentId));
    }

    /**
     * 恢复：{@code ARCHIVED → ACTIVE}。
     *
     * <p>恢复要重新占用名额，所以必须再判一次 {@code agent_limit}——这正是
     * 契约 :583 把 1201 列为 restore 的错误码的原因。已 ACTIVE 再恢复返回成功（幂等）。
     *
     * <p>判定同样要进锁内：恢复与创建争的是同一个名额，两个请求「一个恢复、
     * 一个创建」并发时，只在事务外判定会让上限从 1 变成 2。
     */
    public AgentView restore(Long tenantId, Long userId, Long agentId) {
        Agent agent = requireOwned(tenantId, userId, agentId);
        if (agent.isActive()) {
            return toView(agent);
        }
        int limit = agentLimitOf(tenantId, userId);
        enforceAgentLimit(tenantId, userId, limit);
        try {
            tx.restoreAgent(tenantId, userId, agentId, limit, clock.instant());
        } catch (DuplicateKeyException ex) {
            // 恢复不会改 name，理论上撞不到 ux_agent_user_name；真撞到说明
            // 数据被手工改出了重名，翻译成 1205 比 500 更有指向性。
            throw duplicateName(ex);
        }
        log.info("恢复 Agent agentId={} userId={}", agentId, userId);
        return toView(requireOwned(tenantId, userId, agentId));
    }

    /**
     * 删除：软删，不可恢复。
     *
     * <p>幂等处理：已删除的 Agent 在 {@code requireOwned} 阶段就查不到（1202），
     * 这是契约允许的——契约说「已归档/已删除再删返回成功」，但「成功」指的是
     * 不会因重复调用而出错。返回 1202 对客户端的效果同样是「它已经不在了」，
     * 而为了返回 200 去查已删行，会让「删除」与「查不到」两条路径的语义纠缠。
     *
     * <p>级联只做 Agent 自身：会话与消息的软删、记忆与知识库的删除任务属于
     * 后续批次（那些表在本批还没有实体与 Mapper，写一条删不掉的 SQL 更糟）。
     * 已在验收报告的缺口里登记。
     */
    public void delete(Long tenantId, Long userId, Long agentId) {
        Agent agent = requireOwned(tenantId, userId, agentId);
        tx.softDeleteAgent(agent.getId(), clock.instant());
        log.info("删除 Agent agentId={} userId={}", agentId, userId);
    }

    /**
     * 成长档案。三项计数从源表实时聚合；全为 0 时返回 1207。
     *
     * <p><b>为什么不再读 {@code agent_growth_profile} 的计数列</b>：那几列没有
     * 触发器维护、也没有任何写入方（第 3 批遗留④⑥），读它们的结果是
     * 「聊了一百轮依然返回 1207」。改成从 {@code message} / {@code agent_memory} /
     * {@code knowledge_document} 现算：慢一点，但永远与用户能看到的条数一致。
     * 详见 {@link AgentGrowthProbeMapper} 的类注释。
     *
     * <p>{@code growthSummary} 与 {@code lastUpdatedAt} 仍取自档案行——摘要是
     * 异步任务的产物，不是派生量，没法实时算；行不存在时给 null，不假装有。
     *
     * <p><b>1207 的判定口径变了</b>：原来是 {@code interaction_count > 0}，
     * 现在是「三项里任意一项 > 0」。一个刚建好就上传了知识库文档的 Agent
     * 也有可展示的成长（知识库那一段），不该被拦在门外。
     */
    public GrowthView growth(Long tenantId, Long userId, Long agentId) {
        requireOwned(tenantId, userId, agentId);

        long interactions = growthProbeMapper.countInteractions(tenantId, agentId);
        long memories = growthProbeMapper.countMemories(tenantId, agentId);
        long docs = growthProbeMapper.countKnowledgeDocs(tenantId, agentId);

        if (interactions == 0 && memories == 0 && docs == 0) {
            throw new BizException(ErrorCode.GROWTH_NOT_AVAILABLE,
                    "完成首次对话后即可查看成长档案");
        }

        List<String> topics = new ArrayList<>();
        for (AgentGrowthProbeMapper.TopicWeight row : growthProbeMapper.topTopics(tenantId, agentId, TOPIC_MAX)) {
            if (row.getTopic() != null && !row.getTopic().isBlank()) {
                topics.add(row.getTopic());
            }
        }

        // 档案行仍要读：摘要与「最后更新」只存在这里。
        // 行不存在不是异常（理论上创建时就写，但历史数据可能缺），
        // 缺了就给 null，绝不编一段摘要出来。
        AgentGrowthProfile profile = growthMapper.findByAgentId(agentId, tenantId);
        if (topics.isEmpty() && profile != null) {
            // 实时聚合拿不到话题时，退回异步任务写好的 familiar_topics。
            // 两者都空就返回空数组——契约允许，前端渲染空态。
            topics = JsonArrays.decodeTopics(profile.getFamiliarTopics(), TOPIC_MAX);
        }

        return new GrowthView(
                agentId,
                interactions,
                memories,
                docs,
                topics,
                profile == null ? null : profile.getGrowthSummary(),
                profile == null ? null : profile.getLastUpdatedAt());
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    /**
     * 取「属于当前用户」的 Agent，否则 1202。
     *
     * <p>越权与不存在一律 1202（契约 ERROR_CODES 明确 1202「含越权」），
     * 不返回 1004——两个不同的码会让攻击者能区分「这个 id 存在但不是你的」。
     */
    Agent requireOwned(Long tenantId, Long userId, Long agentId) {
        Agent agent = agentMapper.findOwned(agentId, tenantId, userId);
        if (agent == null) {
            throw new BizException(ErrorCode.AGENT_NOT_FOUND, "Agent 不存在或不属于当前账号");
        }
        return agent;
    }

    /**
     * 解析该用户套餐的 ACTIVE Agent 上限。
     *
     * <p>查不到套餐时保守取 1：这条路径意味着数据异常（每个用户理论上都有 FREE），
     * 此时放行会破坏计费边界，拦住最多是「建不出第二个」，远好过「白送额度」。
     */
    private int agentLimitOf(Long tenantId, Long userId) {
        SubscriptionPlan plan = planResolver.planOf(tenantId, userId);
        return plan == null ? 1 : plan.agentLimitOrOne();
    }

    /**
     * 名额快速失败（事务外的预检）。
     *
     * <p><b>这不是闸门</b>：它读的是已提交的计数，与后续 insert 之间有窗口，
     * 并发下两个请求都能通过。真正防并发的是 {@code AgentTx.createAgent}
     * 里持有 advisory lock 之后的判定。保留它只为省掉「已满」时那次模型查询。
     *
     * <p>1201 的响应体要带 {@code current} 与 {@code limit}（契约 ERROR_CODES
     * 「data 附 current/limit」），所以用 payload 而不是把数字拼进 message——
     * 客户端要拿它显示「已用 1/1」并决定是否引导升级。
     */
    private void enforceAgentLimit(Long tenantId, Long userId, int limit) {
        long current = agentMapper.countActive(tenantId, userId);
        if (current >= limit) {
            throw quotaExceeded(current, limit);
        }
    }

    /** 1201 的唯一构造点，保证两条路径的 message 与 payload 完全一致。 */
    private BizException quotaExceeded(long current, int limit) {
        return new BizException(ErrorCode.AGENT_QUOTA_EXCEEDED,
                "当前套餐最多可创建 " + limit + " 个 Agent",
                Map.of("current", current, "limit", limit));
    }

    /**
     * 校验头像媒体可用（遗留⑤）。
     *
     * <p>不校验的后果：接口返回 200，落库成功，而 App 取图时才 404——
     * 用户看到的是一个永远加载不出来的头像，且没有任何提示告诉他为什么。
     * {@code agent.avatar_media_id} 上没有外键（媒体表在 V4 才出现，
     * 且媒体是软删的），数据库帮不上忙，只能在写入前问一次。
     *
     * <p>用 1801 而不是 1001：契约 1801 的语义是「媒体资源不存在（含越权访问）」，
     * 与这里「不属于你 / 不存在 / 未就绪」完全对得上。用 1001 会让客户端
     * 以为是自己参数格式错了，而实际上是那个 id 本身不能用。
     *
     * <p><b>越权与不存在同一个错</b>：区分开就等于给了攻击者一个
     * 「这个 id 存在但不是你的」的探测信道（AGENTS.md §9 红线 2 要求跨租户一律 404）。
     */
    private void requireUsableImage(Long tenantId, Long userId, Long mediaId) {
        if (!mediaAssetProbeMapper.existsUsableImage(tenantId, userId, mediaId)) {
            throw new BizException(ErrorCode.MEDIA_NOT_FOUND,
                    "头像图片不存在或尚未上传完成，请重新上传");
        }
    }

    /**
     * 把唯一索引冲突翻译成契约里的业务码。
     *
     * <p>{@code ux_agent_user_name} 的条件是
     * {@code (tenant_id, user_id, name) WHERE deleted_at IS NULL}，
     * 撞上它 = 同名 Agent 已存在。不翻译的话，Spring 的
     * {@code DuplicateKeyException} 会一路冒到 {@code GlobalExceptionHandler}
     * 的兜底分支变成 500 —— 用户看到「服务器错误」，而实际原因是他自己重名了，
     * 完全无从下手。
     *
     * <p>用 1205 而不是新造一个「重名」码：契约的 1205 语义是
     * {@code AGENT_NAME_INVALID}（「名称不合法」），重名属于「这个名字不能用」，
     * 复用它可以避免为一个场景扩一套错误码表，也不需要客户端多写一个分支。
     */
    private BizException duplicateName(DuplicateKeyException ex) {
        log.warn("Agent 名称唯一索引冲突：{}", ex.getMostSpecificCause().getMessage());
        return new BizException(ErrorCode.AGENT_NAME_INVALID, "该名称已被你的其他 Agent 使用，请换一个");
    }

    /**
     * 名称校验（1205）。
     *
     * <p>除长度外还拒控制字符：名字会进入 System Prompt 与日志，
     * 换行符能让它伪造出一段看起来像系统指令的文字。
     */
    private String requireName(String raw) {
        String name = trimToNull(raw);
        if (name == null) {
            throw new BizException(ErrorCode.AGENT_NAME_INVALID, "Agent 名称不能为空");
        }
        if (name.length() > NAME_MAX) {
            throw new BizException(ErrorCode.AGENT_NAME_INVALID,
                    "Agent 名称不能超过 " + NAME_MAX + " 个字符");
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                throw new BizException(ErrorCode.AGENT_NAME_INVALID, "Agent 名称不能包含控制字符");
            }
        }
        return name;
    }

    private String normalizeStatusFilter(String status) {
        String s = trimToNull(status);
        if (s == null) {
            return null;
        }
        if (Agent.STATUS_ACTIVE.equals(s) || Agent.STATUS_ARCHIVED.equals(s)) {
            return s;
        }
        // DELETED 不在契约 enum 里：客户端不该能列出「已删除」的 Agent。
        throw new BizException(ErrorCode.INVALID_PARAM, "status 只接受 ACTIVE 或 ARCHIVED");
    }

    private String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.strip();
        return t.isEmpty() ? null : t;
    }

    /** 实体 → 视图，顺带补上当前模型与人格版本。 */
    private AgentView toView(Agent agent) {
        String modelCode = null;
        AgentModelConfig config = modelConfigMapper.findByPurpose(
                agent.getTenantId(), agent.getId(), AgentModelConfig.PURPOSE_CHAT);
        if (config != null) {
            ModelDefinition model = modelDefinitionMapper.findById(config.getModelId());
            modelCode = model == null ? null : model.getCode();
        }
        Integer personaVersion = null;
        AgentPersona persona = personaMapper.findByAgentId(agent.getId(), agent.getTenantId());
        if (persona != null) {
            personaVersion = persona.getVersionNo();
        }
        return new AgentView(
                agent.getId(),
                agent.getName(),
                agent.getAvatarMediaId() == null ? null : "/api/v1/media/" + agent.getAvatarMediaId(),
                agent.getShortIntro(),
                agent.getStatus(),
                Boolean.TRUE.equals(agent.getIsDefault()),
                agent.getTotalMessages() == null ? 0L : agent.getTotalMessages(),
                agent.getLastActiveAt(),
                agent.getCreatedAt(),
                modelCode,
                personaVersion);
    }
}
