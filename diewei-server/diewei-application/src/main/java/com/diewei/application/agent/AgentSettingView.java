package com.diewei.application.agent;

import com.diewei.domain.agent.entity.AgentSetting;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Agent 运行参数的出口视图（契约 {@code AgentSettingDto}）。
 *
 * <p>字段顺序与 {@code api_schemas.py} 里的 {@code AgentSettingDto} 逐字一致。
 * 契约是唯一事实源，改动必须两边同步并跑 {@code gen_openapi.py --check}。
 *
 * <p><b>为什么把这些值暴露出去</b>：它们直接决定回复的观感（随机性、长度、
 * 是否记得你）。用户改完要能立刻看到「现在是什么」，否则只能靠猜。
 * 这不是内部实现细节。
 */
public record AgentSettingView(
        Long agentId,
        BigDecimal temperature,
        Integer maxOutputTokens,
        Integer historyMessageLimit,
        Boolean memoryEnabled,
        Boolean knowledgeEnabled,
        Boolean autoTtsEnabled,
        String extraPrompt,
        Instant updatedAt) {

    /**
     * 从实体转视图。
     *
     * <p>取值兜底：库里三列 NOT NULL，理论上不会是 null；但若历史数据被人为
     * 改坏，这里返回默认值而不是把 null 抛给客户端——前端拿 null 去算
     * 「温度 0.7 的滑块在哪个位置」会直接崩。
     */
    public static AgentSettingView of(AgentSetting setting) {
        return new AgentSettingView(
                setting.getAgentId(),
                setting.getTemperature() != null
                        ? setting.getTemperature() : AgentSetting.DEFAULT_TEMPERATURE,
                setting.getMaxOutputTokens() != null
                        ? setting.getMaxOutputTokens() : AgentSetting.DEFAULT_MAX_OUTPUT_TOKENS,
                setting.getHistoryMessageLimit() != null
                        ? setting.getHistoryMessageLimit() : AgentSetting.DEFAULT_HISTORY_MESSAGE_LIMIT,
                Boolean.TRUE.equals(setting.getMemoryEnabled()),
                Boolean.TRUE.equals(setting.getKnowledgeEnabled()),
                Boolean.TRUE.equals(setting.getAutoTtsEnabled()),
                setting.getExtraPrompt(),
                setting.getUpdatedAt());
    }
}
