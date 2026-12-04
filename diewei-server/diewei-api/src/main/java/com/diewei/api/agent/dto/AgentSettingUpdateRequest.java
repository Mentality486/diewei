package com.diewei.api.agent.dto;

import com.diewei.common.api.PatchField;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import java.math.BigDecimal;

/**
 * 改 Agent 运行参数（契约 {@code AgentSettingUpdateRequest}，api_schemas.py）。
 *
 * <p>只传要改的字段，未提交的保持原值。每个字段既是可选，也各有独立取值域。
 *
 * <p>{@code extraPrompt} 用 {@link PatchField} 承载三态（D-059）：
 * 不传=不改、传 {@code null}=清空、传值=覆盖。
 *
 * <p><b>为什么校验注解和服务层各拦一次</b>：注解让 90% 的越界请求在进入
 * 服务层前就以 1001 被挡下（错误信息里带字段名），服务层再拦一次是因为
 * 契约的取值域来自库上 CHECK，两处必须一致；只靠注解的话，将来改 CHECK
 * 忘了改注解就会出现「注解放行、库上拒绝」→ 500。宁可重复。
 */
public record AgentSettingUpdateRequest(
        @DecimalMin(value = "0", message = "temperature 不能小于 0")
        @DecimalMax(value = "2", message = "temperature 不能大于 2")
        BigDecimal temperature,

        @Min(value = 64, message = "最大输出 token 不能小于 64")
        @Max(value = 32768, message = "最大输出 token 不能大于 32768")
        Integer maxOutputTokens,

        @Min(value = 1, message = "历史消息条数不能小于 1")
        @Max(value = 200, message = "历史消息条数不能大于 200")
        Integer historyMessageLimit,

        Boolean memoryEnabled,

        Boolean knowledgeEnabled,

        Boolean autoTtsEnabled,

        // 不加 @Size：PatchField 不是 CharSequence，Bean Validation 会对它抛
        // UnexpectedTypeException。长度由 AgentSettingService 校验（同样返回 1001）。
        PatchField<String> extraPrompt) {
}
