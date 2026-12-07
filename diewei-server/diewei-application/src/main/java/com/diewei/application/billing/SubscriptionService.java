package com.diewei.application.billing;

import com.diewei.application.common.PlanResolver;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.port.ExpiringStore;
import com.diewei.domain.billing.entity.Subscription;
import com.diewei.domain.billing.entity.SubscriptionPlan;
import com.diewei.domain.billing.mapper.SubscriptionMapper;
import com.diewei.domain.billing.mapper.SubscriptionPlanMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 订阅（契约 {@code GET /subscription}、{@code POST /subscription/change}、
 * {@code POST /subscription/cancel}）。
 *
 * <p><b>支付通道未接入（TBD-04）这件事必须体现在行为上，不能体现在注释里。</b>
 * 契约对 {@code /subscription/change} 的原话是「支付未接入前该接口只记录意向
 * （V1 由后台人工处理）」。本实现据此分成两条真实可执行的分支：
 *
 * <ol>
 *   <li><b>换到 FREE</b>：不需要收钱，所以真的生效——但按「降级在周期末生效」的
 *       契约语义，不是立刻降，而是把 {@code auto_renew} 置 false 并记
 *       {@code cancel_reason=DOWNGRADE_TO_FREE}，周期结束时订阅行自然变成
 *       {@code EXPIRED}，{@link PlanResolver} 的 FREE 兜底接管。</li>
 *   <li><b>换到任一付费档</b>：需要收钱而收钱通道不存在。这里<b>不伪造成功</b>
 *       （AGENTS §5 第 2 条：不用假数据冒充真实数据），而是抛
 *       {@code 1706} 并在 detail 里说清「暂不支持自助变更，请联系客服」。
 *       同时仍写一条审计（{@code result=FAILURE}），运营能据此主动跟进——
 *       这就是「记录意向」的可落地形式：意向进了审计，而不是进了订阅表。</li>
 * </ol>
 *
 * <p><b>为什么不用一个「意向表」存待处理变更</b>：新建一张只有写没有读的表，
 * 与第 6 批 {@code async_job} 之前的「写了没人看」是同一种病。审计里已经有
 * 操作者、时间、目标套餐，运营按 {@code action='subscription.change'} 过滤即可。
 *
 * <p><b>幂等</b>：{@code Idempotency-Key} 必填（契约原文），1 小时内同键同参
 * 返回同结果，同键不同参返回 {@code 1012}。键值存 Redis 而不是库：
 * 它只需要活 1 小时，落库会给主库加一堆只在 60 分钟内有人读的行。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SubscriptionService {

    /** 幂等键存活时间（契约「Redis 1h」）。 */
    public static final Duration IDEMPOTENCY_TTL = Duration.ofHours(1);

    /** 幂等键前缀。 */
    static final String IDEMPOTENCY_PREFIX = "subscription:change:";

    /** 取消原因：用户主动关续费。 */
    static final String REASON_AUTO_RENEW_OFF = "USER_CANCEL_AUTO_RENEW";

    /** 取消原因：改为免费档（周期末生效）。 */
    static final String REASON_DOWNGRADE_TO_FREE = "DOWNGRADE_TO_FREE";

    private static final String PLAN_FREE = "FREE";

    private static final java.util.List<String> CYCLES = java.util.List.of("MONTHLY", "YEARLY");

    private final SubscriptionMapper subscriptionMapper;

    private final SubscriptionPlanMapper planMapper;

    private final PlanResolver planResolver;

    private final ExpiringStore expiringStore;

    private final BillingAudit audit;

    private final Clock clock;

    /**
     * 我的订阅（契约 {@code GET /subscription}）。
     *
     * <p><b>没有订阅时返回 null 而不是 1705</b>：契约在这一条的说明里写
     * 「无订阅时 data 为 null」，而 errors 里又列了 1705。取舍是：
     * 「这个用户从来没有订阅」是正常状态（FREE 档就是这样），返回 null 让客户端
     * 渲染免费档；1705 留给「指名查某个不存在的订阅」（本批没有这种接口，
     * 但错误码留着不删）。
     */
    public SubscriptionView subscription(Long tenantId, Long userId) {
        Subscription active = subscriptionMapper.findActive(tenantId, userId);
        if (active == null) {
            return null;
        }
        return toView(active);
    }

    /**
     * 变更订阅（契约 {@code POST /subscription/change}）。
     *
     * @param headerKey    {@code Idempotency-Key} 请求头（优先）
     * @param bodyKey      请求体里的 {@code idempotencyKey}（兜底）
     */
    @Transactional
    public SubscriptionView change(Long tenantId,
                                   Long userId,
                                   String planCode,
                                   String billingCycle,
                                   String headerKey,
                                   String bodyKey) {
        String idempotencyKey = requireIdempotencyKey(headerKey, bodyKey);
        String cycle = requireCycle(billingCycle);
        String targetCode = requirePlanCode(planCode);

        String fingerprint = targetCode + "|" + cycle;
        if (replayed(idempotencyKey, fingerprint)) {
            // 同键同参的重复提交：直接回当前状态，不再写库。
            // 「再执行一次」在这里虽然也不会产生第二笔（降级是幂等的状态位），
            // 但会多写一条审计；而「重复提交不得产生两笔」是契约给这个接口的
            // 唯一幂等要求，返回当前状态是最省事也最不容易出错的做法。
            log.info("订阅变更重复提交，返回当前状态 tenantId={} userId={} key={}",
                    tenantId, userId, idempotencyKey);
            return toView(subscriptionMapper.findActive(tenantId, userId));
        }

        SubscriptionPlan target = planMapper.findByCode(targetCode);
        if (target == null) {
            throw new BizException(ErrorCode.PLAN_NOT_FOUND, "套餐不存在或已下架：" + targetCode);
        }

        Subscription active = subscriptionMapper.findActive(tenantId, userId);
        SubscriptionPlan current = active == null ? null : planMapper.findByCode(active.getPlanCode());

        // 已是目标套餐（同 code 同周期）→ 幂等返回，不再写库
        if (active != null
                && targetCode.equals(active.getPlanCode())
                && cycle.equals(active.getBillingCycle())) {
            remember(idempotencyKey, fingerprint);
            return toView(active);
        }

        boolean targetFree = PLAN_FREE.equalsIgnoreCase(targetCode);
        if (!targetFree && isPaid(target)) {
            // 需要收钱而通道不存在：不伪造成功，抛错并留痕。
            // 必须用独立事务（recordIndependent）：紧接着的 throw 会回滚本方法的事务，
            // 审计若写在同一个事务里会一起消失——「已记录你的意向」就成了谎话。
            audit.recordIndependent(tenantId, userId, BillingAudit.RESOURCE_SUBSCRIPTION,
                    "subscription.change", active == null ? 0L : active.getId(),
                    com.diewei.domain.system.entity.AuditLog.RESULT_FAILURE,
                    detail("PAYMENT_CHANNEL_UNAVAILABLE", targetCode, cycle,
                            active == null ? null : active.getPlanCode()));
            throw new BizException(ErrorCode.SUBSCRIPTION_STATE_INVALID,
                    "支付通道尚未接入，暂不支持自助变更到付费套餐；已记录你的意向，请联系客服开通（目标套餐："
                            + target.getName() + "）");
        }

        // 目标为免费档
        if (active == null) {
            // 本来就没有订阅：FREE 是兜底状态，无需建行
            remember(idempotencyKey, fingerprint);
            return null;
        }

        Instant nowInstant = clock.instant();
        int affected = subscriptionMapper.updateAutoRenew(tenantId, active.getId(), false, nowInstant,
                REASON_DOWNGRADE_TO_FREE);
        Subscription updated = subscriptionMapper.selectById(active.getId());
        audit.record(tenantId, userId, BillingAudit.RESOURCE_SUBSCRIPTION,
                "subscription.change", active.getId(),
                detail("DOWNGRADE_TO_FREE_SCHEDULED", targetCode, cycle, active.getPlanCode()));

        remember(idempotencyKey, fingerprint);
        log.info("订阅变更（周期末降级为 FREE）tenantId={} userId={} from={} to={} 影响行数={}",
                tenantId, userId, active.getPlanCode(), targetCode, affected);
        return toView(updated == null ? active : updated);
    }

    /**
     * 取消自动续费（契约 {@code POST /subscription/cancel}）。
     *
     * <p><b>重复取消返回当前状态而不是报错</b>（契约 idem 原文「重复取消返回当前状态」）：
     * 这是一个幂等语义的开关，用户点两次不该看到错误。
     *
     * <p><b>没有订阅时抛 1705</b>：契约 errors 列了它。与 {@code GET /subscription}
     * 的「返回 null」不矛盾——读接口描述状态，写接口必须指出「你没有可取消的东西」。
     */
    @Transactional
    public SubscriptionView cancel(Long tenantId, Long userId) {
        Subscription active = subscriptionMapper.findActive(tenantId, userId);
        if (active == null) {
            throw new BizException(ErrorCode.SUBSCRIPTION_NOT_FOUND, "当前没有生效中的订阅");
        }
        if (Boolean.FALSE.equals(active.getAutoRenew())) {
            return toView(active);
        }
        subscriptionMapper.updateAutoRenew(tenantId, active.getId(), false, clock.instant(),
                REASON_AUTO_RENEW_OFF);
        Subscription updated = subscriptionMapper.selectById(active.getId());
        audit.record(tenantId, userId, BillingAudit.RESOURCE_SUBSCRIPTION,
                "subscription.cancel", active.getId(),
                detail("AUTO_RENEW_OFF", active.getPlanCode(), active.getBillingCycle(),
                        active.getPlanCode()));
        log.info("取消自动续费 tenantId={} userId={} subscriptionId={}", tenantId, userId, active.getId());
        return toView(updated == null ? active : updated);
    }

    /** 订阅实体 → 视图（含 entitlements）。 */
    public SubscriptionView toView(Subscription subscription) {
        if (subscription == null) {
            return null;
        }
        SubscriptionPlan plan = planMapper.findByCode(subscription.getPlanCode());
        return new SubscriptionView(
                subscription.getId(),
                subscription.getPlanCode(),
                plan == null ? subscription.getPlanCode() : plan.getName(),
                subscription.getStatus(),
                subscription.getBillingCycle(),
                subscription.getCurrentPeriodStart(),
                subscription.getCurrentPeriodEnd(),
                Boolean.TRUE.equals(subscription.getAutoRenew()),
                subscription.getCancelledAt(),
                entitlementsOf(plan)
        );
    }

    /**
     * 生效权益。
     *
     * <p>数据源是套餐 {@code features}（JSONB），不是 {@code entitlement} 表——
     * 后者是「单独授予」（促销、补偿、人工补开）用的，至今 0 行；把主口径建在
     * 一张空表上意味着所有用户都没有权益。等真有促销需求时再让 entitlement
     * 覆盖 features，那时是「叠加」而不是「唯一来源」。
     *
     * <p>套餐行缺失（被删/停用）时给空 Map：宁可让前端显示「无附加权益」，
     * 也不要抛异常把整个订阅接口变成 500。
     */
    private Map<String, Object> entitlementsOf(SubscriptionPlan plan) {
        Map<String, Object> base = new LinkedHashMap<>(PlanFeatures.parse(plan == null ? null : plan.getFeatures()));
        base.put("knowledgeDocLimit", plan == null ? 3 : plan.knowledgeDocLimitOrDefault());
        base.put("agentLimit", plan == null ? 1 : plan.agentLimitOrOne());
        base.put("monthlyTokenQuota", plan == null ? 0L : (plan.getMonthlyTokenQuota() == null ? 0L : plan.getMonthlyTokenQuota()));
        base.put("storageQuotaBytes", plan == null ? 0L : plan.storageQuotaBytesOrDefault());
        return Map.copyOf(base);
    }

    private boolean isPaid(SubscriptionPlan plan) {
        if (plan.getPriceMonthly() == null) {
            return false;
        }
        return plan.getPriceMonthly().signum() > 0;
    }

    /**
     * 幂等键校验。
     *
     * <p>契约原文「Idempotency-Key 必填」。头与体两处都接受是因为 OpenAPI 里
     * 两种写法都合法；头优先，因为头部是网关层可审计的位置。
     */
    private String requireIdempotencyKey(String headerKey, String bodyKey) {
        String key = headerKey != null && !headerKey.isBlank() ? headerKey : bodyKey;
        if (key == null || key.isBlank()) {
            throw new BizException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED,
                    "缺少 Idempotency-Key：变更订阅会真实改变计费状态，重复提交必须能被识别");
        }
        String trimmed = key.trim();
        if (trimmed.length() > 64) {
            throw new BizException(ErrorCode.INVALID_PARAM, "Idempotency-Key 长度不得超过 64");
        }
        return trimmed;
    }

    /**
     * 幂等键比对。
     *
     * @return {@code true} 表示「同键同参已处理过」，调用方应直接返回当前状态；
     *         同键不同参抛 {@code 1012}（这通常意味着客户端复用了键，
     *         若不拦住，后一次的参数会被静默丢弃）
     */
    private boolean replayed(String idempotencyKey, String fingerprint) {
        String existing = expiringStore.get(IDEMPOTENCY_PREFIX + idempotencyKey).orElse(null);
        if (existing == null) {
            return false;
        }
        if (!existing.equals(fingerprint)) {
            throw new BizException(ErrorCode.IDEMPOTENCY_MISMATCH,
                    "该 Idempotency-Key 已用于另一次订阅变更，请为新请求使用新的键");
        }
        return true;
    }

    private void remember(String idempotencyKey, String fingerprint) {
        try {
            expiringStore.set(IDEMPOTENCY_PREFIX + idempotencyKey, fingerprint, IDEMPOTENCY_TTL);
        } catch (RuntimeException e) {
            // 幂等键写不进去时【不能】让主链路失败：库已经改了，报错只会让客户端重试
            log.warn("写订阅幂等键失败 key={}：{}", idempotencyKey, e.toString());
        }
    }

    private static String requirePlanCode(String planCode) {
        if (planCode == null || planCode.isBlank()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "planCode 不能为空");
        }
        return planCode.trim().toUpperCase(Locale.ROOT);
    }

    private static String requireCycle(String billingCycle) {
        if (billingCycle == null || billingCycle.isBlank()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "billingCycle 不能为空，允许：MONTHLY/YEARLY");
        }
        String normalized = billingCycle.trim().toUpperCase(Locale.ROOT);
        if (!CYCLES.contains(normalized)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "billingCycle 取值非法，允许：" + String.join("/", CYCLES));
        }
        return normalized;
    }

    private static Map<String, Object> detail(String intent, String targetCode, String cycle, String fromCode) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("intent", intent);
        detail.put("fromPlan", fromCode);
        detail.put("toPlan", targetCode);
        detail.put("billingCycle", cycle);
        return detail;
    }
}
