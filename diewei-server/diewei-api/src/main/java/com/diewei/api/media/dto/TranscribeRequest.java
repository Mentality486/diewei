package com.diewei.api.media.dto;

import jakarta.validation.constraints.Size;

/**
 * 发起音频转写（契约 {@code TranscribeRequest}）。
 *
 * <p><b>两个字段都可空</b>：契约原文。{@code language} 空表示让识别器
 * 自动判断（中英混说时自动判断通常更准，显式指定反而会强行按单语种解码）；
 * {@code modelCode} 空表示用 Agent 的 ASR 绑定，再空则用平台默认 ASR 模型。
 *
 * <p>{@code language} 的取值用 ISO-639-1 两字母（{@code zh}/{@code en}/…），
 * 但这里不做白名单校验：不同识别器的语言集合不同，写死一份必然过时，
 * 交给识别器报错并透传比在入口拒绝更有用。
 */
public record TranscribeRequest(
        @Size(max = 16, message = "language 最多 16 字")
        String language,

        @Size(max = 128, message = "modelCode 最多 128 字")
        String modelCode) {
}
