package com.diewei.application.billing;

import com.diewei.domain.user.entity.DataDeletionRequest;

/**
 * 注销申请的库值 ↔ 契约值映射。
 *
 * <p>唯一的错位是状态名：库里 {@code PENDING/SCHEDULED/RUNNING/SUCCEEDED/FAILED/CANCELLED}，
 * 契约里 {@code COOLING/RUNNING/SUCCEEDED/FAILED/CANCELLED}。库里把「冷却期」
 * 拆成了 {@code PENDING}（刚提交）与 {@code SCHEDULED}（已排进执行扫描队列）两个值，
 * 对外都是「还在冷静期，可以撤」。
 *
 * <p><b>为什么改契约不改库</b>：{@code ix_deletion_due}（{@code WHERE status IN ('PENDING','SCHEDULED')}）
 * 与 {@code ux_deletion_active}（{@code WHERE status IN ('PENDING','SCHEDULED','RUNNING')}）
 * 两个部分索引的条件写死了这两个字面量。改库值要重建索引 + 回填存量，
 * 而收益只是「名字好听」；改映射只动一处 Java。
 *
 * <p><b>未知值原样透传</b>（D-090）：将来库里多一个 {@code PAUSED} 之类，
 * 前端会看到一个不认识的枚举值——这比错误地显示成 {@code COOLING} 好，
 * 后者会让用户以为还能撤销。
 */
public final class AccountDeletionMappings {

    /** 契约里的冷却期。 */
    public static final String API_STATUS_COOLING = "COOLING";

    private AccountDeletionMappings() {
    }

    /** 状态：库值 → 契约值。 */
    public static String apiStatus(String dbStatus) {
        if (DataDeletionRequest.STATUS_PENDING.equals(dbStatus)
                || DataDeletionRequest.STATUS_SCHEDULED.equals(dbStatus)) {
            return API_STATUS_COOLING;
        }
        return dbStatus;
    }

    /**
     * 是否可撤销。
     *
     * <p>与状态映射分开写，因为两者语义不同：状态是「现在算什么阶段」，
     * 可撤销性是「用户此刻点撤销会不会成功」。{@code RUNNING} 已经在搬数据，
     * 撤销请求会撞 1905；{@code FAILED} 是搬失败了，用户的账号已部分被处理，
     * 撤销没有意义（需要人工介入）。
     */
    public static boolean cancellable(String dbStatus) {
        return DataDeletionRequest.STATUS_PENDING.equals(dbStatus)
                || DataDeletionRequest.STATUS_SCHEDULED.equals(dbStatus);
    }

    /** 组装视图。 */
    public static AccountDeletionView toView(DataDeletionRequest request) {
        return new AccountDeletionView(
                request.getId(),
                apiStatus(request.getStatus()),
                request.getExecuteAt(),
                cancellable(request.getStatus())
        );
    }
}
