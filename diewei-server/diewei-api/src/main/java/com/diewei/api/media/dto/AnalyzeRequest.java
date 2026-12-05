package com.diewei.api.media.dto;

import jakarta.validation.constraints.Size;

/**
 * 图片分析请求（契约 {@code AnalyzeRequest}）。
 *
 * <p><b>为什么 {@code analysisType} 不在 body 里</b>：契约把它放在 query
 * （{@code POST /media/{id}/analyze?analysisType=OCR}），body 只有
 * {@code prompt} 与 {@code modelCode}。这是刻意的——类型决定「这次要做什么」，
 * 属于资源定位的一部分；放进 body 会让日志与监控看不出这次请求是分析还是 OCR。
 */
public record AnalyzeRequest(
        @Size(max = 500, message = "prompt 最多 500 字")
        String prompt,

        @Size(max = 128, message = "modelCode 最多 128 字")
        String modelCode) {
}
