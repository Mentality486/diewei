package com.diewei.application.admin.billing;

import com.diewei.common.api.OffsetPage;
import com.diewei.common.api.PageQuery;
import com.diewei.domain.system.mapper.ModelUsageMapper;
import com.diewei.domain.system.model.UsageAggregateRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 后台用量聚合服务（第 9 批，契约 {@code GET /admin/model-usage}）。
 *
 * <p><b>必须带 {@code created_at} 范围</b>：{@code model_usage} 按 {@code created_at}
 * 月份分区（14 个历史分区 + default）。不带范围的一次查询会扫遍所有分区，
 * 而后台这个接口是有人在页面上反复翻页的。所以缺省值不是「不限时间」而是
 * 「最近 30 天」，上界 366 天。
 *
 * <p><b>成本按现价估算，不是历史快照</b>：{@code model_usage} 没有存单价列，
 * 成本只能用 {@code model_definition} 的当前单价现算（{@code ModelUsageMapper.COST_EXPR}）。
 * 这一点必须让运营知道——改一次模型单价，历史成本会跟着变。契约里的字段名就是
 * {@code estimatedCost}，措辞上已经承认了它是个估算值。
 *
 * <p><b>{@code groupBy=DAY} 的日界是 UTC，而查询区间的日界是东八区</b>：这不是笔误。
 * 区间按东八区切（运营说的是「12 月 7 号这一天」）；而 {@code aggregateByDay} 里的
 * {@code date_trunc('day', created_at)} 依赖会话时区，库与 JVM 都跑 UTC，所以那一列
 * 是 UTC 日切。两者口径不同的后果是：一行标着 {@code 2026-12-07} 的聚合实际覆盖
 * 东八区的 12-07 08:00 到 12-08 08:00。改日界要动 Mapper 的 SQL（不在本分片），
 * 在此之前把这个差异写在接口上，好过让它变成一句「报表数字对不上」的口头禅。
 *
 * <p><b>为什么在内存里分页</b>：三个 {@code aggregateBy*} 方法都不接
 * {@code limit/offset}（它们的 SQL 是 {@code GROUP BY}，分页要再包一层子查询，
 * 而那张表的分区扫描代价才是真正的瓶颈）。聚合行数本身有天然上界：
 * DAY ≤ 366、MODEL = 模型目录规模、USER = 有消费的用户数。把分页放在内存里，
 * 换来的是「总计与列表来自同一次查询」——分成 page 查询与 count 查询两条 SQL 时，
 * 翻页总数会与列表长度对不上。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminUsageService {

    /** 契约 {@code groupBy} 的合法值。 */
    private static final List<String> GROUP_BY_VALUES = AdminBillingViews.USAGE_GROUP_BY;

    private final ModelUsageMapper modelUsageMapper;
    private final Clock clock;

    /**
     * 用量聚合（契约 {@code GET /admin/model-usage}）。
     *
     * @param groupBy   {@code DAY}/{@code MODEL}/{@code USER}；为空时返回一行总计
     * @param modelCode 可选，按模型 code 收窄
     * @param from      {@code yyyy-MM-dd}，缺省由 to 倒推 30 天
     * @param to        {@code yyyy-MM-dd}，缺省今天
     */
    public OffsetPage<AdminBillingViews.AdminUsageAggregateView> aggregate(
            String from, String to, String modelCode, String groupBy, PageQuery page) {
        String dbModelCode = AdminBillingViews.trimToNull(modelCode);
        String dimension = groupBy == null || groupBy.isBlank()
                ? null
                : AdminBillingViews.requireEnum(groupBy, "groupBy", GROUP_BY_VALUES);

        LocalDate today = LocalDate.now(clock.withZone(ZoneId.of("Asia/Shanghai")));
        AdminBillingViews.DayRange range = AdminBillingViews.resolveRange(from, to, today);
        Instant fromInstant = range.startInstant();
        Instant toExclusive = range.endExclusiveInstant();

        List<UsageAggregateRow> rows = switch (dimension == null ? "TOTAL" : dimension) {
            case "DAY" -> modelUsageMapper.aggregateByDay(null, dbModelCode, fromInstant, toExclusive);
            case "MODEL" -> modelUsageMapper.aggregateByModel(null, dbModelCode, fromInstant, toExclusive);
            case "USER" -> modelUsageMapper.aggregateByUser(null, dbModelCode, fromInstant, toExclusive);
            default -> {
                UsageAggregateRow total = modelUsageMapper.aggregate(null, dbModelCode, fromInstant, toExclusive);
                // 无数据时 aggregate 仍返回一行（COUNT(*)=0、SUM 被 COALESCE 成 0），
                // 这时给空页而不是一行全 0——全 0 的那行会让运营以为「查到了但都没消耗」。
                yield total == null || value(total.getRequestCount()) == 0
                        ? List.of()
                        : List.of(total);
            }
        };

        if (rows == null || rows.isEmpty()) {
            return OffsetPage.empty(page.page(), page.size());
        }
        long total = rows.size();
        int start = (int) Math.min(page.offset(), total);
        int end = (int) Math.min((long) start + page.size(), total);
        List<AdminBillingViews.AdminUsageAggregateView> items = new ArrayList<>(end - start);
        for (UsageAggregateRow row : rows.subList(start, end)) {
            items.add(toView(row, dimension));
        }
        return OffsetPage.of(items, total, page.page(), page.size());
    }

    /**
     * 聚合行 → 视图。
     *
     * <p>{@code key} 由 Mapper 的 SQL 给出（日期串 / 模型 code / 用户 id 的字符串），
     * 总计行没有分组键，这里给 {@code "ALL"} 而不是 {@code null}：契约把
     * {@code key} 标成必填，且前端表格拿它当行 key，null 会让列表渲染出重复 key。
     */
    private static AdminBillingViews.AdminUsageAggregateView toView(
            UsageAggregateRow row, String dimension) {
        String key = AdminBillingViews.trimToNull(row.getKey());
        if (key == null) {
            key = dimension == null ? "ALL" : dimension;
        }
        return new AdminBillingViews.AdminUsageAggregateView(
                key,
                row.getDay(),
                row.getModelCode(),
                row.getUserId(),
                value(row.getRequestCount()),
                value(row.getPromptTokens()),
                value(row.getCompletionTokens()),
                value(row.getTotalTokens()),
                value(row.getFailureCount()),
                AdminBillingViews.scaleCost(row.getEstimatedCost()),
                row.getCurrency() == null || row.getCurrency().isBlank()
                        ? "CNY" : row.getCurrency().toUpperCase(Locale.ROOT));
    }

    private static long value(Long raw) {
        return raw == null ? 0L : raw;
    }
}
