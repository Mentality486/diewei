package com.diewei.application.billing;

import com.diewei.application.chat.JsonSupport;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.port.PaymentGateway;
import com.diewei.common.port.PaymentGatewayException;
import com.diewei.domain.billing.entity.PaymentOrder;
import com.diewei.domain.billing.entity.Subscription;
import com.diewei.domain.billing.entity.SubscriptionPlan;
import com.diewei.domain.billing.mapper.PaymentOrderMapper;
import com.diewei.domain.billing.mapper.SubscriptionMapper;
import com.diewei.domain.billing.mapper.SubscriptionPlanMapper;
import com.diewei.domain.billing.model.PaymentOrderAdminRow;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 支付订单编排：下单、查单、回调处理、订阅激活。
 *
 * <p>核心不变式：
 * <ol>
 *   <li><b>金额只由服务端按套餐价算</b>，绝不信任客户端传入的金额；</li>
 *   <li><b>状态只从 CREATED 迁移</b>，靠 Mapper 的条件更新受影响行数判定幂等；</li>
 *   <li><b>回调金额必须与订单金额一致</b>，否则标记失败并拒绝——宁可少给，不可多给；</li>
 *   <li>激活订阅前先结束旧的 ACTIVE，避免撞 {@code ux_subscription_active}。</li>
 * </ol>
 *
 * <p><b>为什么不在这里发放额度</b>：额度是「按周期发放」语义（月度任务负责），
 * 下单即时发放会让「月中升级」拿到整月额度叠加。本批只把订阅激活/切换做实，
 * 额度发放登记为后续 TODO，不在此静默伪造。
 */
@Slf4j
@Service
public class PaymentOrderService {

    public static final String STATUS_CREATED = PaymentOrder.STATUS_CREATED;
    public static final String STATUS_PAID = PaymentOrder.STATUS_PAID;

    private static final List<String> CYCLES = List.of("MONTHLY", "YEARLY");
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter ORDER_TS =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    /** 订单有效期：15 分钟。超时未支付由运营/定时任务关闭，回调仍以状态机为准。 */
    private static final long ORDER_TTL_MINUTES = 15L;

    private final PaymentOrderMapper orderMapper;
    private final SubscriptionPlanMapper planMapper;
    private final SubscriptionMapper subscriptionMapper;
    private final Map<String, PaymentGateway> gateways;
    private final BillingAudit audit;
    private final Clock clock;
    private final TransactionTemplate independentTx;

    public PaymentOrderService(PaymentOrderMapper orderMapper,
                               SubscriptionPlanMapper planMapper,
                               SubscriptionMapper subscriptionMapper,
                               List<PaymentGateway> gatewayList,
                               BillingAudit audit,
                               Clock clock,
                               PlatformTransactionManager transactionManager) {
        this.orderMapper = orderMapper;
        this.planMapper = planMapper;
        this.subscriptionMapper = subscriptionMapper;
        this.audit = audit;
        this.clock = clock;
        this.independentTx = new TransactionTemplate(transactionManager);
        this.independentTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Map<String, PaymentGateway> map = new LinkedHashMap<>();
        for (PaymentGateway g : gatewayList) {
            map.put(g.channel(), g);
        }
        this.gateways = map;
    }

    // ------------------------------------------------------------------
    // 下单
    // ------------------------------------------------------------------

    /**
     * 创建支付订单。
     *
     * @param idempotencyKey 客户端幂等键（请求头 {@code Idempotency-Key}）
     */
    @Transactional
    public PaymentViews.PaymentOrderView create(Long tenantId, Long userId, String planCode,
                                                String cycle, String channel, String idempotencyKey,
                                                String clientIp) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "缺少 Idempotency-Key 请求头");
        }
        String normalizedCycle = cycle == null ? "" : cycle.trim().toUpperCase(Locale.ROOT);
        if (!CYCLES.contains(normalizedCycle)) {
            throw new BizException(ErrorCode.INVALID_PARAM, "计费周期必须是 MONTHLY 或 YEARLY");
        }
        String normalizedChannel = channel == null ? "" : channel.trim().toUpperCase(Locale.ROOT);

        // 幂等：同一幂等键已存在则直接返回原单（参数不一致则拒绝，避免「换套餐复用键」）
        PaymentOrder existing = orderMapper.findByIdem(tenantId, userId, idempotencyKey);
        if (existing != null) {
            if (!existing.getPlanCode().equals(planCode)
                    || !existing.getBillingCycle().equals(normalizedCycle)
                    || !existing.getChannel().equals(normalizedChannel)) {
                throw new BizException(ErrorCode.INVALID_PARAM,
                        "幂等键已被用于另一笔参数不同的订单，请使用新的 Idempotency-Key");
            }
            return PaymentViews.PaymentOrderView.of(existing);
        }

        SubscriptionPlan plan = planMapper.findByCode(planCode);
        if (plan == null) {
            throw new BizException(ErrorCode.PLAN_NOT_FOUND, "套餐不存在或已下架：" + planCode);
        }
        long amountCents = amountCentsOf(plan, normalizedCycle);

        PaymentGateway gateway = gateways.get(normalizedChannel);
        if (gateway == null || !gateway.available()) {
            throw new BizException(ErrorCode.PAYMENT_CHANNEL_UNAVAILABLE,
                    "支付通道不可用：" + normalizedChannel + "（已配置可用通道："
                            + configuredChannels() + "）");
        }

        Instant now = clock.instant();
        PaymentOrder order = new PaymentOrder();
        order.setTenantId(tenantId);
        order.setUserId(userId);
        order.setOrderNo(newOrderNo(now));
        order.setChannel(normalizedChannel);
        order.setStatus(STATUS_CREATED);
        order.setPlanId(plan.getId());
        order.setPlanCode(plan.getCode());
        order.setBillingCycle(normalizedCycle);
        order.setAmountCents(amountCents);
        order.setCurrency(plan.getCurrency() == null ? "CNY" : plan.getCurrency());
        order.setSubject(plan.getName() + " · " + ("YEARLY".equals(normalizedCycle) ? "年付" : "月付"));
        order.setIdempotencyKey(idempotencyKey);
        order.setExpiresAt(now.plusSeconds(ORDER_TTL_MINUTES * 60));

        PaymentGateway.CreateOrderResult result;
        try {
            result = gateway.createOrder(new PaymentGateway.CreateOrderCommand(
                    order.getOrderNo(), amountCents, order.getCurrency(), order.getSubject(),
                    order.getExpiresAt(), clientIp));
        } catch (PaymentGatewayException e) {
            // 下单失败也要留一条 FAILED 记录（独立事务，避免外层回滚带走）；随后抛 1709
            order.setStatus(PaymentOrder.STATUS_FAILED);
            order.setFailReason(abbreviate(e.reason(), 200));
            recordFailureIndependent(order, now);
            audit.recordIndependent(tenantId, userId, BillingAudit.RESOURCE_SUBSCRIPTION,
                    "payment.create-failed", null, "FAILURE",
                    Map.of("channel", normalizedChannel, "planCode", planCode, "reason", e.reason()));
            throw new BizException(ErrorCode.PAYMENT_CHANNEL_UNAVAILABLE,
                    "下单失败：" + e.reason());
        }

        order.setPayPayload(result.payPayload());
        order.setChannelResponse(result.rawResponse());
        orderMapper.insert(order);
        audit.record(tenantId, userId, BillingAudit.RESOURCE_SUBSCRIPTION,
                "payment.create", null,
                Map.of("orderNo", order.getOrderNo(), "channel", normalizedChannel,
                        "planCode", planCode, "cycle", normalizedCycle, "amountCents", amountCents));
        return PaymentViews.PaymentOrderView.of(order);
    }

    /** 用户订单列表。 */
    public PaymentViews.PaymentOrderList listMine(Long tenantId, Long userId, int limit, int offset) {
        int safeLimit = clamp(limit, 1, 100, 20);
        int safeOffset = Math.max(0, offset);
        List<PaymentViews.PaymentOrderView> items = new ArrayList<>();
        for (PaymentOrder o : orderMapper.listMine(tenantId, userId, safeLimit, safeOffset)) {
            items.add(PaymentViews.PaymentOrderView.of(o));
        }
        return new PaymentViews.PaymentOrderList(items, orderMapper.countMine(tenantId, userId));
    }

    /** 用户查单。 */
    public PaymentViews.PaymentOrderView getMine(Long tenantId, Long userId, String orderNo) {
        PaymentOrder order = orderMapper.findMine(tenantId, userId, orderNo);
        if (order == null) {
            throw new BizException(ErrorCode.PAYMENT_ORDER_NOT_FOUND, "订单不存在：" + orderNo);
        }
        return PaymentViews.PaymentOrderView.of(order);
    }

    // ------------------------------------------------------------------
    // 回调
    // ------------------------------------------------------------------

    /**
     * 处理渠道回调。返回给渠道的应答由 controller 按渠道渲染（微信 JSON / 支付宝纯文本）。
     *
     * <p>整个方法在一个事务里：验签 → 金额核对 → 迁移状态 → 激活订阅。任一步失败抛异常回滚，
     * 但失败审计用独立事务留痕。渠道会因非成功应答而重试，重试时靠状态机幂等。
     *
     * @return true 表示处理成功（渠道应停止重试）
     */
    @Transactional
    public boolean handleNotify(String channel, Map<String, String> headers, String body) {
        String normalized = channel == null ? "" : channel.trim().toUpperCase(Locale.ROOT);
        PaymentGateway gateway = gateways.get(normalized);
        if (gateway == null) {
            log.warn("收到未知支付渠道回调 channel={}", channel);
            return false;
        }
        PaymentGateway.NotifyResult result = gateway.verifyNotify(headers, body);
        if (!result.success()) {
            log.warn("支付回调验签/解析失败 channel={} reason={}", normalized, result.reason());
            return false;
        }
        PaymentOrder order = orderMapper.findByOrderNo(result.orderNo());
        if (order == null) {
            log.error("支付回调订单不存在 channel={} orderNo={}", normalized, result.orderNo());
            return false;
        }
        if (!order.getChannel().equals(normalized)) {
            log.error("支付回调渠道不符 orderNo={} expect={} actual={}",
                    order.getOrderNo(), order.getChannel(), normalized);
            return false;
        }
        if (order.getAmountCents() == null || order.getAmountCents() != result.amountCents()) {
            log.error("支付回调金额不符 orderNo={} expect={} actual={}",
                    order.getOrderNo(), order.getAmountCents(), result.amountCents());
            orderMapper.close(order.getOrderNo(), PaymentOrder.STATUS_FAILED, "AMOUNT_MISMATCH");
            audit.recordIndependent(order.getTenantId(), order.getUserId(),
                    BillingAudit.RESOURCE_SUBSCRIPTION, "payment.amount-mismatch", null, "FAILURE",
                    Map.of("orderNo", order.getOrderNo(),
                            "expect", order.getAmountCents(), "actual", result.amountCents()));
            return false;
        }

        Instant now = clock.instant();
        String rawJson = sanitizeJson(result.rawJson());
        int updated = orderMapper.markPaid(order.getOrderNo(), result.externalTradeNo(), rawJson, now);
        if (updated == 0) {
            // 并发/重复回调：若已是 PAID 视为成功（渠道停止重试），否则（已关闭）拒绝
            PaymentOrder latest = orderMapper.findByOrderNo(order.getOrderNo());
            boolean alreadyPaid = latest != null && PaymentOrder.STATUS_PAID.equals(latest.getStatus());
            log.info("支付回调未迁移状态（幂等）orderNo={} alreadyPaid={}",
                    order.getOrderNo(), alreadyPaid);
            return alreadyPaid;
        }

        activateSubscription(order, now);
        audit.record(order.getTenantId(), order.getUserId(), BillingAudit.RESOURCE_SUBSCRIPTION,
                "payment.paid", null,
                Map.of("orderNo", order.getOrderNo(), "channel", normalized,
                        "planCode", order.getPlanCode(), "cycle", order.getBillingCycle(),
                        "amountCents", order.getAmountCents(),
                        "tradeNo", String.valueOf(result.externalTradeNo())));
        return true;
    }

    // ------------------------------------------------------------------
    // 后台
    // ------------------------------------------------------------------

    public PaymentViews.AdminPaymentOrderList adminList(String channel, String status,
                                                        String orderNo, int limit, int offset) {
        int safeLimit = clamp(limit, 1, 100, 20);
        int safeOffset = Math.max(0, offset);
        List<PaymentOrderAdminRow> rows = orderMapper.adminList(channel, status, orderNo,
                safeLimit, safeOffset);
        List<PaymentViews.AdminPaymentOrderDto> items = new ArrayList<>();
        long total = 0L;
        for (PaymentOrderAdminRow r : rows) {
            items.add(PaymentViews.AdminPaymentOrderDto.of(r));
            if (r.getTotal() != null) {
                total = r.getTotal();
            }
        }
        return new PaymentViews.AdminPaymentOrderList(items, total);
    }

    public PaymentViews.PaymentOrderView adminGet(String orderNo) {
        PaymentOrder order = orderMapper.findByOrderNo(orderNo);
        if (order == null) {
            throw new BizException(ErrorCode.PAYMENT_ORDER_NOT_FOUND, "订单不存在：" + orderNo);
        }
        return PaymentViews.PaymentOrderView.of(order);
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    private void activateSubscription(PaymentOrder order, Instant now) {
        Subscription active = subscriptionMapper.findActive(order.getTenantId(), order.getUserId());
        if (active != null) {
            subscriptionMapper.expire(order.getTenantId(), active.getId());
        }
        Subscription s = new Subscription();
        s.setTenantId(order.getTenantId());
        s.setUserId(order.getUserId());
        s.setPlanId(order.getPlanId());
        s.setPlanCode(order.getPlanCode());
        s.setStatus(Subscription.STATUS_ACTIVE);
        s.setBillingCycle(order.getBillingCycle());
        s.setCurrentPeriodStart(now);
        s.setCurrentPeriodEnd("YEARLY".equals(order.getBillingCycle())
                ? now.plusSeconds(365L * 24 * 3600)
                : now.plusSeconds(30L * 24 * 3600));
        s.setAutoRenew(true);
        s.setPaymentChannel(order.getChannel());
        s.setExternalOrderId(order.getOrderNo());
        subscriptionMapper.insert(s);
    }

    private void recordFailureIndependent(PaymentOrder order, Instant now) {
        try {
            independentTx.executeWithoutResult(status -> {
                order.setCreatedAt(null);
                order.setUpdatedAt(null);
                orderMapper.insert(order);
            });
        } catch (RuntimeException e) {
            log.error("记录支付下单失败单失败 orderNo={}：{}", order.getOrderNo(), e.toString());
        }
    }

    private String configuredChannels() {
        List<String> ok = new ArrayList<>();
        gateways.forEach((k, v) -> {
            if (v.available()) {
                ok.add(k);
            }
        });
        return ok.isEmpty() ? "无" : String.join(",", ok);
    }

    private static long amountCentsOf(SubscriptionPlan plan, String cycle) {
        BigDecimal price = "YEARLY".equals(cycle) ? plan.getPriceYearly() : plan.getPriceMonthly();
        if (price == null || price.signum() <= 0) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "该套餐不支持按" + ("YEARLY".equals(cycle) ? "年" : "月") + "购买：" + plan.getCode());
        }
        return price.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
    }

    private static String newOrderNo(Instant now) {
        StringBuilder sb = new StringBuilder("PO").append(ORDER_TS.format(now));
        for (int i = 0; i < 8; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    private static String sanitizeJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return JsonSupport.toJson(Map.of());
        }
        // 注意：JsonSupport.readTree 对非法 JSON 返回 null（不抛异常），
        // 必须判空，否则支付宝的 form-urlencoded 原文会被当作合法 JSON 落库 → PG jsonb 报错。
        if (JsonSupport.readTree(raw) != null) {
            return raw;
        }
        return JsonSupport.toJson(Map.of("raw", abbreviate(raw, 4000)));
    }

    private static int clamp(int value, int min, int max, int fallback) {
        if (value <= 0) {
            return fallback;
        }
        return Math.min(Math.max(value, min), max);
    }

    private static String abbreviate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() > max ? s.substring(0, max) : s;
    }
}
