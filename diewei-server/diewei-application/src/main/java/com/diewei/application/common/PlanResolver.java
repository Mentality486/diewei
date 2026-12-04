package com.diewei.application.common;

import com.diewei.domain.billing.entity.Subscription;
import com.diewei.domain.billing.entity.SubscriptionPlan;
import com.diewei.domain.billing.mapper.SubscriptionMapper;
import com.diewei.domain.billing.mapper.SubscriptionPlanMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 套餐查询：从「当前生效订阅」或「FREE 兜底」得到套餐行。
 *
 * <p>单独抽出来是因为它有两个读者（{@code /me} 的额度摘要、建 Agent 时的
 * {@code agent_limit} 判定），而「有订阅用订阅、没订阅算 FREE」这条规则
 * 一旦两处各写一遍，迟早出现「首页显示 PRO 但只能建 1 个 Agent」。
 */
@Component
@RequiredArgsConstructor
public class PlanResolver {

    /** 没有订阅时的兜底套餐。种子里 5 档中只有 FREE 是默认（V6:232）。 */
    public static final String DEFAULT_PLAN_CODE = "FREE";

    private final SubscriptionMapper subscriptionMapper;

    private final SubscriptionPlanMapper planMapper;

    /** 用户当前套餐 code。 */
    public String planCodeOf(Long tenantId, Long userId) {
        Subscription active = subscriptionMapper.findActive(tenantId, userId);
        return active != null && active.getPlanCode() != null
                ? active.getPlanCode()
                : DEFAULT_PLAN_CODE;
    }

    /**
     * 用户当前套餐行。
     *
     * <p>查不到（套餐被改成 ARCHIVED、或 code 对不上）时回落 FREE 再查一次；
     * 连 FREE 都查不到说明种子数据缺失，此时返回 null，由调用方按最保守的
     * 默认值处理——这里不抛异常，因为「套餐表没数据」不该让查询接口 500。
     */
    public SubscriptionPlan planOf(Long tenantId, Long userId) {
        SubscriptionPlan plan = planMapper.findByCode(planCodeOf(tenantId, userId));
        if (plan == null) {
            plan = planMapper.findByCode(DEFAULT_PLAN_CODE);
        }
        return plan;
    }
}
