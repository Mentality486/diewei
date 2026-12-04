package com.diewei.application.agent;

/**
 * 模型能力视图（对应契约 {@code ModelCapabilityDto}，api_schemas.py:940）。
 *
 * <p>{@code capability} 出口时<b>已小写化</b>：库上 {@code ck_capability_name}
 * 限定的是大写常量（{@code VISION} / {@code TOOL_CALL} / {@code JSON_MODE} …），
 * 而契约示例写的是小写（{@code vision / tool_call / json_mode / stream / audio_in}）。
 * 客户端按契约写死的 {@code caps.includes('vision')} 在收到大写时会永远为 false，
 * 表现为「明明支持视觉却提示不支持」——这种错查起来极其费时，所以在出口统一小写化，
 * 而不是要求每个客户端自己 toLowerCase。
 */
public record ModelCapabilityView(String capability, String level, String remark) {
}
