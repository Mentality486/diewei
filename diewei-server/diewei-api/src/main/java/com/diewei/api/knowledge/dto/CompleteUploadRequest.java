package com.diewei.api.knowledge.dto;

import jakarta.validation.constraints.Size;

/**
 * 上传完成确认（契约 {@code CompleteUploadRequest}）。
 *
 * <p><b>两个字段都可为空，且都只是「声明」</b>：真实大小与内容哈希
 * 由服务端回源 HEAD / 读对象自己算。之所以还留这两个字段：
 * <ul>
 *   <li>{@code etag} —— 客户端能拿到 PUT 响应头时传上来，服务端可以与
 *       自己算出的一致就确认，不一致就记日志（分片上传的 etag 带 {@code -N}
 *       后缀，永远不等于 MD5，所以只做「弱校验 + 记录」不做拒绝）</li>
 *   <li>{@code sha256} —— 客户端本地算的内容哈希，用于和 presign 时声明的
 *       对账。不做拒绝的理由同上：对象存储没义务替我们算 SHA-256。</li>
 * </ul>
 */
public record CompleteUploadRequest(
        @Size(max = 128, message = "etag 最多 128 字")
        String etag,

        @Size(min = 64, max = 64, message = "sha256 必须是 64 位十六进制字符串")
        String sha256) {
}
