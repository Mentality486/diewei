package com.diewei.application.admin.billing;

import com.diewei.application.billing.SubscriptionService;
import com.diewei.application.billing.SubscriptionView;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.OffsetPage;
import com.diewei.common.api.PageQuery;
import com.diewei.domain.billing.entity.Subscription;
import com.diewei.domain.billing.mapper.SubscriptionMapper;
import com.diewei.domain.billing.model.SubscriptionAdminRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 后台「订阅」查询服务（第 9 批）：全量订阅列表、即将到期订阅。
 *
 * <p><b>为什么复用 {@link SubscriptionService#toView}</b>：{@code entitlements} 的
 * 口径（套餐 features + 三个限额字段的兜底值）只应该有一份。运营在后台看到的
 * 权益和用户在自己 App 里看到的权益如果各算各的，客服照着后台页面回答用户
 * 问题时就会说错——这是「同一事实两处实现」的典型代价。
 *
 * <p><b>本类只读</b>：后台改订阅（改套餐、延期、退款）会真实改变计费状态，
 * 需要幂等键与支付对账，契约里也没有对应端点，因此不做。列表里的
 * {@code planName} 取 SQL 的 {@code LEFT JOIN subscription_plan}（不带
 * {@code status} 过滤），这样已归档套餐的历史订阅仍然显示得出套餐名；
 * 而 {@code SubscriptionService.toView} 内部按 {@code status='ACTIVE'} 查套餐，
 * 归档档位会落到「用 code 当名字」的兜底分支，故此处用行上的名字覆盖它。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminSubscriptionAdminService {

    /** 契约 {@code GET /admin/subscriptions} 的 status 枚举（不是库全集）。 */
    private static final List<String> API_STATUSES =
            List.of(Subscription.STATUS_ACTIVE, Subscription.STATUS_PAST_DUE,
                    Subscription.STATUS_CANCELLED, Subscription.STATUS_EXPIRED);

    /** 默认「未来 7 天内到期」（契约原文的默认值）。 */
    private static final int DEFAULT_EXPIRING_DAYS = 7;

    /**
     * 允许的最大窗口。定一年是因为到期提醒再远也没有运营意义，
     * 而 {@code current_period_end} 没有索引，窗口越大越接近全表扫描。
     */
    private static final int MAX_EXPIRING_DAYS = 366;

    private final SubscriptionMapper subscriptionMapper;
    private final SubscriptionService subscriptionService;
    private final Clock clock;

    // =========================================================================
    // 列表
    // =========================================================================

    /**
     * 订阅列表（契约 {@code GET /admin/subscriptions}）。
     *
     * <p>契约描述是「按套餐/状态/到期时间筛选」，但只有 {@code planCode} 与
     * {@code status} 两个查询参数，到期时间筛选由 {@code /expiring} 承担。
     */
    public OffsetPage<AdminBillingViews.AdminSubscriptionView> list(
            String planCode, String status, PageQuery page) {
        String plan = AdminBillingViews.trimToNull(planCode);
        // status 是可选过滤项：空值必须放过，不能走 requireEnum（它对 null 直接 1001）
        String dbStatus = status == null || status.isBlank()
                ? null
                : AdminBillingViews.requireEnum(status, "status", API_STATUSES);

        long total = subscriptionMapper.countPage(plan, dbStatus);
        if (total <= 0) {
            return OffsetPage.empty(page.page(), page.size());
        }
        List<SubscriptionAdminRow> rows = subscriptionMapper.listPage(plan, dbStatus, page.size(), page.offset());
        List<AdminBillingViews.AdminSubscriptionView> items = new ArrayList<>(rows.size());
        for (SubscriptionAdminRow row : rows) {
            items.add(toView(row));
        }
        return OffsetPage.of(items, total, page.page(), page.size());
    }

    // =========================================================================
    // 即将到期
    // =========================================================================

    /**
     * 未来 N 天内到期的 ACTIVE 订阅（契约 {@code GET /admin/subscriptions/expiring}）。
     *
     * <p><b>口径以库为准</b>：契约描述写的是「到期且 autoRenew=false」，但已落地的
     * {@code SubscriptionMapper.listExpiring} 只按 {@code status='ACTIVE'} 与
     * {@code current_period_end} 区间过滤，没有 {@code auto_renew} 条件。
     * 这里不自行追加过滤——运营要的是「这周谁要过期了」的完整名单，
     * 自动续费的也要看（扣款失败就会掉成 EXPIRED）。若后续要区分，
     * 应在 Mapper 里加条件而不是在内存里筛掉一半行导致 total 与列表不一致。
     *
     * <p>{@code days} 缺省 7；非正数或超过一年抛 1001，而不是把非法值当成默认值
     * 静默放过（运营会以为筛的是自己填的天数）。
     */
    public OffsetPage<AdminBillingViews.AdminSubscriptionView> listExpiring(Integer days, PageQuery page) {
        int window = days == null ? DEFAULT_EXPIRING_DAYS : days;
        if (window <= 0) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "days 必须为正整数，实际：" + window, Map.of("field", "days"));
        }
        if (window > MAX_EXPIRING_DAYS) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "days 不得超过 " + MAX_EXPIRING_DAYS + "，实际：" + window, Map.of("field", "days"));
        }

        Instant from = clock.instant();
        Instant to = from.plus(window, ChronoUnit.DAYS);

        long total = subscriptionMapper.countExpiring(from, to);
        if (total <= 0) {
            return OffsetPage.empty(page.page(), page.size());
        }
        List<SubscriptionAdminRow> rows = subscriptionMapper.listExpiring(from, to, page.size(), page.offset());
        List<AdminBillingViews.AdminSubscriptionView> items = new ArrayList<>(rows.size());
        for (SubscriptionAdminRow row : rows) {
            items.add(toView(row));
        }
        log.info("后台查询即将到期订阅 days={} from={} to={} total={}", window, from, to, total);
        return OffsetPage.of(items, total, page.page(), page.size());
    }

    // =========================================================================
    // 行 → 视图
    // =========================================================================

    /**
     * 行对象转视图。
     *
     * <p>把行拼成一个 {@link Subscription} 再交给
     * {@link SubscriptionService#toView}，是为了让 {@code entitlements} 只存在一份算法。
     * 拼装只填 {@code toView} 真正会读的字段（id/planCode/status/billingCycle/周期/autoRenew/cancelledAt）。
     *
     * <p><b>明知这里是 N+1</b>：{@code toView} 内部每行再查一次套餐（取 features 算权益）。
     * 代价可接受——一页最多 {@code PageQuery.MAX_SIZE}=100 行，每次是
     * {@code ux_subscription_plan_code} 上的点查；而换成一次批量取套餐再自己拼
     * {@code entitlements}，就等于把那段算法复制第二份，回到本类注释开头反对的状态。
     * 若日后列表要一次拉几千行，应先在 {@code SubscriptionService} 上加批量入口，
     * 而不是在这里另写一份权益计算。
     */
    private AdminBillingViews.AdminSubscriptionView toView(SubscriptionAdminRow row) {
        Subscription synthetic = new Subscription();
        synthetic.setId(row.getId());
        synthetic.setPlanCode(row.getPlanCode());
        synthetic.setStatus(row.getStatus());
        synthetic.setBillingCycle(row.getBillingCycle());
        synthetic.setCurrentPeriodStart(row.getCurrentPeriodStart());
        synthetic.setCurrentPeriodEnd(row.getCurrentPeriodEnd());
        synthetic.setAutoRenew(row.getAutoRenew());
        synthetic.setCancelledAt(row.getCancelledAt());

        SubscriptionView base = subscriptionService.toView(synthetic);
        // 行上的 planName 来自 LEFT JOIN（不过滤套餐状态），套餐被归档时 toView 会退化成
        // 「用 code 当名字」，这里用行上的真名覆盖，保证历史订阅仍显示得出套餐
        String planName = row.getPlanName() == null
                ? (base == null ? row.getPlanCode() : base.planName())
                : row.getPlanName();

        return new AdminBillingViews.AdminSubscriptionView(
                row.getId(),
                row.getTenantId(),
                row.getUserId(),
                row.getPlanCode(),
                planName,
                row.getStatus(),
                row.getBillingCycle(),
                row.getCurrentPeriodStart(),
                row.getCurrentPeriodEnd(),
                Boolean.TRUE.equals(row.getAutoRenew()),
                row.getCancelledAt(),
                base == null ? Map.of() : base.entitlements());
    }
}
