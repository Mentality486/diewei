package com.diewei.application.admin.billing;

import com.diewei.application.billing.BillingMappings;
import com.diewei.application.chat.JsonSupport;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.billing.entity.BillingRule;
import com.diewei.domain.billing.entity.CreditRule;
import com.diewei.domain.billing.entity.SubscriptionPlan;
import com.diewei.domain.user.entity.AppUser;
import com.fasterxml.jackson.core.JsonProcessingException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 后台计费域（额度 / 用量 / 套餐 / 订阅）的出口视图与入参命令（第 9 批）。
 *
 * <p><b>为什么这些 record 放在 {@code application} 而不是 {@code admin} 模块</b>：
 * {@code ArchitectureTest.AR-07} 禁止 {@code com.diewei.admin..} 包下的 record 出现
 * {@code content / text / prompt} 等字段名，而用量视图天然带 {@code promptTokens} 这类
 * 计量字段。视图与命令本就是应用层的返回/入参类型，放这里也符合
 * {@code AdminModelViews} 已有的分工。
 *
 * <p><b>为什么入参不用 Bean Validation 注解</b>：{@code diewei-application} 的 pom 只有
 * {@code spring-tx}，没有 {@code spring-boot-starter-validation}；在这里挂
 * {@code @NotBlank} 会让模块编译不过。校验因此写在 service 里，非法值抛
 * {@link ErrorCode#INVALID_PARAM}，缺原因抛 {@link ErrorCode#REASON_REQUIRED}
 * ——与 {@code AdminUserService}/{@code AdminModelService} 同一做法。
 *
 * <p><b>为什么后台套餐视图比契约 {@code PlanDto} 多两个字段</b>：契约
 * {@code PlanDto} 没有 {@code status} 与 {@code sortOrder}，可后台套餐页的第一件事
 * 就是"哪个套餐还挂着、哪个是归档的"，契约 {@code GET /admin/subscription-plans}
 * 的原文也是「含上下架状态与排序」。这里按契约原文补上这两个只读字段
 * （返回体是 {@code PlanDto} 的超集，不删改任何契约字段），并且
 * {@code ARCHIVED} 原样透传——库里因为 {@code ck_plan_status} 只允许
 * {@code ACTIVE/ARCHIVED}，把归档改写成契约里的 {@code DISABLED} 会让运营在
 * 后台看到的状态与库里的真实值永远对不上，调账时无法解释。
 */
public final class AdminBillingViews {

    private AdminBillingViews() {
    }

    // =====================================================================
    // 额度账户 / 流水 / 规则 / 异常
    // =====================================================================

    /** 契约 {@code AdminQuotaAccountDto}（在 QuotaAccountDto 之上补 accountId/userId，供后台定位账户与所属用户）。 */
    public record AdminQuotaAccountView(Long accountId,
                                        Long userId,
                                        String quotaType,
                                        long totalGranted,
                                        long usedAmount,
                                        long reservedAmount,
                                        long availableAmount,
                                        Instant periodStart,
                                        Instant periodEnd,
                                        Long storageUsedBytes,
                                        Long storageQuotaBytes) {
    }

    /**
     * 契约 {@code QuotaTransactionDto}。
     *
     * <p>{@code remark} 在这里给<b>原文</b>：用户端 {@code GET /quota/transactions}
     * 会把运营备注换成「运营调整」（{@code BillingMappings.apiRemark}），
     * 而后台对账恰恰要看那句备注里的工单号——同一个字段两种口径是有意的，
     * 所以后台不复用用户端的脱敏函数。
     */
    public record AdminQuotaTransactionView(Long id,
                                            String quotaType,
                                            String txType,
                                            long amount,
                                            long balanceAfter,
                                            String refType,
                                            Long refId,
                                            String remark,
                                            Instant createdAt) {
    }

    /**
     * 契约 {@code QuotaRuleDto}：{@code billing_rule} 与 {@code credit_rule} 的统一视图。
     *
     * <p><b>两类规则字段不重叠的部分一律给 {@code null}，不编造</b>：
     * {@code credit_rule} 没有 {@code unit/unit_price/currency/priority} 四列，
     * {@code billing_rule} 没有 {@code trigger_event/amount/max_per_period/period}。
     * 用 0 或空串顶替会让前端把"没有这个概念"显示成"单价 0 元"，那是把钱说错了。
     * 契约把这些字段标成 {@code nullable}，null 正是它们的正确形状。
     */
    public record QuotaRuleView(Long id,
                                String ruleType,
                                String code,
                                String name,
                                String unit,
                                BigDecimal unitPrice,
                                String currency,
                                String triggerEvent,
                                Long amount,
                                Long maxPerPeriod,
                                String period,
                                Integer priority,
                                Instant effectiveFrom,
                                Instant effectiveTo,
                                String status,
                                String remark) {
    }

    /** 契约 {@code QuotaRuleList}。 */
    public record QuotaRuleListView(List<QuotaRuleView> items) {
    }

    /** 契约 {@code QuotaRuleUpsertRequest}。 */
    public record QuotaRuleUpsertRequest(List<QuotaRuleUpsertItem> items, String reason) {
    }

    /** 契约 {@code QuotaRuleUpsertItem}。 */
    public record QuotaRuleUpsertItem(String ruleType,
                                      String code,
                                      String name,
                                      String unit,
                                      BigDecimal unitPrice,
                                      String currency,
                                      String triggerEvent,
                                      Long amount,
                                      Long maxPerPeriod,
                                      String period,
                                      Integer priority,
                                      Instant effectiveFrom,
                                      Instant effectiveTo,
                                      String status,
                                      String remark) {
    }

    /** 契约 {@code QuotaAnomalyDto}。 */
    public record AdminQuotaAnomalyView(Long accountId,
                                        Long userId,
                                        String quotaType,
                                        String anomalyType,
                                        long balance,
                                        Long expected,
                                        Long diff,
                                        Instant detectedAt) {
    }

    // =====================================================================
    // 用量
    // =====================================================================

    /** 契约 {@code UsageAggregateDto}。 */
    public record AdminUsageAggregateView(String key,
                                          LocalDate day,
                                          String modelCode,
                                          Long userId,
                                          long requestCount,
                                          long promptTokens,
                                          long completionTokens,
                                          long totalTokens,
                                          long failureCount,
                                          BigDecimal estimatedCost,
                                          String currency) {
    }

    /**
     * 用量查询区间（按天、左闭右开）。
     *
     * <p>{@code model_usage} 是按 {@code created_at} 月份切分区的表，不带时间范围
     * 就会扫全部十几个分区。因此这里<b>总给出具体区间</b>：不传 {@code from}/{@code to}
     * 时默认最近 30 天，而不是"不限时间"。
     *
     * <p>时区取 {@code Asia/Shanghai}，与用户端 {@code UsageQueryService} 一致：
     * 同一份用量在两个页面按不同的日界切分，会让"今天的成本"永远对不上。
     */
    public record DayRange(LocalDate from, LocalDate to) {

        private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

        public Instant startInstant() {
            return from.atStartOfDay(ZONE).toInstant();
        }

        /** 右开：{@code to} 当天 23:59:59 之后的一瞬间。 */
        public Instant endExclusiveInstant() {
            return to.plusDays(1).atStartOfDay(ZONE).toInstant();
        }
    }

    // =====================================================================
    // 套餐
    // =====================================================================

    /** 契约 {@code PlanDto} + 后台需要的 {@code status}/{@code sortOrder}。 */
    public record AdminPlanView(Long id,
                                String code,
                                String name,
                                String tier,
                                BigDecimal priceMonthly,
                                BigDecimal priceYearly,
                                String currency,
                                long monthlyTokenQuota,
                                long storageQuotaBytes,
                                int knowledgeDocLimit,
                                int agentLimit,
                                Map<String, Object> features,
                                String status,
                                Integer sortOrder) {

        /**
         * 实体 → 视图。
         *
         * <p>{@code tier} 契约是 string、库里是 int：库列是 {@code INTEGER}，
         * 用 {@code String.valueOf} 出口而不是把列改成 varchar——排序与区间判断
         * 需要整数语义，为一个展示字段改列类型会牵动索引与既有查询。
         */
        public static AdminPlanView of(SubscriptionPlan plan) {
            return new AdminPlanView(
                    plan.getId(),
                    plan.getCode(),
                    plan.getName(),
                    plan.getTier() == null ? null : String.valueOf(plan.getTier()),
                    plan.getPriceMonthly() == null ? BigDecimal.ZERO : plan.getPriceMonthly(),
                    plan.getPriceYearly() == null ? BigDecimal.ZERO : plan.getPriceYearly(),
                    plan.getCurrency() == null || plan.getCurrency().isBlank() ? "CNY" : plan.getCurrency(),
                    value(plan.getMonthlyTokenQuota()),
                    plan.storageQuotaBytesOrDefault(),
                    plan.knowledgeDocLimitOrDefault(),
                    plan.agentLimitOrOne(),
                    parseFeatures(plan.getFeatures()),
                    // 库值原样出口（含 ARCHIVED），映射只有一处，见 apiPlanStatus 注释
                    apiPlanStatus(plan.getStatus()),
                    plan.getSortOrder());
        }

        private static long value(Long raw) {
            return raw == null ? 0L : raw;
        }
    }

    /** 契约 {@code PlanList}。 */
    public record PlanListView(List<AdminPlanView> items) {
    }

    /** 契约 {@code PlanUpsertRequest}（除 {@code reason} 外全部可空 = PATCH 语义）。 */
    public record PlanUpsertRequest(String code,
                                    String name,
                                    String tier,
                                    BigDecimal priceMonthly,
                                    BigDecimal priceYearly,
                                    String currency,
                                    Long monthlyTokenQuota,
                                    Long storageQuotaBytes,
                                    Integer knowledgeDocLimit,
                                    Integer agentLimit,
                                    Map<String, Object> features,
                                    String status,
                                    Integer sortOrder,
                                    String reason) {
    }

    // =====================================================================
    // 订阅
    // =====================================================================

    /**
     * 契约 {@code SubscriptionDto} + 后台需要的 {@code tenantId}/{@code userId}。
     *
     * <p>为什么多这两列：契约的 {@code SubscriptionDto} 是<b>面向当前用户</b>的形状，
     * 自己是谁不言自明；后台的订阅列表是一张跨租户的表，少了归属人就是一列
     * 无法处理的到期日。这是超集而非改契约——契约字段一个不少、语义不变。
     *
     * <p>{@code entitlements} 与用户端 {@code GET /subscription} 同源
     * （都走 {@code SubscriptionService.toView}），否则同一个套餐在用户端与后台
     * 会显示两套权益，运营照着后台页面回答用户问题时就会说错。
     */
    public record AdminSubscriptionView(Long id,
                                        Long tenantId,
                                        Long userId,
                                        String planCode,
                                        String planName,
                                        String status,
                                        String billingCycle,
                                        Instant currentPeriodStart,
                                        Instant currentPeriodEnd,
                                        boolean autoRenew,
                                        Instant cancelledAt,
                                        Map<String, Object> entitlements) {
    }

    // =====================================================================
    // 校验与解析工具
    // =====================================================================

    /** {@code credit_rule.trigger_event} 的库侧允许值（{@code ck_credit_rule_event}）。 */
    public static final List<String> CREDIT_TRIGGER_EVENTS =
            List.of("SIGNUP", "INVITE", "FIRST_CHAT", "FEEDBACK", "PURCHASE", "COMPENSATION");

    /** {@code credit_rule.period} 的库侧允许值（{@code ck_credit_rule_period}）。 */
    public static final List<String> CREDIT_PERIODS = List.of("LIFETIME", "DAILY", "MONTHLY", "YEARLY");

    /** {@code billing_rule.unit} 的库侧允许值（{@code ck_billing_rule_unit}）。 */
    public static final List<String> BILLING_UNITS = List.of("TOKEN", "CALL", "MINUTE", "MB_DAY", "MONTH");

    /**
     * 额度类型（{@code ck_quota_type} 三值）。
     *
     * <p>只用于入参校验：列表与筛选都按它收窄，传别的值一律 1001。
     */
    public static final List<String> QUOTA_TYPES = List.of("TOKEN", "STORAGE", "CALL");

    /** 用量聚合维度。 */
    public static final List<String> USAGE_GROUP_BY = List.of("DAY", "MODEL", "USER");

    /** 套餐状态：契约值。 */
    public static final List<String> API_PLAN_STATUS = List.of("ACTIVE", "DISABLED");

    /**
     * 额度规则状态：{@code ck_billing_rule_status} 与 {@code ck_credit_rule_status} 都是这两值。
     *
     * <p>契约的 {@code QuotaRuleDto.status} 枚举也只有 ACTIVE/DISABLED，两侧一致，
     * 不像套餐那样要用 ARCHIVED 中转，所以这里直接写成字面量而不引用实体常量
     * （{@code CreditRule} 只定义了 {@code STATUS_ACTIVE}，没有 DISABLED）。
     */
    public static final List<String> RULE_STATUS = List.of("ACTIVE", "DISABLED");

    /** 默认查询天数（不传 from/to 时）。 */
    public static final int DEFAULT_USAGE_DAYS = 30;

    /** 用量查询最长区间。 */
    public static final int MAX_USAGE_DAYS = 366;

    public static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 必填文本；空则 1001。 */
    public static String requireText(String raw, String field) {
        String v = trimToNull(raw);
        if (v == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, field + " 不能为空");
        }
        return v;
    }

    /**
     * 写操作的必填原因。
     *
     * <p>后台的每一次配置变更都要能回答"谁在什么时候因为什么改的"，
     * 所以原因不是可选的装饰：不足 5 个字直接 2012，而不是记一条
     * {@code reason=null} 的审计糊过去。
     */
    public static String requireReason(String reason) {
        if (reason == null || reason.trim().length() < 5) {
            throw new BizException(ErrorCode.REASON_REQUIRED,
                    "必须填写操作原因（至少 5 个字符），它会进审计日志");
        }
        String trimmed = reason.trim();
        if (trimmed.length() > 500) {
            throw new BizException(ErrorCode.INVALID_PARAM, "操作原因最多 500 字");
        }
        return trimmed;
    }

    /** 枚举式入参校验：不认识的值一律 1001，不猜默认值。 */
    public static String requireEnum(String raw, String field, List<String> allowed) {
        String v = requireText(raw, field).toUpperCase(Locale.ROOT);
        if (!allowed.contains(v)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    field + " 取值不合法：" + raw + "，允许：" + String.join("/", allowed),
                    Map.of("field", field, "allowed", allowed));
        }
        return v;
    }

    /**
     * 契约 {@code tier}（string）→ 库列 {@code tier}（int）。
     *
     * <p>非数字直接 1001：契约把 tier 写成 string 只是为了让前端能放
     * {@code "FREE"}/{@code "PRO"} 这类档位名，但库列是 {@code INTEGER}。
     * 猜一个 0 会让所有新套餐都被当成最低档，那比报错难查得多。
     */
    public static Integer parseTier(String tier) {
        String v = trimToNull(tier);
        if (v == null) {
            return null;
        }
        try {
            return Integer.valueOf(v);
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "tier 必须是数字字符串（库列是整数档位），实际：" + tier,
                    Map.of("field", "tier"));
        }
    }

    /**
     * 契约套餐状态 → 库值。
     *
     * <p><b>契约的 {@code DISABLED} 落到库里的 {@code ARCHIVED}</b>：
     * {@code ck_plan_status CHECK (status IN ('ACTIVE','ARCHIVED'))} 只有这两个值，
     * 硬写 {@code DISABLED} 会被约束打回成 500。语义上两者都是"不再对外售卖"，
     * 归档正是它的库内表达。
     */
    public static String dbPlanStatus(String apiStatus) {
        String v = trimToNull(apiStatus);
        if (v == null) {
            return null;
        }
        String upper = requireEnum(v, "status", API_PLAN_STATUS);
        return "DISABLED".equals(upper) ? "ARCHIVED" : "ACTIVE";
    }

    /** 库状态 → 契约状态；{@code ARCHIVED} 原样透传（见类注释）。 */
    public static String apiPlanStatus(String dbStatus) {
        return dbStatus;
    }

    /** JSON 对象 → JSONB 文本；非法结构抛 1001。 */
    public static String featuresJson(Map<String, Object> features) {
        if (features == null) {
            return null;
        }
        try {
            return JsonSupport.MAPPER.writeValueAsString(features);
        } catch (JsonProcessingException e) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "features 无法序列化为 JSON 对象：" + e.getOriginalMessage());
        }
    }

    /**
     * 套餐 {@code features}（JSONB 列，实体用 String 承载）→ 对象。
     *
     * <p>与 {@code PlanService.toView} 同一套宽松口径：坏的 JSON 返回空 Map 而不是抛，
     * 因为 {@code features} 是展示性信息，坏一条不该让整个后台套餐页 500。
     * 值保留原始类型；嵌套对象与数组退化成 JSON 文本，不丢信息。
     */
    public static Map<String, Object> parseFeatures(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        var root = JsonSupport.readTree(json);
        if (root == null || !root.isObject()) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        root.fields().forEachRemaining(entry -> {
            var node = entry.getValue();
            if (node == null || node.isNull()) {
                values.put(entry.getKey(), null);
            } else if (node.isBoolean()) {
                values.put(entry.getKey(), node.asBoolean());
            } else if (node.isIntegralNumber()) {
                values.put(entry.getKey(), node.asLong());
            } else if (node.isNumber()) {
                values.put(entry.getKey(), node.asDouble());
            } else if (node.isTextual()) {
                values.put(entry.getKey(), node.asText());
            } else {
                values.put(entry.getKey(), node.toString());
            }
        });
        // 不能用 Map.copyOf：它禁止 null 值，而 features 里出现 "x": null 是合法的
        // JSON，一旦有它就抛 NPE，整个后台套餐页 500。用不可变包装保住 null。
        return Collections.unmodifiableMap(values);
    }

    /** 审计行 {@code actor_name}：优先展示名，其次邮箱，都没有才留空。 */
    public static String actorNameOf(AppUser user) {
        if (user == null) {
            return null;
        }
        if (user.getDisplayName() != null && !user.getDisplayName().isBlank()) {
            return user.getDisplayName().trim();
        }
        return trimToNull(user.getEmail());
    }

    /**
     * 解析 {@code yyyy-MM-dd} 日期参数。
     *
     * <p>时区与 {@link DayRange} 一致，固定 {@code Asia/Shanghai}：
     * 这里给的是"自然日"语义，不是"当前时刻"，与 {@code Clock} 无关。
     */
    public static LocalDate parseDate(String raw, String field) {
        String v = trimToNull(raw);
        if (v == null) {
            return null;
        }
        try {
            return LocalDate.parse(v);
        } catch (DateTimeParseException e) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    field + " 须为 yyyy-MM-dd 格式的日期，实际：" + raw, Map.of("field", field));
        }
    }

    /**
     * 解析查询区间：缺省最近 {@value #DEFAULT_USAGE_DAYS} 天，最长
     * {@value #MAX_USAGE_DAYS} 天。
     *
     * <p>必须有上界：{@code model_usage} 每行都要 join 模型目录算成本，
     * 一个 {@code from=2020-01-01} 会把后台一次翻页变成全表扫描。
     */
    public static DayRange resolveRange(String from, String to, LocalDate today) {
        LocalDate toDate = parseDate(to, "to");
        LocalDate fromDate = parseDate(from, "from");
        if (toDate == null) {
            toDate = today;
        }
        if (fromDate == null) {
            fromDate = toDate.minusDays(DEFAULT_USAGE_DAYS - 1L);
        }
        if (fromDate.isAfter(toDate)) {
            throw new BizException(ErrorCode.INVALID_PARAM, "from 不能晚于 to");
        }
        // 区间按「含首含尾」的天数算：from=to 是 1 天。允许到 366 天，
        // 即 from/to 相差最多 365 天。
        if (ChronoUnit.DAYS.between(fromDate, toDate) >= MAX_USAGE_DAYS) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "查询区间过长，最多 " + MAX_USAGE_DAYS + " 天");
        }
        return new DayRange(fromDate, toDate);
    }

    /** 成本统一 6 位小数（与 {@code model_usage} 的 {@code numeric(14,6)} 同精度）。 */
    public static BigDecimal scaleCost(BigDecimal cost) {
        return cost == null
                ? BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP)
                : cost.setScale(6, RoundingMode.HALF_UP);
    }

    /** {@code credit_rule} 视图：缺失的计费列给 null（见 {@link QuotaRuleView} 注释）。 */
    public static QuotaRuleView creditRuleView(CreditRule rule) {
        return new QuotaRuleView(
                rule.getId(),
                "CREDIT",
                rule.getCode(),
                rule.getName(),
                null,
                null,
                null,
                rule.getTriggerEvent(),
                rule.getAmount(),
                rule.getMaxPerPeriod(),
                rule.getPeriod(),
                null,
                rule.getEffectiveFrom(),
                rule.getEffectiveTo(),
                rule.getStatus(),
                rule.getRemark());
    }

    /** {@code billing_rule} 视图：缺失的发放列给 null（见 {@link QuotaRuleView} 注释）。 */
    public static QuotaRuleView billingRuleView(BillingRule rule) {
        return new QuotaRuleView(
                rule.getId(),
                "BILLING",
                rule.getCode(),
                rule.getName(),
                rule.getUnit(),
                rule.getUnitPrice(),
                rule.getCurrency(),
                null,
                null,
                null,
                null,
                rule.getPriority(),
                rule.getEffectiveFrom(),
                rule.getEffectiveTo(),
                rule.getStatus(),
                rule.getRemark());
    }

    /**
     * 契约 {@code txType} → 库 {@code tx_type}。
     *
     * <p>出口的映射写在 {@code BillingMappings.apiTxType}（用户端也在用，不能改），
     * 这里是它的反向：{@code ADMIN_ADJUST} 落库成 {@code ADJUST}，其余同名字段原样。
     * <b>{@code CONSUME} 原样透传</b>——它不在契约枚举里，但库里真实存在这种流水，
     * 运营照着出口看到的值回查时必须能查到，所以入口也认。
     */
    public static String dbTxType(String apiTxType) {
        String v = requireEnum(apiTxType, "txType", API_TX_TYPES_WITH_CONSUME);
        return "ADMIN_ADJUST".equals(v) ? "ADJUST" : v;
    }

    /**
     * 库 {@code tx_type} → 契约 {@code txType}。
     *
     * <p>直接委托 {@code BillingMappings.apiTxType}：同一份映射不能有两处实现，
     * 否则用户端与后台对同一条流水会给出两个名字。{@code CONSUME} 它原样返回。
     */
    public static String apiTxType(String dbTxType) {
        return BillingMappings.apiTxType(dbTxType);
    }

    /**
     * 入口可接受的 {@code txType}：契约七值 + 库里的 {@code CONSUME}。
     *
     * <p>为什么不只用契约七值：这些流水是第 5 批之前的历史数据，
     * 后台对账页要能按 {@code CONSUME} 过滤出那批老流水；拒绝它等于把历史数据
     * 变成"库里有、后台查不到"。
     */
    public static final List<String> API_TX_TYPES_WITH_CONSUME =
            List.of("GRANT", "RESERVE", "SETTLE", "RELEASE", "CONSUME", "REFUND", "EXPIRE", "ADMIN_ADJUST");
}
