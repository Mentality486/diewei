package com.diewei.application.billing;

import java.time.Instant;

/**
 * 注销申请视图（契约 {@code AccountDeletionResponse}）。
 *
 * <p><b>{@code status} 用契约值不是库值</b>：库里的冷却期叫 {@code PENDING}，
 * 契约叫 {@code COOLING}。改库不现实（{@code ix_deletion_due} 与
 * {@code ux_deletion_active} 两个部分索引的条件写死了 {@code 'PENDING'}），
 * 所以在出口处翻一次（{@link AccountDeletionMappings#apiStatus(String)}）。
 *
 * <p><b>{@code cancellable}</b> 由服务端算好再下发，不让客户端自己按
 * {@code status} 猜：将来加上「已进入执行队列但还没开始搬数据」这种中间态时，
 * 「能不能撤销」的判定会变得比状态值本身更复杂，前端猜错就会出现
 * 「按钮亮着，点了报 1905」。
 *
 * <p><b>视图里没有邮箱、没有密码、没有原因原文</b>：注销申请是敏感操作，
 * 响应只需够渲染倒计时。原因文本不进响应是因为它可能被用户写成一句
 * 抱怨，回显给任何拿到 token 的人都不合适。
 */
public record AccountDeletionView(
        Long requestId,
        String status,
        Instant executeAt,
        boolean cancellable
) {
}
