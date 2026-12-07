package com.diewei.application.billing;

import com.diewei.domain.billing.entity.QuotaTransaction;

/**
 * 计费域的库值 ↔ 契约值映射。
 *
 * <p>与第 7 批的 {@code KnowledgeMappings}/{@code MediaMappings} 同一取舍（D-099）：
 * 库里的枚举是「历史事实」，契约里的是「对外承诺」，两者必然漂移；漂移点集中在
 * 一个类里，改的时候一眼能看全，不会散落在 Service 的 if 里。
 *
 * <p><b>未知值原样透传</b>（D-090）：映射表查不到就返回原值，绝不抛异常，也不
 * 回落成某个「安全」值。理由是新库值先出现、契约后补是常态，透传只是让前端
 * 少认识一个枚举值；回落成 {@code SETTLE} 之类会让流水页把「管理员调整」
 * 显示成「结算」，那是把钱说错了。
 */
public final class BillingMappings {

    /** 人工调整在契约里的名字（库里叫 {@code ADJUST}）。 */
    public static final String API_TX_ADMIN_ADJUST = "ADMIN_ADJUST";

    /** 人工调整时给前端看的替代文案。 */
    private static final String MASKED_REMARK = "运营调整";

    private BillingMappings() {
    }

    /**
     * 流水类型：库值 → 契约值。
     *
     * <p>唯一需要改的是 {@code ADJUST → ADMIN_ADJUST}——契约把「管理员手动改额度」
     * 显式命名，免得和「系统按套餐发放」混为一谈。{@code CONSUME} 契约里没有对应
     * 枚举（当前库内也是 0 行），按 D-090 原样透传。
     */
    public static String apiTxType(String dbTxType) {
        if (QuotaTransaction.TX_ADJUST.equals(dbTxType)) {
            return API_TX_ADMIN_ADJUST;
        }
        return dbTxType;
    }

    /**
     * 备注脱敏：契约要求「不返回管理员备注原文」。
     *
     * <p><b>判断依据是 {@code operator_id} 而不是文案内容</b>：系统写入的备注
     * （「注册赠送（credit_rule: cr:signup）」「对账补齐……」）是给用户看的解释，
     * 抹掉反而让流水变成一串没有来由的数字；{@code operator_id} 非空说明这行是
     * 运营手写的，里面的工单号、内部账号名不该出现在用户端。
     *
     * <p>为什么不让前端自己判断：前端看得到 {@code operator_id} 就等于泄露了
     * 「这行的操作者是谁」，脱敏必须在服务端做完。
     */
    public static String apiRemark(QuotaTransaction transaction) {
        if (transaction == null) {
            return null;
        }
        if (transaction.getOperatorId() != null) {
            return MASKED_REMARK;
        }
        String remark = transaction.getRemark();
        if (remark == null || remark.isBlank()) {
            return null;
        }
        return remark.length() > 200 ? remark.substring(0, 200) : remark;
    }
}
