package com.diewei.api.media.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 媒体上传完成确认（契约 {@code MediaCompleteRequest}）。
 *
 * <p><b>{@code size} 必填、其余可选</b>：契约原文。{@code size} 必填是因为
 * 服务端要拿它和对象存储 HEAD 的结果对账（不一致以存储侧为准并修正），
 * 这是发现「客户端传了个空文件却报成功」的唯一手段。
 *
 * <p>{@code width}/{@code height} 在图片时由服务端自己从文件头解析
 * （{@code ImageSanitizer}），客户端传了就忽略——它们不是可信数据，
 * 让客户端决定图片尺寸只会让「预览框比例不对」这种 bug 无法定位。
 */
public record MediaCompleteRequest(
        @NotNull(message = "size 不能为空")
        @Positive(message = "size 必须为正数")
        Long size,

        @Size(max = 128, message = "checksum 最多 128 字")
        String checksum,

        Integer width,

        Integer height,

        Integer durationMs) {
}
