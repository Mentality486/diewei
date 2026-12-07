package com.diewei.application.billing;

import com.diewei.domain.billing.entity.SubscriptionPlan;
import com.diewei.domain.billing.mapper.SubscriptionPlanMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 套餐目录（契约 {@code GET /plans}）。
 *
 * <p><b>这是全站唯一不需要登录的业务接口</b>：落地页、App 首次启动的套餐页都要在
 * 没有 token 的情况下拿到价格。因此它返回的字段必须全是公开信息——价格、
 * 额度、能力开关；不含任何「针对这个用户」的东西。
 *
 * <p><b>不返回 {@code ARCHIVED} 档位</b>：{@code listActive()} 只查
 * {@code status='ACTIVE'}。归档档位仍会出现在老订阅的 {@code plan_code} 上，
 * 那是 {@code GET /subscription} 的事（那里按 code 查单条，不看 status）。
 *
 * <p><b>按 {@code sort_order} 排</b>：FREE 在前、PRO 在后是商业意图，
 * 顺序写死在数据里而不是代码里，运营调整档位不需要发版。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlanService {

    private final SubscriptionPlanMapper planMapper;

    /** 契约 {@code GET /plans}。 */
    public PlanView.PlanListView list() {
        List<SubscriptionPlan> plans = planMapper.listActive();
        List<PlanView> items = new ArrayList<>(plans.size());
        for (SubscriptionPlan plan : plans) {
            items.add(toView(plan));
        }
        return new PlanView.PlanListView(items);
    }

    /**
     * 按 code 取套餐视图（供订阅接口复用）。
     *
     * @return 不存在返回 {@code null}，由调用方决定是 1704 还是回落 FREE
     */
    public PlanView findByCode(String code) {
        SubscriptionPlan plan = planMapper.findByCode(code);
        return plan == null ? null : toView(plan);
    }

    /** 实体 → 视图。 */
    public static PlanView toView(SubscriptionPlan plan) {
        return new PlanView(
                plan.getCode(),
                plan.getName(),
                // 契约要 string，库里是 int（排序与区间判断要用 int，不能改列类型）
                plan.getTier() == null ? null : String.valueOf(plan.getTier()),
                // 价格与币种走同样的「缺省即零/CNY」口径：前端拿到 null 会各写一套兜底
                priceOrZero(plan.getPriceMonthly()),
                priceOrZero(plan.getPriceYearly()),
                currencyOrCny(plan.getCurrency()),
                value(plan.getMonthlyTokenQuota()),
                // 三个上限都用实体上的兜底方法：FREE 套餐的 agent_limit 就是 1，
                // 而列可空；返回 0 会让 App 显示「最多 0 个 Agent」把人挡在门外
                plan.storageQuotaBytesOrDefault(),
                plan.knowledgeDocLimitOrDefault(),
                plan.agentLimitOrOne(),
                PlanFeatures.parse(plan.getFeatures())
        );
    }

    private static long value(Long raw) {
        return raw == null ? 0L : raw;
    }

    /** 币种缺省（DDL 有默认值，但实体可能为空）。 */
    static String currencyOrCny(String currency) {
        return currency == null || currency.isBlank() ? "CNY" : currency;
    }

    /** 价格缺省 0（避免前端拿到 null 后自己判空）。 */
    static BigDecimal priceOrZero(BigDecimal price) {
        return price == null ? BigDecimal.ZERO : price;
    }
}
