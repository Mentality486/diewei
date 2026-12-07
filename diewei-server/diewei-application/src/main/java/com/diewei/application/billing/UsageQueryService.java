package com.diewei.application.billing;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.system.mapper.ModelUsageMapper;
import com.diewei.domain.system.model.UsageByModelRow;
import com.diewei.domain.system.model.UsageSummaryRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 用量查询（契约 {@code GET /usage/summary}、{@code GET /usage/by-model}）。
 *
 * <p><b>区间必须带 {@code created_at} 范围</b>：{@code model_usage} 是按月 RANGE
 * 分区的表（14 个分区 + default），不带时间条件等于扫全表；分区裁剪只在
 * 条件里出现分区键字面量时才生效。
 *
 * <p><b>默认区间 30 天</b>：契约写「默认 30 天前~今天」。上限刻意设成 366 天——
 * 再长的区间命中 13 个分区，一次请求扫上百 MB，那已经是报表任务而不是页面上
 * 的「本月用量」。
 *
 * <p><b>时区</b>：{@code from}/{@code to} 是「日」粒度的字符串，按服务端时区
 * （{@code diewei.usage.zone}，缺省 Asia/Shanghai）换算成 {@code [from 00:00, to+1 00:00)}。
 * 用半开区间而不是闭区间：闭区间的 {@code to 23:59:59.999} 会漏掉那一毫秒里
 * 的请求，而这种边界 bug 只在月末统计时暴露。
 *
 * <p><b>成本是估算</b>：{@code model_usage.amount} 恒为 0（第 5 批起的占位），
 * 所以 SQL 里按 {@code model_definition} 的每千 token 单价现算。字段名叫
 * {@code estimatedCost} 就是为了不让它对账。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UsageQueryService {

    /** 默认回看天数（契约原文「默认 30 天前~今天」）。 */
    public static final int DEFAULT_DAYS = 30;

    /** 单次查询允许的最大跨度（天）。 */
    public static final int MAX_DAYS = 366;

    private final ModelUsageMapper usageMapper;

    private final Clock clock;

    /** 契约 {@code GET /usage/summary}。 */
    public UsageSummaryView summary(Long tenantId, Long userId, String from, String to) {
        Range range = resolveRange(from, to);
        UsageSummaryRow row = usageMapper.summarizeOfUser(
                tenantId, userId, range.startInstant(), range.endExclusiveInstant());

        long calls = row == null || row.getCalls() == null ? 0L : row.getCalls();
        long successCalls = row == null || row.getSuccessCalls() == null ? 0L : row.getSuccessCalls();
        long promptTokens = row == null || row.getPromptTokens() == null ? 0L : row.getPromptTokens();
        long completionTokens = row == null || row.getCompletionTokens() == null ? 0L : row.getCompletionTokens();
        long totalTokens = row == null || row.getTotalTokens() == null ? 0L : row.getTotalTokens();
        BigDecimal cost = row == null || row.getCost() == null ? BigDecimal.ZERO : row.getCost();

        return new UsageSummaryView(
                range.from(),
                range.to(),
                calls,
                promptTokens,
                completionTokens,
                totalTokens,
                scaleCost(cost),
                "CNY",
                failureRate(calls, successCalls)
        );
    }

    /** 契约 {@code GET /usage/by-model}。 */
    public UsageByModelView.UsageByModelListView byModel(Long tenantId, Long userId, String from, String to) {
        Range range = resolveRange(from, to);
        List<UsageByModelRow> rows = usageMapper.byModelOfUser(
                tenantId, userId, range.startInstant(), range.endExclusiveInstant());

        List<UsageByModelView> items = new ArrayList<>(rows.size());
        for (UsageByModelRow row : rows) {
            items.add(new UsageByModelView(
                    row.getModelCode() == null ? "unknown" : row.getModelCode(),
                    row.getModelName() == null ? "已下线模型" : row.getModelName(),
                    row.getCalls() == null ? 0L : row.getCalls(),
                    row.getTotalTokens() == null ? 0L : row.getTotalTokens(),
                    scaleCost(row.getCost() == null ? BigDecimal.ZERO : row.getCost())
            ));
        }
        return new UsageByModelView.UsageByModelListView(items);
    }

    /**
     * 解析区间。
     *
     * <p>{@code from}/{@code to} 都可空：两者都空 → 最近 30 天；只给 {@code from} →
     * 到今天；只给 {@code to} → 从 {@code to} 往前 30 天。这条「只给一端」的规则
     * 是契约没写但前端会用到的（日期选择器允许只选开始日期）。
     */
    Range resolveRange(String from, String to) {
        LocalDate today = LocalDate.now(clock.withZone(zone()));
        LocalDate start;
        LocalDate end;

        if ((from == null || from.isBlank()) && (to == null || to.isBlank())) {
            end = today;
            start = end.minusDays(DEFAULT_DAYS);
        } else if (to == null || to.isBlank()) {
            start = parseDate(from, "from");
            end = today;
        } else if (from == null || from.isBlank()) {
            end = parseDate(to, "to");
            start = end.minusDays(DEFAULT_DAYS);
        } else {
            start = parseDate(from, "from");
            end = parseDate(to, "to");
        }

        if (start.isAfter(end)) {
            throw new BizException(ErrorCode.INVALID_PARAM, "from 不能晚于 to");
        }
        if (ChronoUnit.DAYS.between(start, end) > MAX_DAYS) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "查询区间过长，最多 " + MAX_DAYS + " 天（更长的区间请按自然月逐月查询）");
        }
        return new Range(start, end);
    }

    /** 统计时区。 */
    ZoneId zone() {
        return ZoneId.of("Asia/Shanghai");
    }

    private LocalDate parseDate(String raw, String field) {
        try {
            return LocalDate.parse(raw.trim());
        } catch (RuntimeException e) {
            throw new BizException(ErrorCode.INVALID_PARAM, field + " 须为 yyyy-MM-dd 格式的日期");
        }
    }

    /**
     * 失败率。
     *
     * <p>{@code 1 - success/total}，保留 4 位小数。没有调用时给 {@code null}
     * 而不是 0：0% 失败率与「一次都没用过」在页面上是两种文案。
     */
    static BigDecimal failureRate(long calls, long successCalls) {
        if (calls <= 0) {
            return null;
        }
        BigDecimal failures = BigDecimal.valueOf(Math.max(0L, calls - successCalls));
        return failures.divide(BigDecimal.valueOf(calls), 4, RoundingMode.HALF_UP);
    }

    /**
     * 成本保留 6 位小数（与 {@code numeric(12,6)} 的单价精度对齐）。
     *
     * <p><b>null 也必须缩放</b>：直接用 {@code BigDecimal.ZERO} 出来的是
     * {@code scale=0}，序列化成 JSON 是 {@code 0}；有值时是 {@code 0.000000}。
     * 同一个字段在「这个月没花钱」和「花了 0.000001」两种情况下格式不同，
     * 前端做数值对齐时就会跳一格。字符串签名（金额一律 6 位）比省一次
     * {@code setScale} 值钱。
     */
    static BigDecimal scaleCost(BigDecimal cost) {
        BigDecimal value = cost == null ? BigDecimal.ZERO : cost;
        return value.setScale(6, RoundingMode.HALF_UP);
    }

    /** 已解析的日粒度区间（含端点语义：{@code [start, to+1天)}）。 */
    record Range(LocalDate from, LocalDate to) {

        /** 起始时刻（本地 00:00）。 */
        Instant startInstant() {
            return from.atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant();
        }

        /** 结束时刻（本地 {@code to+1} 日 00:00，半开区间）。 */
        Instant endExclusiveInstant() {
            return to.plusDays(1).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant();
        }
    }
}
