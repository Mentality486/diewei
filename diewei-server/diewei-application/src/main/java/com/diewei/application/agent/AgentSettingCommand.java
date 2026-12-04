package com.diewei.application.agent;

import com.diewei.common.api.PatchField;

import java.math.BigDecimal;

/**
 * 改 Agent 运行参数的入参（来自 {@code AgentSettingUpdateRequest}，api_schemas.py）。
 *
 * <p><b>为什么温度这些用普通包装类型、只有 {@code extraPrompt} 用
 * {@link PatchField}</b>：
 *
 * <ul>
 *   <li>{@code temperature} / {@code maxOutputTokens} / {@code historyMessageLimit}
 *       是数值，库上 NOT NULL 且有 CHECK 下界，不存在「显式置空」这种操作，
 *       所以 {@code null} 只能表示「不改」。</li>
 *   <li>三个 boolean 同理：库上 NOT NULL DEFAULT，没有 null 语义。</li>
 *   <li>{@code extraPrompt} 是唯一可空的文本列，「清空附加提示词」是真实需求，
 *       必须能区分「不传」与「传 null」。这正是 D-059 的三态语义。</li>
 * </ul>
 *
 * <p><b>为什么不整体替换（PUT）</b>：契约把这个接口定为 PATCH，且 7 个字段
 * 各有独立取值域。整体替换会让「只想关掉记忆」的客户端必须把温度、token 上限
 * 全套回传，任何一项漏传就被重置成默认值——这种隐性数据丢失比「改不掉」危险。
 */
public record AgentSettingCommand(
        BigDecimal temperature,
        Integer maxOutputTokens,
        Integer historyMessageLimit,
        Boolean memoryEnabled,
        Boolean knowledgeEnabled,
        Boolean autoTtsEnabled,
        PatchField<String> extraPrompt) {

    /** 本次请求是否真的包含任何要改的字段。全不传时直接回读，不产生 UPDATE。 */
    public boolean isEmpty() {
        return temperature == null
                && maxOutputTokens == null
                && historyMessageLimit == null
                && memoryEnabled == null
                && knowledgeEnabled == null
                && autoTtsEnabled == null
                && extraPrompt == null;
    }
}
