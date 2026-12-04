package com.diewei.application.agent;

import java.util.List;

/**
 * 切换模型的结果（对应契约 {@code ModelSwitchResponse}，api_schemas.py:990）。
 *
 * <p>{@code effectiveFrom} 固定 {@code "NEXT_MESSAGE"}。为什么不直接省略这个字段：
 * 客户端要在切换后提示用户「下一条消息生效，历史对话不受影响」。把它写成常量
 * 而不是让每个前端自己编文案，是因为「立即生效」与「下一条生效」的区别一旦
 * 说错，用户会以为刚才那条消息被重算过、甚至以为扣了两次费。
 *
 * <p>{@code capabilities} 契约标<b>必填</b>（与 {@code ModelDto} 里的可选不同）：
 * 切换后客户端需要立刻知道「新模型还支不支持图片/工具」，否则要再请求一次
 * {@code GET /models} 才敢发消息。
 */
public record ModelSwitchView(
        String modelCode,
        Integer contextWindow,
        List<ModelCapabilityView> capabilities,
        String effectiveFrom) {

    public static final String EFFECTIVE_NEXT_MESSAGE = "NEXT_MESSAGE";

    public static ModelSwitchView of(String modelCode, Integer contextWindow,
                                     List<ModelCapabilityView> capabilities) {
        return new ModelSwitchView(modelCode, contextWindow, capabilities, EFFECTIVE_NEXT_MESSAGE);
    }
}
