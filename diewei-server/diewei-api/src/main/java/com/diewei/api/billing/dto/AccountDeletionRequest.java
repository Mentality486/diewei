package com.diewei.api.billing.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 提交账号注销申请（契约 {@code AccountDeletionRequest}）。
 *
 * <p><b>为什么必须重新输入密码</b>（契约 {@code auth.password} 限流档）：
 * 注销不可逆，而 Token 可能是几个月前签发、躺在另一台设备上的。要求密码等于
 * 一次「真人此刻在场」的证明。密码错返 {@code 1907}。
 *
 * <p><b>{@code reason} 只是留档</b>：写进 {@code data_deletion_request.reason}，
 * 用户在 {@code GET} 时看不到原文（响应里不含 reason），运营侧也确实没人会看。
 * 留这个字段的真实用途是「用户主动说了什么」在合规问询时能拿出来。
 */
public record AccountDeletionRequest(
        @NotBlank(message = "password 不能为空")
        @Size(max = 128, message = "password 最多 128 字")
        String password,

        @Size(max = 200, message = "reason 最多 200 字")
        String reason) {
}
