package com.diewei.application.billing;

import com.diewei.application.common.PlanResolver;
import com.diewei.common.api.BizException;
import com.diewei.common.api.CursorPage;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.billing.entity.QuotaAccount;
import com.diewei.domain.billing.entity.QuotaTransaction;
import com.diewei.domain.billing.entity.Subscription;
import com.diewei.domain.billing.entity.SubscriptionPlan;
import com.diewei.domain.billing.mapper.QuotaAccountMapper;
import com.diewei.domain.billing.mapper.QuotaTransactionMapper;
import com.diewei.domain.billing.mapper.SubscriptionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 额度查询（契约 {@code GET /quota}、{@code GET /quota/transactions}）。
 *
 * <p><b>只读服务，和 {@link QuotaService} 分开</b>：{@code QuotaService} 管
 * 预扣/结算/释放这条会改库的主链路（每轮对话都要走），它对本服务的查询能力
 * 没有需求；反过来本服务从不改库。合在一起会让「读接口」也能顺手预扣，
 * 而额度表的每一次写入都必须有幂等键，误用代价是真实的钱。
 *
 * <p><b>为什么 {@code availableAmount} 直接读库而不重算</b>：
 * {@code quota_account} 上的触发器 {@code trg_quota_account_guard} 会在
 * {@code total_granted / used_amount / reserved_amount} 任一变化时重算
 * {@code available_amount}，它是唯一事实源。应用层再算一遍 {@code total - used - reserved}
 * 只会在并发预扣的瞬间算出与库不同的数——用户刷新两次看到两个余额。
 *
 * <p><b>{@code resetAt} 取订阅周期的结束时刻</b>：没有订阅时为 null。不编一个
 * 「下月 1 日」是因为免费档的额度刷新目前没有定时任务（第 8 批只做查询），
 * 编出来的日期会变成一句无法兑现的承诺。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuotaQueryService {

    /** 契约里 limit 的默认值与上限（{@code api_endpoints.py} 的 DELETE/GET 约定一致）。 */
    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    private static final List<String> QUOTA_TYPES = List.of("TOKEN", "STORAGE", "CALL");

    private final QuotaAccountMapper accountMapper;

    private final QuotaTransactionMapper transactionMapper;

    private final SubscriptionMapper subscriptionMapper;

    private final PlanResolver planResolver;

    /**
     * 我的额度（契约 {@code GET /quota}）。
     *
     * <p>契约把 {@code token} 与 {@code storage} 都标成可选，但 errors 里列了 1701
     * （额度账户不存在）。取舍：**TOKEN 账户缺失才报 1701**——它是注册时必建的，
     * 缺了说明数据出了问题；STORAGE 账户目前压根没有（存储额度还没接入计量），
     * 对它报 404 会让每个用户第一次打开额度页就吃一个错误。
     */
    public QuotaSummaryView summary(Long tenantId, Long userId) {
        List<QuotaAccount> accounts = accountMapper.listOfUser(tenantId, userId);

        QuotaAccount token = null;
        QuotaAccount storage = null;
        for (QuotaAccount account : accounts) {
            if (token == null && "TOKEN".equals(account.getQuotaType())) {
                token = account;
            } else if (storage == null && "STORAGE".equals(account.getQuotaType())) {
                storage = account;
            }
        }
        if (token == null) {
            throw new BizException(ErrorCode.QUOTA_ACCOUNT_NOT_FOUND, "额度账户不存在，请联系客服核对账号数据");
        }

        Subscription subscription = subscriptionMapper.findActive(tenantId, userId);
        SubscriptionPlan plan = planResolver.planOf(tenantId, userId);

        return new QuotaSummaryView(
                toAccountView(token),
                toAccountView(storage),
                planResolver.planCodeOf(tenantId, userId),
                subscription == null || subscription.getCurrentPeriodEnd() == null
                        ? null
                        : subscription.getCurrentPeriodEnd().toString(),
                byokAllowed(plan)
        );
    }

    /**
     * 额度流水（契约 {@code GET /quota/transactions}）。
     *
     * <p><b>游标是 {@code (created_at, id)} 复合值</b>，编码成 {@code {epochMilli}_{id}}
     * 与其它列表接口一致（D-044）。只按 {@code created_at} 分页会在同一毫秒
     * 有多条时漏行或重复——预扣与结算经常落在同一毫秒。
     *
     * <p><b>多取一行判 hasMore</b>：{@code LIMIT n+1} 再丢弃最后一条，比再发一次
     * {@code COUNT(*)} 便宜得多（这张表按租户哈希分区，COUNT 要扫全部 16 片）。
     */
    public CursorPage<QuotaTransactionView> transactions(
            Long tenantId, Long userId, String quotaType, String cursor, Integer limit) {

        String type = normalizeQuotaType(quotaType);
        int size = clampLimit(limit);

        Instant cursorAt = null;
        Long cursorId = null;
        if (cursor != null && !cursor.isBlank()) {
            long[] parsed = parseCursor(cursor);
            cursorAt = Instant.ofEpochMilli(parsed[0]);
            cursorId = parsed[1];
        }

        List<QuotaTransaction> rows =
                transactionMapper.pageOfUser(tenantId, userId, type, cursorAt, cursorId, size + 1);

        boolean hasMore = rows.size() > size;
        List<QuotaTransaction> page = hasMore ? rows.subList(0, size) : rows;

        List<QuotaTransactionView> items = new ArrayList<>(page.size());
        for (QuotaTransaction row : page) {
            items.add(new QuotaTransactionView(
                    row.getId(),
                    row.getQuotaType(),
                    BillingMappings.apiTxType(row.getTxType()),
                    // amount 在库里对 RESERVE/RELEASE 记的是负/正号，对外统一给绝对值 + 类型
                    Math.abs(row.getAmount() == null ? 0L : row.getAmount()),
                    row.getBalanceAfter() == null ? 0L : row.getBalanceAfter(),
                    row.getRefType(),
                    row.getRefId(),
                    BillingMappings.apiRemark(row),
                    row.getCreatedAt()
            ));
        }

        String nextCursor = null;
        if (hasMore && !page.isEmpty()) {
            QuotaTransaction last = page.get(page.size() - 1);
            nextCursor = cursorOf(last);
        }
        return CursorPage.of(items, nextCursor);
    }

    /** 单条额度账户视图（null 安全）。 */
    public static QuotaAccountView toAccountView(QuotaAccount account) {
        if (account == null) {
            return null;
        }
        return new QuotaAccountView(
                account.getQuotaType(),
                value(account.getTotalGranted()),
                value(account.getUsedAmount()),
                value(account.getReservedAmount()),
                value(account.getAvailableAmount()),
                account.getPeriodStart(),
                account.getPeriodEnd(),
                account.getStorageUsedBytes(),
                account.getStorageQuotaBytes()
        );
    }

    /**
     * 是否允许自带 API Key。
     *
     * <p>读套餐 {@code features.byok}。套餐查不到时**返回 false**（最保守）：
     * 允许 BYOK 意味着用户自己的 Key 会被调用，误放行的代价是「本该被挡住的请求
     * 真的花掉了用户的钱」；而误挡只是让用户多点一次客服。
     */
    public static boolean byokAllowed(SubscriptionPlan plan) {
        if (plan == null) {
            return false;
        }
        Map<String, Object> features = PlanFeatures.parse(plan.getFeatures());
        Object value = features.get("byok");
        return Boolean.TRUE.equals(value);
    }

    /** 游标编码（与 {@code ConversationService.cursorOf} 同一格式）。 */
    static String cursorOf(QuotaTransaction transaction) {
        Instant createdAt = transaction.getCreatedAt() == null ? Instant.now() : transaction.getCreatedAt();
        return createdAt.toEpochMilli() + "_" + transaction.getId();
    }

    /** 游标解析，返回 {@code [epochMilli, id]}。 */
    static long[] parseCursor(String cursor) {
        int split = cursor.lastIndexOf('_');
        if (split <= 0 || split == cursor.length() - 1) {
            throw new BizException(ErrorCode.INVALID_PARAM, "cursor 格式应为 {毫秒}_{流水id}");
        }
        try {
            return new long[]{
                    Long.parseLong(cursor.substring(0, split)),
                    Long.parseLong(cursor.substring(split + 1))
            };
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.INVALID_PARAM, "cursor 不是合法数字");
        }
    }

    /** 额度类型过滤：不传为 null（不过滤），传了必须合法。 */
    static String normalizeQuotaType(String quotaType) {
        if (quotaType == null || quotaType.isBlank()) {
            return null;
        }
        String normalized = quotaType.trim().toUpperCase(Locale.ROOT);
        if (!QUOTA_TYPES.contains(normalized)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "quotaType 取值非法，允许：" + String.join("/", QUOTA_TYPES));
        }
        return normalized;
    }

    /** limit 夹紧到 1~{@link #MAX_LIMIT}。 */
    static int clampLimit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        return Math.max(1, Math.min(MAX_LIMIT, limit));
    }

    private static long value(Long raw) {
        return raw == null ? 0L : raw;
    }
}
