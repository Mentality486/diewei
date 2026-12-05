package com.diewei.api.media.dto;

import jakarta.validation.constraints.Size;

/**
 * 朗读请求（契约 {@code SpeechRequest}）。
 *
 * <p><b>两个字段都可空</b>：契约原文。{@code voiceCode} 空则用平台默认音色
 * （{@code SpeechService.DEFAULT_VOICE_CODE}）。这里不取 Agent 人格的音色——
 * {@code agent_persona} 表根本没有 {@code voice_code} 列，契约里「音色由
 * agent_persona 决定」这句话当前无法照做，差异登记在 D-107。
 *
 * <p>靠后端「按人格气质猜音色」不可取的另一个原因是：猜错了用户既看不见
 * 也改不了。显式默认值至少可预期、可写进文档、将来能加一个设置项覆盖它。
 */
public record SpeechRequest(
        @Size(max = 64, message = "voiceCode 最多 64 字")
        String voiceCode,

        @Size(max = 128, message = "modelCode 最多 128 字")
        String modelCode) {
}
