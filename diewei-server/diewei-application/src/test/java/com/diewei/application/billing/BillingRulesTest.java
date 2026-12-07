package com.diewei.application.billing;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.billing.entity.QuotaTransaction;
import com.diewei.domain.billing.entity.SubscriptionPlan;
import com.diewei.domain.user.entity.DataDeletionRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 计费域的出口映射与查询规则。
 *
 * <p><b>为什么这些要单独钉</b>：第 8 批的 11 个端点里，真正会被看错的是
 * 「值怎么解释」，而不是「接口通不通」。冒烟脚本能证明接口 200、
 * 字段非空，但证明不了三件事：
 *
 * <ol>
 *   <li><b>库值到契约值的映射</b>——{@code ADJUST→ADMIN_ADJUST}、
 *       {@code PENDING/SCHEDULED→COOLING}。错了不会抛异常，只会让前端拿到
 *       一个 switch 里没有分支的值，画面空白。</li>
 *   <li><b>脱敏边界</b>——运营备注被抹成「运营调整」，系统备注保留原文。
 *       反过来做就是泄露内部工单号，或者让流水变成一串没有来由的数字。</li>
 *   <li><b>区间与失败率的边界语义</b>——半开区间、没有调用时 {@code null}
 *       而不是 0。这些只在月末或首次使用时才暴露。</li>
 * </ol>
 */
class BillingRulesTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 固定时钟：2026-12-07 12:00 上海时间（UTC 04:00）。 */
    private static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-12-07T04:00:00Z"), ZONE);
    }

    // ---------- 流水类型映射 ----------

    @Test
    @DisplayName("库里的 ADJUST 在契约里叫 ADMIN_ADJUST")
    void adjustBecomesAdminAdjust() {
        assertEquals(BillingMappings.API_TX_ADMIN_ADJUST,
                BillingMappings.apiTxType(QuotaTransaction.TX_ADJUST));
    }

    @Test
    @DisplayName("其余流水类型原样透传，不改名也不丢")
    void otherTxTypesPassThrough() {
        assertEquals("GRANT", BillingMappings.apiTxType(QuotaTransaction.TX_GRANT));
        assertEquals("RESERVE", BillingMappings.apiTxType(QuotaTransaction.TX_RESERVE));
        assertEquals("SETTLE", BillingMappings.apiTxType(QuotaTransaction.TX_SETTLE));
        assertEquals("RELEASE", BillingMappings.apiTxType(QuotaTransaction.TX_RELEASE));
        assertEquals("REFUND", BillingMappings.apiTxType(QuotaTransaction.TX_REFUND));
        assertEquals("EXPIRE", BillingMappings.apiTxType(QuotaTransaction.TX_EXPIRE));
    }

    @Test
    @DisplayName("契约里没有的 CONSUME 也原样透传（D-090：不认识比映射错安全）")
    void unknownTxTypeIsNotRemapped() {
        assertEquals(QuotaTransaction.TX_CONSUME,
                BillingMappings.apiTxType(QuotaTransaction.TX_CONSUME));
        assertEquals("FUTURE_VALUE", BillingMappings.apiTxType("FUTURE_VALUE"));
    }

    // ---------- 备注脱敏 ----------

    @Test
    @DisplayName("运营手写的备注（operator_id 非空）被抹成「运营调整」")
    void operatorRemarkIsMasked() {
        QuotaTransaction tx = new QuotaTransaction();
        tx.setOperatorId(1001L);
        tx.setRemark("工单 OPS-2043：补偿 5 万 token，内部账号 peng.li 审批");
        assertEquals("运营调整", BillingMappings.apiRemark(tx));
    }

    @Test
    @DisplayName("系统备注保留原文——它是流水唯一的来由说明")
    void systemRemarkIsKept() {
        QuotaTransaction tx = new QuotaTransaction();
        tx.setRemark("注册赠送（credit_rule: cr:signup）");
        assertEquals("注册赠送（credit_rule: cr:signup）", BillingMappings.apiRemark(tx));
    }

    @Test
    @DisplayName("空备注返回 null 而不是空串（前端按 null 决定是否渲染那一行）")
    void blankRemarkBecomesNull() {
        QuotaTransaction blank = new QuotaTransaction();
        blank.setRemark("   ");
        assertNull(BillingMappings.apiRemark(blank));

        QuotaTransaction missing = new QuotaTransaction();
        assertNull(BillingMappings.apiRemark(missing));

        assertNull(BillingMappings.apiRemark(null));
    }

    @Test
    @DisplayName("备注超长按 200 字符截断")
    void longRemarkIsTruncated() {
        QuotaTransaction tx = new QuotaTransaction();
        tx.setRemark("账".repeat(500));
        String masked = BillingMappings.apiRemark(tx);
        assertEquals(200, masked.length());
    }

    // ---------- 注销状态映射 ----------

    @Test
    @DisplayName("冷却期的两个库状态（PENDING / SCHEDULED）都对外表现为 COOLING")
    void coolingCoversPendingAndScheduled() {
        assertEquals(AccountDeletionMappings.API_STATUS_COOLING,
                AccountDeletionMappings.apiStatus(DataDeletionRequest.STATUS_PENDING));
        assertEquals(AccountDeletionMappings.API_STATUS_COOLING,
                AccountDeletionMappings.apiStatus(DataDeletionRequest.STATUS_SCHEDULED));
    }

    @Test
    @DisplayName("执行中及之后的状态原样透传")
    void laterStatusesPassThrough() {
        assertEquals(DataDeletionRequest.STATUS_RUNNING,
                AccountDeletionMappings.apiStatus(DataDeletionRequest.STATUS_RUNNING));
        assertEquals(DataDeletionRequest.STATUS_SUCCEEDED,
                AccountDeletionMappings.apiStatus(DataDeletionRequest.STATUS_SUCCEEDED));
        assertEquals(DataDeletionRequest.STATUS_FAILED,
                AccountDeletionMappings.apiStatus(DataDeletionRequest.STATUS_FAILED));
        assertEquals(DataDeletionRequest.STATUS_CANCELLED,
                AccountDeletionMappings.apiStatus(DataDeletionRequest.STATUS_CANCELLED));
    }

    @Test
    @DisplayName("只有冷却期可撤销；RUNNING 已经开始搬数据，撤销会撞 1905")
    void onlyCoolingIsCancellable() {
        assertTrue(AccountDeletionMappings.cancellable(DataDeletionRequest.STATUS_PENDING));
        assertTrue(AccountDeletionMappings.cancellable(DataDeletionRequest.STATUS_SCHEDULED));
        assertFalse(AccountDeletionMappings.cancellable(DataDeletionRequest.STATUS_RUNNING));
        assertFalse(AccountDeletionMappings.cancellable(DataDeletionRequest.STATUS_SUCCEEDED));
        assertFalse(AccountDeletionMappings.cancellable(DataDeletionRequest.STATUS_CANCELLED));
    }

    @Test
    @DisplayName("视图把 executeAt 原样给出，让客户端自己算剩余天数")
    void viewCarriesExecuteAt() {
        DataDeletionRequest request = new DataDeletionRequest();
        request.setId(42L);
        request.setStatus(DataDeletionRequest.STATUS_PENDING);
        request.setExecuteAt(Instant.parse("2026-12-14T04:00:00Z"));

        AccountDeletionView view = AccountDeletionMappings.toView(request);
        assertEquals(42L, view.requestId());
        assertEquals(AccountDeletionMappings.API_STATUS_COOLING, view.status());
        assertEquals(Instant.parse("2026-12-14T04:00:00Z"), view.executeAt());
        assertTrue(view.cancellable());
    }

    // ---------- 套餐 features ----------

    @Test
    @DisplayName("features 保留 JSON 里的原始类型（布尔还是布尔，整数是 Long，字符串还是字符串）")
    void featuresKeepJsonTypes() {
        Map<String, Object> features = PlanFeatures.parse(
                "{\"byok\":true,\"tts\":false,\"push\":false,\"agentLimit\":3,\"tier\":\"PRO\"}");
        assertEquals(Boolean.TRUE, features.get("byok"));
        assertEquals(Boolean.FALSE, features.get("tts"));
        // Jackson 的 isIntegralNumber 走 Long：断言写 3（Integer）会因装箱类型不同而失败，
        // 这与「值对不对」无关，所以按 Long 比。
        assertEquals(3L, features.get("agentLimit"));
        assertEquals("PRO", features.get("tier"));
    }

    @Test
    @DisplayName("坏 JSON 与 null 都退化成空 Map，不抛")
    void badFeaturesDegradeToEmpty() {
        assertTrue(PlanFeatures.parse("{not json").isEmpty());
        assertTrue(PlanFeatures.parse(null).isEmpty());
        assertTrue(PlanFeatures.parse("").isEmpty());
        assertTrue(PlanFeatures.parse("[1,2]").isEmpty());
    }

    @Test
    @DisplayName("套餐查不到时 BYOK 判为不允许（误放行会真花掉用户的钱）")
    void byokDeniedWhenPlanMissing() {
        assertFalse(QuotaQueryService.byokAllowed(null));
    }

    @Test
    @DisplayName("BYOK 只认 features.byok 为 true")
    void byokReadsFeatureFlag() {
        assertTrue(QuotaQueryService.byokAllowed(planWithFeatures("{\"byok\":true}")));
        assertFalse(QuotaQueryService.byokAllowed(planWithFeatures("{\"byok\":false}")));
        assertFalse(QuotaQueryService.byokAllowed(planWithFeatures("{}")));
        assertFalse(QuotaQueryService.byokAllowed(planWithFeatures("{broken")));
    }

    private static SubscriptionPlan planWithFeatures(String features) {
        SubscriptionPlan plan = new SubscriptionPlan();
        plan.setFeatures(features);
        return plan;
    }

    // ---------- 流水游标 ----------

    @Test
    @DisplayName("游标是 {毫秒}_{id}，能原样编解码")
    void cursorRoundTrips() {
        QuotaTransaction tx = new QuotaTransaction();
        tx.setId(7788L);
        tx.setCreatedAt(Instant.ofEpochMilli(1_797_000_000_000L));

        long[] parsed = QuotaQueryService.parseCursor(QuotaQueryService.cursorOf(tx));
        assertEquals(1_797_000_000_000L, parsed[0]);
        assertEquals(7788L, parsed[1]);
    }

    @Test
    @DisplayName("游标格式错报 1001，而不是 500")
    void badCursorIsInvalidParam() {
        BizException noSplit = assertThrows(BizException.class,
                () -> QuotaQueryService.parseCursor("no-underscore"));
        assertEquals(ErrorCode.INVALID_PARAM, noSplit.errorCode());

        BizException notNumber = assertThrows(BizException.class,
                () -> QuotaQueryService.parseCursor("abc_def"));
        assertEquals(ErrorCode.INVALID_PARAM, notNumber.errorCode());

        BizException trailing = assertThrows(BizException.class,
                () -> QuotaQueryService.parseCursor("123_"));
        assertEquals(ErrorCode.INVALID_PARAM, trailing.errorCode());
    }

    // ---------- 额度类型与 limit ----------

    @Test
    @DisplayName("quotaType 不传为不过滤，传了必须合法并按大写归一")
    void quotaTypeNormalization() {
        assertNull(QuotaQueryService.normalizeQuotaType(null));
        assertNull(QuotaQueryService.normalizeQuotaType("  "));
        assertEquals("TOKEN", QuotaQueryService.normalizeQuotaType("token"));
        assertEquals("STORAGE", QuotaQueryService.normalizeQuotaType(" Storage "));
        assertEquals("CALL", QuotaQueryService.normalizeQuotaType("CALL"));

        BizException bad = assertThrows(BizException.class,
                () -> QuotaQueryService.normalizeQuotaType("MONEY"));
        assertEquals(ErrorCode.INVALID_PARAM, bad.errorCode());
        assertTrue(bad.displayMessage().contains("TOKEN/STORAGE/CALL"));
    }

    @Test
    @DisplayName("limit 夹紧到 1~100，不传用默认 20")
    void limitClamp() {
        assertEquals(QuotaQueryService.DEFAULT_LIMIT, QuotaQueryService.clampLimit(null));
        assertEquals(1, QuotaQueryService.clampLimit(0));
        assertEquals(1, QuotaQueryService.clampLimit(-5));
        assertEquals(QuotaQueryService.MAX_LIMIT, QuotaQueryService.clampLimit(5000));
        assertEquals(30, QuotaQueryService.clampLimit(30));
    }

    // ---------- 用量区间 ----------

    @Test
    @DisplayName("两端都不给 → 默认回看 30 天到今天")
    void defaultRangeIsLast30Days() {
        UsageQueryService service = new UsageQueryService(null, fixedClock());
        UsageQueryService.Range range = service.resolveRange(null, null);

        assertEquals(LocalDate.of(2026, 12, 7), range.to());
        assertEquals(LocalDate.of(2026, 12, 7).minusDays(30), range.from());
    }

    @Test
    @DisplayName("只给 from → 到今天是；只给 to → 从 to 往前 30 天")
    void halfOpenRangeRules() {
        UsageQueryService service = new UsageQueryService(null, fixedClock());

        UsageQueryService.Range onlyFrom = service.resolveRange("2026-12-01", null);
        assertEquals(LocalDate.of(2026, 12, 1), onlyFrom.from());
        assertEquals(LocalDate.of(2026, 12, 7), onlyFrom.to());

        UsageQueryService.Range onlyTo = service.resolveRange(null, "2026-12-05");
        assertEquals(LocalDate.of(2026, 12, 5), onlyTo.to());
        assertEquals(LocalDate.of(2026, 12, 5).minusDays(30), onlyTo.from());
    }

    @Test
    @DisplayName("结束时刻是 to+1 日 00:00（半开区间，避免漏掉最后一毫秒）")
    void rangeEndIsExclusive() {
        UsageQueryService service = new UsageQueryService(null, fixedClock());
        UsageQueryService.Range range = service.resolveRange("2026-12-01", "2026-12-05");

        assertEquals(Instant.parse("2026-11-30T16:00:00Z"), range.startInstant());
        assertEquals(Instant.parse("2026-12-05T16:00:00Z"), range.endExclusiveInstant());
    }

    @Test
    @DisplayName("from 晚于 to 与超长区间都报 1001，而不是静默返回空结果")
    void invalidRangesAreRejected() {
        UsageQueryService service = new UsageQueryService(null, fixedClock());

        BizException reversed = assertThrows(BizException.class,
                () -> service.resolveRange("2026-12-07", "2026-12-01"));
        assertEquals(ErrorCode.INVALID_PARAM, reversed.errorCode());

        BizException tooLong = assertThrows(BizException.class,
                () -> service.resolveRange("2024-01-01", "2026-12-01"));
        assertEquals(ErrorCode.INVALID_PARAM, tooLong.errorCode());
        assertTrue(tooLong.displayMessage().contains("366"));
    }

    @Test
    @DisplayName("日期格式错报 1001，并指出是哪个字段")
    void badDateFormatIsInvalidParam() {
        UsageQueryService service = new UsageQueryService(null, fixedClock());

        BizException badFrom = assertThrows(BizException.class,
                () -> service.resolveRange("2026/12/01", null));
        assertEquals(ErrorCode.INVALID_PARAM, badFrom.errorCode());
        assertTrue(badFrom.displayMessage().startsWith("from"));

        BizException badTo = assertThrows(BizException.class,
                () -> service.resolveRange(null, "12-01"));
        assertEquals(ErrorCode.INVALID_PARAM, badTo.errorCode());
        assertTrue(badTo.displayMessage().startsWith("to"));
    }

    @Test
    @DisplayName("刚好 366 天允许，367 天拒绝（边界不能差一天）")
    void maxDaysBoundary() {
        UsageQueryService service = new UsageQueryService(null, fixedClock());

        UsageQueryService.Range edge = service.resolveRange("2025-12-06", "2026-12-07");
        assertEquals(366, java.time.temporal.ChronoUnit.DAYS.between(edge.from(), edge.to()));

        assertThrows(BizException.class, () -> service.resolveRange("2025-12-05", "2026-12-07"));
    }

    // ---------- 失败率与成本 ----------

    @Test
    @DisplayName("一次都没调用时失败率是 null，不是 0（0% 与「没用过」是两种文案）")
    void failureRateIsNullWithoutCalls() {
        assertNull(UsageQueryService.failureRate(0, 0));
        assertNull(UsageQueryService.failureRate(-1, 0));
    }

    @Test
    @DisplayName("失败率按 1 - success/calls 保留 4 位小数")
    void failureRateMath() {
        assertEquals(new BigDecimal("0.0000"), UsageQueryService.failureRate(10, 10));
        assertEquals(new BigDecimal("0.2500"), UsageQueryService.failureRate(8, 6));
        assertEquals(new BigDecimal("1.0000"), UsageQueryService.failureRate(3, 0));
        assertEquals(new BigDecimal("0.3333"), UsageQueryService.failureRate(3, 2));
    }

    @Test
    @DisplayName("成功数异常大于调用数时按 0 失败率算，不返回负数")
    void failureRateNeverNegative() {
        assertEquals(new BigDecimal("0.0000"), UsageQueryService.failureRate(5, 9));
    }

    @Test
    @DisplayName("成本保留 6 位小数，null 归零")
    void costScale() {
        assertEquals(new BigDecimal("0.000000"), UsageQueryService.scaleCost(null));
        assertEquals(new BigDecimal("0.000000"), UsageQueryService.scaleCost(BigDecimal.ZERO));
        assertEquals(new BigDecimal("1.234568"),
                UsageQueryService.scaleCost(new BigDecimal("1.2345678")));
    }
}
