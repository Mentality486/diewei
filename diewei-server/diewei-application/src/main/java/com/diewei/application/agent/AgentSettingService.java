package com.diewei.application.agent;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.RequestIdHolder;
import com.diewei.domain.agent.entity.Agent;
import com.diewei.domain.agent.entity.AgentSetting;
import com.diewei.domain.agent.mapper.AgentSettingMapper;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.mapper.AuditLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;

/**
 * Agent 运行参数用例编排（契约 {@code GET/PATCH /agents/{id}/settings}）。
 *
 * <h3>为什么这些参数单独一组接口</h3>
 *
 * <p>{@code agent_setting} 与 {@code agent_persona} 是两回事：人格是「它是谁」，
 * 运行参数是「它这次怎么答」。改人格会生成一个历史版本（可回滚、有审计价值），
 * 改温度只是调旋钮，不产生版本。混在 {@code PUT /persona} 里会让每次调温度都
 * 多一条人格快照，把版本历史冲得没法看。
 *
 * <h3>temperature 的两处来源</h3>
 *
 * <p>库上有两列温度：{@code agent_setting.temperature}（用户长期偏好）和
 * {@code agent_model_config.temperature}（本次模型绑定的覆盖值，可为 NULL）。
 * 契约 {@code ModelSwitchRequest.temperature} 的注释写「NULL 表示沿用
 * agent_setting」。所以真正的生效值是：
 *
 * <pre>
 * effective = agent_model_config.temperature != null
 *           ? agent_model_config.temperature
 *           : agent_setting.temperature
 * </pre>
 *
 * <p>本接口只改后者。用户在这里改温度，若当前模型绑定显式钉了另一个值，
 * 他会看不到效果——这是契约本身的设计（绑定级覆盖优先），不是 bug，
 * 但响应里必须如实返回 {@code agent_setting} 的值，不能假装生效。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentSettingService {

    /** 契约 {@code AgentSettingDto.temperature} 下界。 */
    private static final BigDecimal TEMPERATURE_MIN = BigDecimal.ZERO;

    /** 契约 {@code AgentSettingDto.temperature} 上界，与 {@code ck_agent_setting_temperature} 一致。 */
    private static final BigDecimal TEMPERATURE_MAX = new BigDecimal("2");

    /** 与 {@code ck_agent_setting_max_output_tokens} 一致。 */
    private static final int MAX_OUTPUT_TOKENS_MIN = 64;

    private static final int MAX_OUTPUT_TOKENS_MAX = 32768;

    /** 与 {@code ck_agent_setting_history_limit} 一致。 */
    private static final int HISTORY_LIMIT_MIN = 1;

    private static final int HISTORY_LIMIT_MAX = 200;

    /** 契约 {@code AgentSettingUpdateRequest.extraPrompt} 上限。 */
    private static final int EXTRA_PROMPT_MAX = 2000;

    private final AgentService agentService;

    private final AgentSettingMapper settingMapper;

    private final AuditLogMapper auditLogMapper;

    private final Clock clock;

    /** 读运行参数。创建 Agent 时必写默认行，查不到说明数据被破坏。 */
    public AgentSettingView get(Long tenantId, Long userId, Long agentId) {
        agentService.requireOwned(tenantId, userId, agentId);
        return AgentSettingView.of(requireSetting(tenantId, agentId));
    }

    /**
     * 改运行参数（局部更新）。
     *
     * <p>校验顺序：越权 → 状态（归档不许改）→ 参数 → 写 → 回读。
     *
     * <p><b>为什么归档要拦</b>：契约 1203 的原文是「归档后禁止对话/改人格/换模型」，
     * 改运行参数的用途就是影响下一次对话，归档状态下改它没有任何意义，
     * 放行只会让用户以为生效了。
     *
     * <p><b>为什么先校验再写、而不是靠库上的 CHECK</b>：违反 CHECK 抛
     * {@code DataIntegrityViolationException}，经全局异常处理变成 500，
     * 而契约要求 1001（400）。错误码不一致会让客户端无法把「参数不合法」
     * 和「服务端炸了」区分开。
     */
    @Transactional
    public AgentSettingView update(Long tenantId, Long userId, Long agentId,
                                   AgentSettingCommand cmd) {
        Agent agent = agentService.requireOwned(tenantId, userId, agentId);
        if (agent.isArchived()) {
            throw new BizException(ErrorCode.AGENT_ARCHIVED, "Agent 已归档，请先恢复后再修改设置");
        }

        // 全不传 = 纯读，不产生 UPDATE（也就不产生审计噪音）
        if (cmd.isEmpty()) {
            return AgentSettingView.of(requireSetting(tenantId, agentId));
        }

        BigDecimal temperature = checkTemperature(cmd.temperature());
        Integer maxOutputTokens = checkRange(
                cmd.maxOutputTokens(), MAX_OUTPUT_TOKENS_MIN, MAX_OUTPUT_TOKENS_MAX, "最大输出 token");
        Integer historyLimit = checkRange(
                cmd.historyMessageLimit(), HISTORY_LIMIT_MIN, HISTORY_LIMIT_MAX, "历史消息条数");

        // extraPrompt 三态：不传=不改；传 null=清空；传值=改（trim 后为空也算清空）
        String extraPrompt = null;
        boolean clearExtraPrompt = false;
        if (cmd.extraPrompt() != null) {
            if (cmd.extraPrompt().isCleared()) {
                clearExtraPrompt = true;
            } else {
                String trimmed = trimToNull(cmd.extraPrompt().value());
                if (trimmed == null) {
                    clearExtraPrompt = true;
                } else if (trimmed.length() > EXTRA_PROMPT_MAX) {
                    throw new BizException(ErrorCode.INVALID_PARAM,
                            "附加提示词不能超过 " + EXTRA_PROMPT_MAX + " 个字符");
                } else {
                    extraPrompt = trimmed;
                }
            }
        }

        Instant now = clock.instant();
        int updated = settingMapper.updateSetting(
                tenantId, agentId, temperature, maxOutputTokens, historyLimit,
                cmd.memoryEnabled(), cmd.knowledgeEnabled(), cmd.autoTtsEnabled(),
                extraPrompt, clearExtraPrompt, now);
        if (updated == 0) {
            // requireSetting 已经确认行存在，走到这里只能是并发删除
            throw new BizException(ErrorCode.AGENT_NOT_FOUND, "Agent 不存在或不属于当前账号");
        }

        // 安全红线（AGENTS.md §9.6）点名「配置变更」必须进 audit_log。
        auditLogMapper.insert(audit(tenantId, userId, agentId, cmd));
        log.info("更新 Agent 设置 agentId={} temperature={} maxOutputTokens={} historyLimit={} "
                        + "memory={} knowledge={} tts={} extraPrompt={}",
                agentId, temperature, maxOutputTokens, historyLimit,
                cmd.memoryEnabled(), cmd.knowledgeEnabled(), cmd.autoTtsEnabled(),
                clearExtraPrompt ? "(cleared)" : (extraPrompt == null ? "(unchanged)" : "(set)"));

        return AgentSettingView.of(requireSetting(tenantId, agentId));
    }

    private AgentSetting requireSetting(Long tenantId, Long agentId) {
        AgentSetting setting = settingMapper.findByAgentId(agentId, tenantId);
        if (setting == null) {
            // 建 Agent 时必然写默认行（AgentTx.createAgent），查不到说明数据被手改坏
            throw new BizException(ErrorCode.AGENT_NOT_FOUND,
                    "该 Agent 的运行参数缺失，请联系客服");
        }
        return setting;
    }

    private BigDecimal checkTemperature(BigDecimal value) {
        if (value == null) {
            return null;
        }
        if (value.compareTo(TEMPERATURE_MIN) < 0 || value.compareTo(TEMPERATURE_MAX) > 0) {
            throw new BizException(ErrorCode.INVALID_PARAM, "temperature 必须在 0 到 2 之间");
        }
        return value;
    }

    private Integer checkRange(Integer value, int min, int max, String label) {
        if (value == null) {
            return null;
        }
        if (value < min || value > max) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    label + "必须在 " + min + " 到 " + max + " 之间");
        }
        return value;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 审计只记「改了哪几项」，不记具体值。
     *
     * <p>理由：{@code extraPrompt} 是用户写的自由文本，可能含个人信息；
     * 审计表的读取方是管理端，AGENTS.md §9.3 要求管理员默认读不到用户私人内容。
     * 记字段名足以回答「谁在什么时候动了这个 Agent 的配置」，
     * 具体值在 {@code agent_setting} 里本来就有。
     */
    private AuditLog audit(Long tenantId, Long userId, Long agentId, AgentSettingCommand cmd) {
        StringBuilder changed = new StringBuilder();
        if (cmd.temperature() != null) {
            changed.append("temperature,");
        }
        if (cmd.maxOutputTokens() != null) {
            changed.append("maxOutputTokens,");
        }
        if (cmd.historyMessageLimit() != null) {
            changed.append("historyMessageLimit,");
        }
        if (cmd.memoryEnabled() != null) {
            changed.append("memoryEnabled,");
        }
        if (cmd.knowledgeEnabled() != null) {
            changed.append("knowledgeEnabled,");
        }
        if (cmd.autoTtsEnabled() != null) {
            changed.append("autoTtsEnabled,");
        }
        if (cmd.extraPrompt() != null) {
            changed.append("extraPrompt,");
        }
        if (!changed.isEmpty()) {
            changed.setLength(changed.length() - 1);
        }

        AuditLog entry = new AuditLog();
        entry.setTenantId(tenantId);
        entry.setActorType(AuditLog.ACTOR_USER);
        entry.setActorId(userId);
        entry.setAction("agent.setting.update");
        entry.setResourceType("agent");
        entry.setResourceId(agentId);
        entry.setResult(AuditLog.RESULT_SUCCESS);
        entry.setReason("修改运行设置：" + changed);
        entry.setDetail("{}");
        entry.setRequestId(RequestIdHolder.current());
        return entry;
    }
}
