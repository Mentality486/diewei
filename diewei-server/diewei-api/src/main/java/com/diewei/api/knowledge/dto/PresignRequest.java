package com.diewei.api.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 申请文档上传预签名（契约 {@code PresignRequest}）。
 *
 * <p><b>为什么允许客户端传 {@code sha256}</b>：它是内容去重的依据。
 * 不传也能传（服务端会在 complete 之后按对象内容算不出原文件哈希——
 * 那时文件已在对象存储里，再读回来算一遍要占内存），所以传了就用来
 * 命中「同空间同内容」的既有文档，省一次解析与向量化。
 * 这也是为什么它的约束是「恰好 64 位」而不是「任意长度」：
 * 校验格式能在入口挡掉误传（有人会把 base64 或者 md5 当 sha256 传）。
 *
 * <p>{@code size} 是客户端<b>声明</b>的大小，用于提前判定 413 与配额。
 * 真实大小以对象存储侧为准（complete 时回源 HEAD），声明的值不参与计费。
 */
public record PresignRequest(
        @NotNull(message = "spaceId 不能为空")
        Long spaceId,

        @NotBlank(message = "fileName 不能为空")
        @Size(max = 255, message = "fileName 最多 255 字")
        String fileName,

        @NotNull(message = "size 不能为空")
        @Positive(message = "size 必须为正数")
        Long size,

        @NotBlank(message = "mime 不能为空")
        @Size(max = 128, message = "mime 最多 128 字")
        String mime,

        @Size(min = 64, max = 64, message = "sha256 必须是 64 位十六进制字符串")
        String sha256) {
}
