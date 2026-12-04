package com.diewei.application.agent;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.agent.entity.Agent;
import com.diewei.domain.agent.entity.AgentPersona;
import com.diewei.domain.agent.entity.AgentPersonaVersion;
import com.diewei.domain.agent.mapper.AgentPersonaMapper;
import com.diewei.domain.agent.mapper.AgentPersonaVersionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 人格用例编排（契约 API_SPEC.md:603-671 的 4 个端点）。
 *
 * <h3>版本语义</h3>
 *
 * <p>库里两张表：{@code agent_persona} 存「当前值」且 {@code version_no} 是当前版本号，
 * {@code agent_persona_version} 存历史快照且只追加。
 *
 * <p><b>每次修改的顺序是「先快照旧值、再更新当前值」</b>。这样
 * {@code agent_persona_version} 里存的是「v1 长什么样、v2 长什么样」，
 * 而不是「v1 变成了什么」——回滚时拿任意一条快照直接写回即可，
 * 不需要重放差异链。代价是版本表里没有「最新版本」的副本，
 * 但这正是 {@code agent_persona} 的作用，不算重复。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PersonaService {

    /** 契约 {@code PersonaUpdateRequest.identityText} 上限 2000。 */
    private static final int IDENTITY_MAX = 2000;

    /** 契约 {@code backgroundStory} 上限 4000。 */
    private static final int BACKGROUND_MAX = 4000;

    /** 契约 {@code speakingStyle} 上限 1000。 */
    private static final int SPEAKING_MAX = 1000;

    /** 契约 {@code greetingText} 上限 500。 */
    private static final int GREETING_MAX = 500;

    /** 契约 {@code personalityTraits} 最多 8 项。 */
    private static final int TRAITS_MAX = 8;

    /** 契约 {@code behaviorRules} 最多 20 条。 */
    private static final int RULES_MAX = 20;

    /** 分页默认 20、上限 100（契约 :639）。 */
    private static final int PAGE_DEFAULT = 20;

    private static final int PAGE_MAX = 100;

    private final AgentService agentService;

    private final AgentPersonaMapper personaMapper;

    private final AgentPersonaVersionMapper versionMapper;

    private final AgentTx tx;

    private final Clock clock;

    /** 读当前人格。 */
    public PersonaView get(Long tenantId, Long userId, Long agentId) {
        agentService.requireOwned(tenantId, userId, agentId);
        AgentPersona persona = personaMapper.findByAgentId(agentId, tenantId);
        if (persona == null) {
            // 建 Agent 时必然写人格，查不到说明数据被破坏（比如被手删）。
            throw new BizException(ErrorCode.PERSONA_EMPTY, "该 Agent 的人格数据缺失");
        }
        return toView(persona);
    }

    /**
     * 改人格。
     *
     * <p>校验顺序：越权 → 状态（归档不许改）→ 参数 → 乐观锁 → 写。
     * 「归档不许改」来自契约 1203 的原文（归档后禁止对话/改人格/换模型）。
     *
     * <p><b>{@code null} 字段按「保持原值」处理</b>，详见 {@link PersonaUpdateCommand}。
     * 但有一个例外：契约允许把 {@code identityText} 显式置空吗？不允许——
     * 库上 CHECK 要求非空白，且 1206 的定义是「身份与开场白都为空」。
     * 所以 {@code identityText} 传空串会被当作「不合规」而不是「清空」。
     */
    public PersonaView update(Long tenantId, Long userId, Long agentId, PersonaUpdateCommand cmd) {
        Agent agent = agentService.requireOwned(tenantId, userId, agentId);
        if (agent.isArchived()) {
            throw new BizException(ErrorCode.AGENT_ARCHIVED,
                    "Agent 已归档，请先恢复后再修改人格");
        }
        AgentPersona current = personaMapper.findByAgentId(agentId, tenantId);
        if (current == null) {
            throw new BizException(ErrorCode.PERSONA_EMPTY, "该 Agent 的人格数据缺失");
        }

        // ---- 合并：传了就用新值，没传沿用旧值 ----
        String identityText = cmd.identityText() != null
                ? requireNotBlank(cmd.identityText(), IDENTITY_MAX, "身份设定")
                : current.getIdentityText();

        List<String> traits = cmd.personalityTraits() != null
                ? checkTraits(cmd.personalityTraits())
                : JsonArrays.decode(current.getPersonalityTraits());

        String backgroundStory = cmd.backgroundStory() != null
                ? checkLength(trimToNull(cmd.backgroundStory()), BACKGROUND_MAX, "背景故事")
                : current.getBackgroundStory();

        String speakingStyle = cmd.speakingStyle() != null
                ? checkLength(trimToNull(cmd.speakingStyle()), SPEAKING_MAX, "说话风格")
                : current.getSpeakingStyle();

        List<String> rules = cmd.behaviorRules() != null
                ? checkRules(cmd.behaviorRules())
                : JsonArrays.decode(current.getBehaviorRules());

        String greetingText = cmd.greetingText() != null
                ? checkLength(trimToNull(cmd.greetingText()), GREETING_MAX, "开场白")
                : current.getGreetingText();

        // 合并后仍为空 → 1206。只可能在原本 identityText 为空且本次显式传空时发生，
        // 但既然 CHECK 与契约都要求非空，就在这里统一拦一次。
        if ((identityText == null || identityText.isBlank())
                && (greetingText == null || greetingText.isBlank())) {
            throw new BizException(ErrorCode.PERSONA_EMPTY, "身份设定与开场白至少填写一项");
        }

        // ---- 乐观锁：客户端传了 versionNo 就必须匹配 ----
        if (cmd.versionNo() != null && !cmd.versionNo().equals(current.getVersionNo())) {
            throw new BizException(ErrorCode.PERSONA_VERSION_CONFLICT,
                    "人格已被修改，请刷新后重试",
                    java.util.Map.of(
                            "expected", cmd.versionNo(),
                            "actual", current.getVersionNo()));
        }

        Instant now = clock.instant();
        boolean ok = tx.updatePersona(
                tenantId, agentId, current,
                identityText,
                JsonArrays.encode(traits),
                backgroundStory,
                speakingStyle,
                JsonArrays.encode(rules),
                greetingText,
                true,   // 用户手工编辑过，此后系统不再自动覆盖
                AgentPersonaVersion.CHANGE_USER_EDIT,
                userId,
                now);
        if (!ok) {
            // 走到这里说明两个请求同时通过了上面的版本校验，但只有一个能更新成功。
            throw new BizException(ErrorCode.PERSONA_VERSION_CONFLICT, "人格已被修改，请刷新后重试");
        }
        log.info("更新人格 agentId={} version={}->{} userId={}",
                agentId, current.getVersionNo(), current.getVersionNo() + 1, userId);
        return toView(personaMapper.findByAgentId(agentId, tenantId));
    }

    /**
     * 版本列表（游标分页，倒序）。
     *
     * <p>{@code limit} 超上限时截断到 100 而不是报错：契约标了上限，但为一个
     * 分页参数报 400 会让客户端在「把 limit 设成 200」这种无害操作上失败。
     * 截断是契约宽容的做法，也符合「上限是保护服务端而非惩罚客户端」的意图。
     */
    public PersonaVersionListView listVersions(Long tenantId, Long userId, Long agentId,
                                               Integer cursor, Integer limit) {
        agentService.requireOwned(tenantId, userId, agentId);
        int size = limit == null || limit <= 0 ? PAGE_DEFAULT : Math.min(limit, PAGE_MAX);

        // 多取一条用于判断 hasMore，避免再查一次 count。
        List<AgentPersonaVersion> rows = versionMapper.pageVersions(tenantId, agentId, cursor, size + 1);
        boolean hasMore = rows.size() > size;
        List<AgentPersonaVersion> page = hasMore ? new ArrayList<>(rows.subList(0, size)) : rows;

        List<PersonaVersionView> items = new ArrayList<>(page.size());
        for (AgentPersonaVersion row : page) {
            items.add(new PersonaVersionView(
                    row.getVersionNo(),
                    AgentPersonaVersion.toContractChangeType(row.getChangeType()),
                    row.getChangedBy(),
                    row.getCreatedAt(),
                    row.getSnapshot()));
        }
        Integer nextCursor = hasMore && !page.isEmpty()
                ? page.get(page.size() - 1).getVersionNo()
                : null;
        return new PersonaVersionListView(items, nextCursor, hasMore);
    }

    /**
     * 回滚到指定版本。
     *
     * <p><b>回滚不是「恢复旧版本号」而是「把旧内容当新内容再存一版」</b>：
     * 目标版本 v2 的内容会成为 v6（当前是 v5），历史 v5 仍在。
     * 这样回滚本身也可被回滚——如果直接把当前版本号改回 2，
     * 那 v3/v4/v5 的内容就永久丢失了。
     *
     * <p>契约明确标「不幂等」：连续两次回滚到 v2 会产生 v6 和 v7，
     * 内容相同但版本号不同。这是设计意图，不是缺陷。
     */
    public PersonaView rollback(Long tenantId, Long userId, Long agentId, Integer versionNo) {
        Agent agent = agentService.requireOwned(tenantId, userId, agentId);
        if (agent.isArchived()) {
            throw new BizException(ErrorCode.AGENT_ARCHIVED,
                    "Agent 已归档，请先恢复后再回滚人格");
        }
        AgentPersona current = personaMapper.findByAgentId(agentId, tenantId);
        if (current == null) {
            throw new BizException(ErrorCode.PERSONA_EMPTY, "该 Agent 的人格数据缺失");
        }
        if (versionNo == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "versionNo 必填");
        }
        AgentPersonaVersion target = versionMapper.findVersion(tenantId, agentId, versionNo);
        if (target == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "目标人格版本不存在");
        }
        JsonArrays.Snapshot snapshot = JsonArrays.Snapshot.parse(target.getSnapshot());
        if (snapshot == null) {
            // 快照坏了就回滚不了，且不能猜——猜出来的「身份」会污染 System Prompt。
            throw new BizException(ErrorCode.INVALID_PARAM, "目标版本快照已损坏，无法回滚");
        }

        // 快照里缺失的字段（老版本没有 behaviorRules）保持库里现值，而不是清空。
        String identityText = snapshot.identityText() != null
                ? snapshot.identityText() : current.getIdentityText();
        List<String> traits = snapshot.personalityTraits() != null
                ? snapshot.personalityTraits() : JsonArrays.decode(current.getPersonalityTraits());
        String backgroundStory = snapshot.backgroundStory() != null
                ? snapshot.backgroundStory() : current.getBackgroundStory();
        String speakingStyle = snapshot.speakingStyle() != null
                ? snapshot.speakingStyle() : current.getSpeakingStyle();
        List<String> rules = snapshot.behaviorRules() != null
                ? snapshot.behaviorRules() : JsonArrays.decode(current.getBehaviorRules());
        String greetingText = snapshot.greetingText() != null
                ? snapshot.greetingText() : current.getGreetingText();

        if ((identityText == null || identityText.isBlank())
                && (greetingText == null || greetingText.isBlank())) {
            throw new BizException(ErrorCode.PERSONA_EMPTY,
                    "目标版本的身份设定与开场白均为空，无法回滚为有效人格");
        }

        Instant now = clock.instant();
        boolean ok = tx.updatePersona(
                tenantId, agentId, current,
                identityText,
                JsonArrays.encode(traits),
                backgroundStory,
                speakingStyle,
                JsonArrays.encode(rules),
                greetingText,
                Boolean.TRUE.equals(current.getIsUserEdited()),
                AgentPersonaVersion.CHANGE_ROLLBACK,
                userId,
                now);
        if (!ok) {
            throw new BizException(ErrorCode.PERSONA_VERSION_CONFLICT,
                    "人格已被其他请求修改，请刷新后重试");
        }
        log.info("回滚人格 agentId={} to=v{} from=v{} userId={}",
                agentId, versionNo, current.getVersionNo(), userId);
        return toView(personaMapper.findByAgentId(agentId, tenantId));
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    private PersonaView toView(AgentPersona persona) {
        return new PersonaView(
                persona.getAgentId(),
                persona.getVersionNo() == null ? 1 : persona.getVersionNo(),
                persona.getIdentityText(),
                JsonArrays.decode(persona.getPersonalityTraits()),
                persona.getBackgroundStory(),
                persona.getSpeakingStyle(),
                JsonArrays.decode(persona.getBehaviorRules()),
                persona.getGreetingText(),
                Boolean.TRUE.equals(persona.getIsUserEdited()),
                persona.getUpdatedAt());
    }

    /** 身份设定既有上限也要求非空白（库上 CHECK 会拒绝空白）。 */
    private String requireNotBlank(String raw, int max, String field) {
        String v = trimToNull(raw);
        if (v == null) {
            throw new BizException(ErrorCode.PERSONA_EMPTY, field + "不能为空");
        }
        if (v.length() > max) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    field + "不能超过 " + max + " 个字符");
        }
        return v;
    }

    private String checkLength(String value, int max, String field) {
        if (value != null && value.length() > max) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    field + "不能超过 " + max + " 个字符");
        }
        return value;
    }

    /** 特质：最多 8 项、每项非空白、去重（重复的特质对 Prompt 没有额外价值）。 */
    private List<String> checkTraits(List<String> raw) {
        List<String> out = new ArrayList<>();
        for (String t : raw) {
            String v = trimToNull(t);
            if (v != null && !out.contains(v)) {
                out.add(v);
            }
        }
        if (out.size() > TRAITS_MAX) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "人格特质最多 " + TRAITS_MAX + " 项");
        }
        return out;
    }

    /**
     * 行为规则：最多 20 条。
     *
     * <p>与特质不同，规则<b>不去重</b>：两条措辞相同但顺序不同的规则在 Prompt 里
     * 可能有不同强调效果，擅自去重会改变用户的表达意图。
     */
    private List<String> checkRules(List<String> raw) {
        List<String> out = new ArrayList<>();
        for (String r : raw) {
            String v = trimToNull(r);
            if (v != null) {
                out.add(v);
            }
        }
        if (out.size() > RULES_MAX) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "行为规则最多 " + RULES_MAX + " 条");
        }
        return out;
    }

    private String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.strip();
        return t.isEmpty() ? null : t;
    }
}
