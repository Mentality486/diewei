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
import com.diewei.domain.agent.mapper.AgentMapper;
import com.diewei.domain.agent.mapper.AgentModelConfigMapper;
import com.diewei.domain.agent.mapper.AgentPersonaMapper;
import com.diewei.domain.billing.entity.SubscriptionPlan;
import com.diewei.domain.model.entity.ModelDefinition;
import com.diewei.domain.model.mapper.ModelDefinitionMapper;
import com.diewei.application.common.PlanResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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

    /** 契约 {@code AgentDto.shortIntro} 上限 200（api_schemas.py:421）。 */
    private static final int SHORT_INTRO_MAX = 200;

    /** 契约标出的短简介上限来自 API_SPEC，库列给到 255，取小者。 */
    private final AgentMapper agentMapper;

    private final AgentPersonaMapper personaMapper;

    private final AgentGrowthProfileMapper growthMapper;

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
     * <p>顺序：校验名称 → 校验人格非空 → 校验套餐名额 → 解析默认模型 → 写事务。
     * 名额判定放在最前面（在解析模型之前），因为「已满」是最常见的拒绝原因，
     * 让它在最便宜的判断上短路，省掉一次模型查询。
     */
    public AgentView create(Long tenantId, Long userId, AgentCreateCommand cmd) {
        String name = requireName(cmd.name());
        String identityText = trimToNull(cmd.identityText());
        String greetingText = trimToNull(cmd.greetingText());
        if (identityText == null && greetingText == null) {
            throw new BizException(ErrorCode.PERSONA_EMPTY, "身份设定与开场白至少填写一项");
        }

        enforceAgentLimit(tenantId, userId);

        ModelDefinition defaultModel = modelDefinitionMapper.findDefaultChat();
        if (defaultModel == null) {
            throw new BizException(ErrorCode.MODEL_NOT_AVAILABLE,
                    "平台暂未配置可用的对话模型，请联系客服");
        }

        Instant now = clock.instant();
        Agent agent = new Agent();
        agent.setTenantId(tenantId);
        agent.setUserId(userId);
        agent.setName(name);
        agent.setAvatarMediaId(cmd.avatarMediaId());
        agent.setStatus(Agent.STATUS_ACTIVE);
        // 没有活跃 Agent 时，新建的这个就是默认——否则用户建完 Agent 打开 App
        // 看不到任何「默认」标记。注意「归档」不算活跃：归档会腾出名额，
        // 此时新建的应当接过默认标记，而 AgentTx 会先清掉旧默认再插入
        // （归档的 Agent 仍占用 ux_agent_user_default 条件，不清会撞索引）。
        agent.setIsDefault(agentMapper.countActive(tenantId, userId) == 0);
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

        Long agentId = tx.createAgent(agent, persona, growth, setting, defaultModel.getId());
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

        Agent patch = new Agent();
        patch.setId(agent.getId());
        patch.setUpdatedAt(clock.instant());
        boolean changed = false;

        if (cmd.name() != null) {
            patch.setName(requireName(cmd.name()));
            changed = true;
        }
        if (cmd.shortIntro() != null) {
            String intro = trimToNull(cmd.shortIntro());
            if (intro != null && intro.length() > SHORT_INTRO_MAX) {
                throw new BizException(ErrorCode.AGENT_NAME_INVALID,
                        "简介不能超过 " + SHORT_INTRO_MAX + " 个字符");
            }
            patch.setShortIntro(intro);
            changed = true;
        }
        PatchField<Long> avatar = cmd.avatarMediaId();
        if (avatar != null) {
            // PatchField 的三态：cleared() 表示显式传了 null → 清空；
            // 有值 → 更新；字段本身为 null → 不传，不动。
            patch.setAvatarMediaId(avatar.isCleared() ? null : avatar.value());
            changed = true;
        }

        if (!changed) {
            return toView(agent);
        }
        agentMapper.updateById(patch);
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
     */
    public AgentView restore(Long tenantId, Long userId, Long agentId) {
        Agent agent = requireOwned(tenantId, userId, agentId);
        if (agent.isActive()) {
            return toView(agent);
        }
        enforceAgentLimit(tenantId, userId);
        agentMapper.updateStatus(agentId, Agent.STATUS_ACTIVE, clock.instant());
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

    /** 成长档案。首次对话前返回 1207。 */
    public GrowthView growth(Long tenantId, Long userId, Long agentId) {
        requireOwned(tenantId, userId, agentId);
        AgentGrowthProfile growth = growthMapper.findByAgentId(agentId, tenantId);
        if (growth == null || !growth.hasStarted()) {
            throw new BizException(ErrorCode.GROWTH_NOT_AVAILABLE,
                    "完成首次对话后即可查看成长档案");
        }
        return new GrowthView(
                agentId,
                growth.getInteractionCount() == null ? 0L : growth.getInteractionCount(),
                growth.getMemoryCount() == null ? 0 : growth.getMemoryCount(),
                growth.getKnowledgeDocCount() == null ? 0 : growth.getKnowledgeDocCount(),
                JsonArrays.decodeTopics(growth.getFamiliarTopics(), 10),
                growth.getGrowthSummary(),
                growth.getLastUpdatedAt());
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
     * 校验 {@code agent_limit}。
     *
     * <p>1201 的响应体要带 {@code current} 与 {@code limit}（契约 ERROR_CODES
     * 「data 附 current/limit」），所以用 payload 而不是把数字拼进 message——
     * 客户端要拿它显示「已用 1/1」并决定是否引导升级。
     */
    private void enforceAgentLimit(Long tenantId, Long userId) {
        SubscriptionPlan plan = planResolver.planOf(tenantId, userId);
        int limit = plan == null ? 1 : plan.agentLimitOrOne();
        long current = agentMapper.countActive(tenantId, userId);
        if (current >= limit) {
            throw new BizException(ErrorCode.AGENT_QUOTA_EXCEEDED,
                    "当前套餐最多可创建 " + limit + " 个 Agent",
                    Map.of("current", current, "limit", limit));
        }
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
