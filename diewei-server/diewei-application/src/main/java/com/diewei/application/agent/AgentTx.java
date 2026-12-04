package com.diewei.application.agent;

import com.diewei.domain.agent.entity.Agent;
import com.diewei.domain.agent.entity.AgentGrowthProfile;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.domain.agent.entity.AgentPersona;
import com.diewei.domain.agent.entity.AgentPersonaVersion;
import com.diewei.domain.agent.entity.AgentSetting;
import com.diewei.domain.agent.mapper.AgentGrowthProfileMapper;
import com.diewei.domain.agent.mapper.AgentMapper;
import com.diewei.domain.agent.mapper.AgentModelConfigMapper;
import com.diewei.domain.agent.mapper.AgentPersonaMapper;
import com.diewei.domain.agent.mapper.AgentPersonaVersionMapper;
import com.diewei.domain.agent.mapper.AgentSettingMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

/**
 * Agent 域的事务边界。
 *
 * <p><b>为什么单独一个类</b>：{@code @Transactional} 靠 Spring 代理生效，
 * 同一个类内部的自调用不经过代理，注解等于没写。{@code AgentService} 需要
 * 「先做业务判断、再开一个事务写六张表」，而判断过程要读库——把写操作集中到
 * 这个 Bean，才能让事务边界清清楚楚地落在方法上。
 *
 * <p><b>为什么创建要一个事务写六张表</b>：agent / agent_persona /
 * agent_persona_version / agent_growth_profile / agent_setting /
 * agent_model_config 任一缺失都会让 Agent 处于「半成品」状态：没有 persona
 * 的 Agent 一发起对话就 NPE，没有 growth_profile 的 Agent 查成长档案会 500。
 * 这类状态一旦落库，只能靠人工修数据，所以要么全成要么全不成。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentTx {

    private final AgentMapper agentMapper;

    private final AgentPersonaMapper personaMapper;

    private final AgentPersonaVersionMapper personaVersionMapper;

    private final AgentGrowthProfileMapper growthMapper;

    private final AgentSettingMapper settingMapper;

    private final AgentModelConfigMapper modelConfigMapper;

    private final com.diewei.domain.system.mapper.AuditLogMapper auditLogMapper;

    private final Clock clock;

    /**
     * 创建一个完整的 Agent（六张表同事务）。
     *
     * <p>{@code modelId} 由调用方保证非空——契约把 {@code 1604 MODEL_NOT_AVAILABLE}
     * 列为建 Agent 的错误码，说明「模型不可用时不该建出半成品 Agent」。
     * 这里仍保留 null 分支作为防御：真到了这一步说明服务层的前置校验被绕过，
     * 记 warn 让 Agent 能建起来（比抛一个没人预期的异常好），但正常情况下永不触发。
     */
    @Transactional
    public Long createAgent(Agent agent,
                            AgentPersona persona,
                            AgentGrowthProfile growth,
                            AgentSetting setting,
                            Long modelId) {
        Long tenantId = agent.getTenantId();
        Long userId = agent.getUserId();

        // 新 Agent 要当默认时，先把旧的默认标记清掉。
        //
        // ux_agent_user_default 的条件是 `WHERE is_default AND deleted_at IS NULL`——
        // **归档的 Agent 仍然满足这个条件**（归档只改 status，不写 deleted_at）。
        // 所以「上一个默认 Agent 被归档 → 建新的 → 新的是默认」会直接撞唯一索引，
        // 首轮冒烟就是这么炸的（duplicate key value violates unique constraint
        // "ux_agent_user_default"）。清旧再设新，两步在同一事务里。
        if (Boolean.TRUE.equals(agent.getIsDefault())) {
            agentMapper.clearDefault(tenantId, userId, clock.instant());
        }

        agentMapper.insert(agent);
        Long agentId = agent.getId();
        if (agentId == null) {
            throw new IllegalStateException("Agent 创建后未回填 id：检查 mybatis-plus 的 id-type 配置");
        }

        persona.setAgentId(agentId);
        persona.setTenantId(tenantId);
        personaMapper.insert(persona);
        if (persona.getId() == null) {
            throw new IllegalStateException("人格创建后未回填 id");
        }

        AgentPersonaVersion v1 = new AgentPersonaVersion();
        v1.setTenantId(tenantId);
        v1.setAgentId(agentId);
        v1.setVersionNo(persona.getVersionNo());
        v1.setSnapshot(JsonArrays.personaSnapshot(
                persona.getIdentityText(),
                JsonArrays.decode(persona.getPersonalityTraits()),
                persona.getBackgroundStory(),
                persona.getSpeakingStyle(),
                JsonArrays.decode(persona.getBehaviorRules()),
                persona.getGreetingText(),
                Boolean.TRUE.equals(persona.getIsUserEdited())));
        v1.setChangeType(AgentPersonaVersion.CHANGE_CREATE);
        v1.setChangedBy(agent.getUserId());
        personaVersionMapper.insert(v1);

        growth.setAgentId(agentId);
        growth.setTenantId(tenantId);
        growthMapper.insert(growth);

        setting.setAgentId(agentId);
        setting.setTenantId(tenantId);
        settingMapper.insert(setting);

        if (modelId != null) {
            AgentModelConfig config = new AgentModelConfig();
            config.setTenantId(tenantId);
            config.setAgentId(agentId);
            config.setPurpose(AgentModelConfig.PURPOSE_CHAT);
            config.setModelId(modelId);
            config.setCredentialMode(AgentModelConfig.CREDENTIAL_PLATFORM);
            modelConfigMapper.insert(config);
        } else {
            log.warn("没有可用的默认 CHAT 模型，Agent {} 未创建模型配置行", agentId);
        }
        return agentId;
    }

    /**
     * 改人格：写入一版<b>新内容</b>的快照，再更新当前人格指针。
     *
     * <p><b>为什么快照存的是新值而不是旧值</b>：版本表的语义是「vN 长什么样」，
     * 而不是「vN 被谁改成了什么」。创建时已经写了 v1，如果把「旧值」再按 v1 存一次，
     * 会直接撞 {@code ux_persona_version_no}——这正是首轮冒烟暴露的缺陷
     * （{@code duplicate key value violates unique constraint "ux_persona_version_no"}）。
     * 存新值则天然满足「每个版本号一条、内容即该版本」，回滚时取任意一条直接写回。
     *
     * <p>顺序仍是「先插快照、再更新当前值」，但两者都在同一事务里，
     * 任一步失败都会整体回滚——不会出现「已记版本但没人用」的孤儿行。
     *
     * <p>返回 false 表示 {@code expectedVersion} 已过期（别人先改了），
     * 由调用方抛 1204；此时快照插入也会随事务回滚。
     */
    @Transactional
    public boolean updatePersona(Long tenantId,
                                 Long agentId,
                                 AgentPersona current,
                                 String identityText,
                                 String personalityTraits,
                                 String backgroundStory,
                                 String speakingStyle,
                                 String behaviorRules,
                                 String greetingText,
                                 boolean isUserEdited,
                                 String changeType,
                                 Long changedBy,
                                 Instant now) {
        int nextVersion = current.getVersionNo() + 1;

        AgentPersonaVersion snapshot = new AgentPersonaVersion();
        snapshot.setTenantId(tenantId);
        snapshot.setAgentId(agentId);
        snapshot.setVersionNo(nextVersion);
        snapshot.setSnapshot(JsonArrays.personaSnapshot(
                identityText,
                JsonArrays.decode(personalityTraits),
                backgroundStory,
                speakingStyle,
                JsonArrays.decode(behaviorRules),
                greetingText,
                isUserEdited));
        snapshot.setChangeType(changeType);
        snapshot.setChangedBy(changedBy);
        personaVersionMapper.insert(snapshot);

        int updated = personaMapper.updateCurrent(
                agentId, tenantId, current.getVersionNo(),
                identityText, personalityTraits, backgroundStory,
                speakingStyle, behaviorRules, greetingText, isUserEdited, now);
        return updated > 0;
    }

    /** 软删 Agent，并把尚存的辅助行一起标记。 */
    @Transactional
    public void softDeleteAgent(Long agentId, Instant now) {
        agentMapper.softDelete(agentId, now);
    }

    /** 设新默认：先清旧再设新，两步必须在同一事务里，否则中途失败会导致「没有默认」。 */
    @Transactional
    public void setDefault(Long tenantId, Long userId, Long agentId, Instant now) {
        agentMapper.clearDefault(tenantId, userId, now);
        Agent patch = new Agent();
        patch.setId(agentId);
        patch.setIsDefault(true);
        patch.setUpdatedAt(now);
        agentMapper.updateById(patch);
    }

    /**
     * 写入一条用途的模型绑定（{@code (agentId, purpose)} 上做 upsert）。
     *
     * <p><b>为什么单独一个事务方法而不是直接调 mapper</b>：切换模型这件事在
     * 后续批次里还要连带做「作废该用途的缓存/降级标记」，那些动作必须与绑定写入
     * 同生同死。现在只有一条 SQL，但把边界先放在这里，第 5 批加动作时不用回头改调用方。
     *
     * <p><b>返回值不用来判断「是否真的变更」</b>：PG 的 {@code ON CONFLICT DO UPDATE}
     * 无论值变没变都会返回 1。判断幂等要以读到的最终状态为准，不是行数。
     */
    @Transactional
    public void upsertModelConfig(Long tenantId,
                                  Long agentId,
                                  String purpose,
                                  Long modelId,
                                  String credentialMode,
                                  Long userApiKeyId,
                                  java.math.BigDecimal temperature,
                                  com.diewei.domain.system.entity.AuditLog audit) {
        Long id = modelConfigMapper.upsertSwitch(
                tenantId, agentId, purpose, modelId, credentialMode, userApiKeyId, temperature);
        if (id == null) {
            // RETURNING id 一定返回值；为 null 说明驱动没把 RETURNING 结果映射回来，
            // 那时后续任何「按 id 更新这条配置」的代码都会静默不生效，宁可当场炸。
            throw new IllegalStateException("模型绑定写入后未返回 id：agentId=" + agentId
                    + " purpose=" + purpose);
        }
        if (audit != null) {
            auditLogMapper.insert(audit);
        }
    }
}
