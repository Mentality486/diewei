package com.diewei.application.billing;

import java.time.Instant;

/**
 * 数据导出申请视图（契约 {@code ExportRequestView}）。
 *
 * <p><b>{@code status} 是面向用户的三态语义，不是 {@code async_job.status} 的镜像</b>：
 * 库里的 {@code PENDING/RUNNING} 对外都是「生成中（PROCESSING）」，
 * {@code SUCCEEDED} 拆成 {@code READY}（产物还在）与 {@code EXPIRED}（已过期），
 * {@code FAILED/DEAD_LETTER/CANCELLED} 统一为 {@code FAILED}。前端只需按这三态渲染。
 *
 * <p><b>{@code downloadUrl} 只在 READY 且未过期时下发，且是每次现签的 10 分钟预签名链接</b>：
 * 不落库、缓存一个长期链接（会变成一堆失效地址，且把存储域名写进数据）。
 * {@code expiresAt} 是产物保留到期时间（生成后 7 天），不是下载链接有效期。
 *
 * <p><b>视图里没有对象键、没有桶名</b>：用户只需要一个能点的链接，暴露存储布局没有意义。
 */
public record ExportRequestView(
        Long requestId,
        String status,
        Instant requestedAt,
        Instant expiresAt,
        Long sizeBytes,
        String downloadUrl
) {
}
