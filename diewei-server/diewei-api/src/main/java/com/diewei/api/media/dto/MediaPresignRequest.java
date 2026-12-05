package com.diewei.api.media.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 申请媒体上传预签名（契约 {@code MediaPresignRequest}）。
 *
 * <p><b>{@code durationMs} 只在音频时必填</b>：契约原文。为什么服务端
 * 不能自己算——音频时长要么下载整个文件再解析容器（25MB，一次请求占满
 * 线程与堆），要么引入 ffprobe 依赖。让客户端上报是唯一现实的做法，
 * 代价是「用户可能谎报时长」；所以服务端仍会在 complete 时用对象大小
 * 与 mime 做一次粗校验（例如 120 秒的 m4a 不可能只有 3KB），
 * 但不会以时长做准入的唯一依据。
 *
 * <p><b>{@code type} 用契约三值</b>（{@code IMAGE/AUDIO/FILE}），
 * 库里有 {@code VIDEO} 但本批不产出——契约没有这个值，
 * 出口时会被映射成 {@code FILE}（D-099）。
 */
public record MediaPresignRequest(
        @NotBlank(message = "type 不能为空")
        String type,

        @NotBlank(message = "mime 不能为空")
        @Size(max = 128, message = "mime 最多 128 字")
        String mime,

        @NotNull(message = "size 不能为空")
        @Positive(message = "size 必须为正数")
        Long size,

        Integer durationMs) {
}
