package com.diewei.application.admin.billing;

import com.diewei.application.admin.AdminAudit;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.OffsetPage;
import com.diewei.common.api.PageQuery;
import com.diewei.domain.billing.entity.BillingRule;
import com.diewei.domain.billing.entity.CreditRule;
import com.diewei.domain.billing.entity.QuotaTransaction;
import com.diewei.domain.billing.mapper.BillingRuleMapper;
import com.diewei.domain.billing.mapper.CreditRuleMapper;
import com.diewei.domain.billing.mapper.QuotaAccountMapper;
import com.diewei.domain.billing.mapper.QuotaTransactionMapper;
import com.diewei.domain.billing.model.QuotaAccountAdminRow;
import com.diewei.domain.billing.model.QuotaAnomalyRow;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.mapper.AppUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 后台额度域服务（第 9 批）：额度账户、流水、规则、异常。
 *
 * <p><b>只读的四条 + 唯一一条写</b>：写只有「规则 upsert」。后台<b>不</b>在这里
 * 调额度——调整额度是有幂等键、有乐观锁、要写流水的独立动作（{@code AdminUserService}），
 * 两件事混在一个服务里，最容易出现的坏结果就是后台某个列表接口顺手改了余额。
 *
 * <p><b>为什么异常检测不在 Java 里算</b>：{@code QuotaAccountMapper.listAnomalies}
 * 用一条 SQL 完成「负余额 / 超额授予 / 结算不一致」三类判定，它和
 * {@code countAnomalies} 共用同一份 WHERE——分成两条代码路径时，翻页数会与
 * 列表长度对不上（第一页 3 条、总数 0 条那种）。这里只做实体到视图的搬运。
 *
 * <p><b>流水表的两个陷阱</b>：①{@code quota_transaction} 是按 {@code tenant_id}
 * HASH 分区的表，主键是 {@code (id, tenant_id)}，任何按 id 的
 * {@code updateById/deleteById} 都会因为缺分区键而报错，本类因此对流水<b>只读</b>；
 * ②契约的 {@code txType} 与库值不同名（{@code ADMIN_ADJUST ↔ ADJUST}），
 * 且库里有契约枚举没有的 {@code CONSUME}，映射集中在
 * {@link AdminBillingViews#dbTxType} / {@link AdminBillingViews#apiTxType}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminQuotaService {

    private static final String RESOURCE_RULE = "quota_rule";
    private static final String ACTION_RULE_UPSERT = "admin.quota-rule-upsert";

    /** 业务时区：与用户端 {@code UsageQueryService}、后台用量页同一把尺子。 */
    private static final ZoneId BIZ_ZONE = ZoneId.of("Asia/Shanghai");

    private final QuotaAccountMapper accountMapper;
    private final QuotaTransactionMapper transactionMapper;
    private final BillingRuleMapper billingRuleMapper;
    private final CreditRuleMapper creditRuleMapper;
    private final AppUserMapper appUserMapper;
    private final AdminAudit adminAudit;

    // =========================================================================
    // 额度账户
    // =========================================================================

    /**
     * 额度账户分页（契约 {@code GET /admin/quota/accounts}）。
     *
     * <p>{@code lowBalance} 是「余额不足一成」的快捷筛选，判定式写在 Mapper 的
     * SQL 里（{@code total_granted > 0 AND available_amount * 10 < total_granted}）。
     * 这里把可空的 {@code Boolean} 折成原始 {@code boolean}——Mapper 的形参是
     * 原始类型，传 null 会在 MyBatis 拆箱时 NPE，而不是被当成「不筛选」。
     */
    public OffsetPage<AdminBillingViews.AdminQuotaAccountView> listAccounts(
            Long userId, String quotaType, Boolean lowBalance, PageQuery page) {
        String dbQuotaType = quotaType == null || quotaType.isBlank()
                ? null
                : AdminBillingViews.requireEnum(quotaType, "quotaType", AdminBillingViews.QUOTA_TYPES);
        boolean lowOnly = Boolean.TRUE.equals(lowBalance);

        long total = accountMapper.countPage(userId, dbQuotaType, lowOnly);
        if (total == 0) {
            return OffsetPage.empty(page.page(), page.size());
        }
        List<AdminBillingViews.AdminQuotaAccountView> items = new ArrayList<>();
        for (QuotaAccountAdminRow row : accountMapper.listPage(
                userId, dbQuotaType, lowOnly, page.size(), page.offset())) {
            items.add(new AdminBillingViews.AdminQuotaAccountView(
                    row.getAccountId(),
                    row.getUserId(),
                    row.getQuotaType(),
                    value(row.getTotalGranted()),
                    value(row.getUsedAmount()),
                    value(row.getReservedAmount()),
                    value(row.getAvailableAmount()),
                    row.getPeriodStart(),
                    row.getPeriodEnd(),
                    row.getStorageUsedBytes(),
                    row.getStorageQuotaBytes()));
        }
        return OffsetPage.of(items, total, page.page(), page.size());
    }

    // =========================================================================
    // 额度流水
    // =========================================================================

    /**
     * 额度流水分页（契约 {@code GET /admin/quota/transactions}）。
     *
     * <p><b>时间右界减 1 纳秒</b>：Mapper 里的条件是 {@code created_at <= to}，
     * 而 {@code to} 在契约里是「日期」。把 {@code to} 当天完整算进来就得传
     * 次日零点的前一瞬，否则 {@code to=2026-12-07} 会漏掉当天 23:59:59.5 的流水。
     *
     * <p>{@code txType} 两个方向都收（契约七值 + 库里的 {@code CONSUME}），
     * 理由见 {@link AdminBillingViews#dbTxType}。
     */
    public OffsetPage<AdminBillingViews.AdminQuotaTransactionView> listTransactions(
            Long userId, String txType, String from, String to, PageQuery page) {
        String dbTxType = txType == null || txType.isBlank()
                ? null
                : AdminBillingViews.dbTxType(txType);
        Instant fromInstant = from == null || from.isBlank()
                ? null
                : AdminBillingViews.parseDate(from, "from").atStartOfDay(BIZ_ZONE).toInstant();
        Instant toInstant = to == null || to.isBlank()
                ? null
                : endOfDay(AdminBillingViews.parseDate(to, "to"));
        if (fromInstant != null && toInstant != null && fromInstant.isAfter(toInstant)) {
            throw new BizException(ErrorCode.INVALID_PARAM, "from 不能晚于 to");
        }

        long total = transactionMapper.countPageAdmin(userId, dbTxType, fromInstant, toInstant);
        if (total == 0) {
            return OffsetPage.empty(page.page(), page.size());
        }
        List<AdminBillingViews.AdminQuotaTransactionView> items = new ArrayList<>();
        for (QuotaTransaction tx : transactionMapper.listPageAdmin(
                userId, dbTxType, fromInstant, toInstant, page.size(), page.offset())) {
            items.add(new AdminBillingViews.AdminQuotaTransactionView(
                    tx.getId(),
                    tx.getQuotaType(),
                    AdminBillingViews.apiTxType(tx.getTxType()),
                    value(tx.getAmount()),
                    value(tx.getBalanceAfter()),
                    tx.getRefType(),
                    tx.getRefId(),
                    tx.getRemark(),
                    tx.getCreatedAt()));
        }
        return OffsetPage.of(items, total, page.page(), page.size());
    }

    // =========================================================================
    // 额度规则
    // =========================================================================

    /**
     * 规则清单（契约 {@code GET /admin/quota/rules}）：{@code billing_rule} 与
     * {@code credit_rule} 合并成一张表。
     *
     * <p><b>两类规则字段不重叠的部分给 null</b>，理由见
     * {@link AdminBillingViews.QuotaRuleView}：{@code credit_rule} 没有单价，
     * 用 0 顶替会让前端显示「0 元/月」，那是把钱说错了。
     *
     * <p>排序：先计费后发放（计费规则决定「花多少」，是运营最常动的），
     * 同类里按 priority 降序、code 升序——固定顺序才能让人每次打开看到同一张表。
     */
    public AdminBillingViews.QuotaRuleListView listRules() {
        List<AdminBillingViews.QuotaRuleView> items = new ArrayList<>();

        List<BillingRule> billingRules = billingRuleMapper.selectList(null);
        billingRules.sort((a, b) -> {
            // priority 递增的是"优先级"，所以展示要按它降序：运营打开页面第一眼
            // 要看到的是真正生效的那几条，而不是 priority=0 的兜底行。
            int byPriority = Integer.compare(priorityOf(b.getPriority()), priorityOf(a.getPriority()));
            return byPriority != 0 ? byPriority : nullSafeCode(a.getCode()).compareTo(nullSafeCode(b.getCode()));
        });
        for (BillingRule rule : billingRules) {
            items.add(AdminBillingViews.billingRuleView(rule));
        }

        List<CreditRule> creditRules = creditRuleMapper.selectList(null);
        creditRules.sort((a, b) -> nullSafeCode(a.getCode()).compareTo(nullSafeCode(b.getCode())));
        for (CreditRule rule : creditRules) {
            items.add(AdminBillingViews.creditRuleView(rule));
        }
        return new AdminBillingViews.QuotaRuleListView(items);
    }

    /**
     * 规则 upsert（契约 {@code PUT /admin/quota/rules}）：按 {@code code} 存在则改、
     * 不存在则建，返回变更后的全量清单（契约响应的形状就是 {@code QuotaRuleList}）。
     *
     * <p><b>先整体校验再落库</b>：一批十条里第七条不合法时，前六条如果已经写进去，
     * 这次事务确实会回滚，但审计里就会出现「改了一半」的痕迹；先把十条全查完
     * 再动库，失败的调用对系统毫无影响，只会留下一条失败审计。
     *
     * <p><b>为什么失败审计走 {@code recordIndependent}</b>：本方法在
     * {@code @Transactional} 里，异常会把同一事务内写入的审计行一起回滚，
     * 「拒绝也留痕」就会变成一句空话。
     *
     * <p><b>契约表达不了的 billing_rule.rule_type</b>：{@code QuotaRuleUpsertItem}
     * 只有 {@code ruleType=BILLING/CREDIT} 这个「大类」字段，没有
     * {@code MODEL_INPUT/MODEL_OUTPUT/STT/...} 这一层。既有行沿用库里的
     * {@code rule_type}（改价不该顺带改账单口径）；新建行则必须能从 code 的
     * 约定里认出来（{@code br:<模型>:input} 这类），认不出就 1001——凭空补一个
     * {@code MODEL_INPUT} 建出来的行不参与任何计价（{@code listEffective} 按
     * {@code rule_type} 查），等于静默失效。
     */
    @Transactional
    public AdminBillingViews.QuotaRuleListView upsertRules(
            AdminBillingViews.QuotaRuleUpsertRequest request, Long adminId) {
        // reason 在 try 外声明、catch 里要用它落失败审计；初值 null 表示
        // 「连原因都没给全」——这种请求本身恰恰是最该被记下来的一种。
        String reason = null;
        // 审计里的管理员展示名必须在进入 try 之前取好：catch 块里再查库时，
        // PG 事务已经因前面的失败语句进入 aborted 状态（SQLState 25P02），
        // 任何新查询都会抛 "current transaction is aborted"，
        // 把本该是 409/400 的业务拒绝变成 500，且原本的失败原因被掩盖。
        String actorDisplayName = actorName(adminId);
        try {
            if (request == null) {
                throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
            }
            reason = AdminBillingViews.requireReason(request.reason());
            List<AdminBillingViews.QuotaRuleUpsertItem> items = request.items();
            if (items == null || items.isEmpty()) {
                throw new BizException(ErrorCode.INVALID_PARAM, "items 不能为空：一次至少提交一条规则");
            }

            // 阶段一：整体校验 + 存在性判断，一条都不写库
            List<BillingTarget> billingTargets = new ArrayList<>();
            List<CreditTarget> creditTargets = new ArrayList<>();
            for (AdminBillingViews.QuotaRuleUpsertItem item : items) {
                if (item == null) {
                    throw new BizException(ErrorCode.INVALID_PARAM, "items 里不能有 null 项");
                }
                String code = AdminBillingViews.requireText(item.code(), "code");
                String family = AdminBillingViews.requireEnum(
                        item.ruleType(), "ruleType", List.of("BILLING", "CREDIT"));
                if ("BILLING".equals(family)) {
                    BillingRule existing = billingRuleMapper.findByCode(code);
                    billingTargets.add(new BillingTarget(
                            toBillingRule(item, code, existing), existing));
                } else {
                    CreditRule existing = creditRuleMapper.findByCode(code);
                    creditTargets.add(new CreditTarget(
                            toCreditRule(item, code, existing), existing));
                }
            }

            // 阶段二：写库。新建与更新走不同分支——更新只在请求里给了的列上赋值，
            // 没给的列保持库里的原值（MyBatis-Plus 的 NOT_NULL 策略会跳过 null）。
            List<String> createdCodes = new ArrayList<>();
            List<String> updatedCodes = new ArrayList<>();
            for (BillingTarget target : billingTargets) {
                BillingRule rule = target.rule();
                if (target.isNew()) {
                    // rule_type 不在契约入参里（契约只有 BILLING/CREDIT 这个大类），
                    // 新建时必须能从 code 约定认出来，见 deriveBillingRuleType
                    rule.setRuleType(deriveBillingRuleType(rule.getCode()));
                    insertBillingRule(rule);
                    createdCodes.add(rule.getCode());
                } else {
                    // id 与 rule_type/model_id/plan_code 一律沿用库里原值：
                    // 改单价不该顺带把「这是输入价」改成「这是输出价」。
                    rule.setId(target.existing().getId());
                    rule.setRuleType(null);
                    billingRuleMapper.updateById(rule);
                    updatedCodes.add(rule.getCode());
                }
            }
            for (CreditTarget target : creditTargets) {
                CreditRule rule = target.rule();
                if (target.isNew()) {
                    insertCreditRule(rule);
                    createdCodes.add(rule.getCode());
                } else {
                    rule.setId(target.existing().getId());
                    // trigger_event 改了等于换了一条规则；允许改，但必须落在
                    // ck_credit_rule_event 的六个值内（toCreditRule 已校验）。
                    creditRuleMapper.updateById(rule);
                    updatedCodes.add(rule.getCode());
                }
            }
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("createdCodes", createdCodes);
            detail.put("updatedCodes", updatedCodes);
            detail.put("itemCount", items.size());
            adminAudit.record(null, adminId, actorDisplayName, ACTION_RULE_UPSERT, RESOURCE_RULE, null,
                    AuditLog.RESULT_SUCCESS, reason, detail);

            log.info("管理员 upsert 额度规则 created={} updated={} adminId={}",
                    createdCodes.size(), updatedCodes.size(), adminId);
            return listRules();
        } catch (BizException e) {
            // 拒绝也留痕：这不只是合规，更是把「谁在哪一刻提交了哪个非法值」留下来，
            // 否则只会看到运营反复重试而查不到原因。
            adminAudit.recordIndependent(null, adminId, actorDisplayName, ACTION_RULE_UPSERT, RESOURCE_RULE,
                    null, AuditLog.RESULT_FAILURE, reason,
                    Map.of("errorCode", e.errorCode().code(), "error", e.displayMessage()));
            throw e;
        }
    }

    // =========================================================================
    // 额度异常
    // =========================================================================

    /**
     * 异常账户分页（契约 {@code GET /admin/quota/anomalies}）。
     *
     * <p>只读、不修数据：这三类判定里有「结算不一致」，自动修意味着系统替运营
     * 决定该信谁（流水还是账户累计列），而两者不一致本身就是要人来查的信号。
     */
    public OffsetPage<AdminBillingViews.AdminQuotaAnomalyView> listAnomalies(PageQuery page) {
        long total = accountMapper.countAnomalies();
        if (total == 0) {
            return OffsetPage.empty(page.page(), page.size());
        }
        List<AdminBillingViews.AdminQuotaAnomalyView> items = new ArrayList<>();
        for (QuotaAnomalyRow row : accountMapper.listAnomalies(page.size(), page.offset())) {
            items.add(new AdminBillingViews.AdminQuotaAnomalyView(
                    row.getAccountId(),
                    row.getUserId(),
                    row.getQuotaType(),
                    row.getAnomalyType(),
                    value(row.getBalance()),
                    row.getExpected(),
                    row.getDiff(),
                    row.getDetectedAt()));
        }
        return OffsetPage.of(items, total, page.page(), page.size());
    }

    // =========================================================================
    // 内部：入参 → 实体
    // =========================================================================

    /**
     * 把请求条目落成 {@code BillingRule}。
     *
     * <p><b>新建与更新必须区别对待</b>：{@code existing == null} 时缺的列要么必填（name/unit）
     * 要么取库表默认口径（unitPrice 0、currency CNY、priority 0、status ACTIVE）；
     * 已经有行时，没给的列<b>一律留 null</b>——MyBatis-Plus 的 NOT_NULL 更新策略会跳过
     * null，库里原值才保得住。若这里也填默认值，运营只想「把单价从 0.02 改成 0.03」
     * 而没带 currency，就会顺手把 USD 套餐改成 CNY，账单口径被静默改掉。
     *
     * <p>生效区间的校验必须用「请求值覆盖后的合并结果」：只改了 {@code effectiveTo}
     * 时，{@code effectiveFrom} 在库里，只有合并后才看得出区间有没有倒挂。
     */
    private BillingRule toBillingRule(AdminBillingViews.QuotaRuleUpsertItem item, String code,
                                      BillingRule existing) {
        boolean creating = existing == null;
        BillingRule rule = new BillingRule();
        rule.setCode(code);
        rule.setName(AdminBillingViews.trimToNull(item.name()));
        if (creating) {
            AdminBillingViews.requireText(item.name(), "name");
            rule.setUnit(AdminBillingViews.requireEnum(item.unit(), "unit", AdminBillingViews.BILLING_UNITS));
            rule.setUnitPrice(item.unitPrice() == null ? BigDecimal.ZERO : item.unitPrice());
            rule.setCurrency(AdminBillingViews.trimToNull(item.currency()) == null
                    ? "CNY" : item.currency().trim().toUpperCase(Locale.ROOT));
            rule.setPriority(item.priority() == null ? 0 : item.priority());
            rule.setStatus(item.status() == null || item.status().isBlank()
                    ? BillingRule.STATUS_ACTIVE
                    : AdminBillingViews.requireEnum(item.status(), "status",
                            AdminBillingViews.RULE_STATUS));
        } else {
            rule.setUnit(item.unit() == null || item.unit().isBlank()
                    ? null
                    : AdminBillingViews.requireEnum(item.unit(), "unit", AdminBillingViews.BILLING_UNITS));
            rule.setUnitPrice(item.unitPrice());
            rule.setCurrency(AdminBillingViews.trimToNull(item.currency()) == null
                    ? null : item.currency().trim().toUpperCase(Locale.ROOT));
            rule.setPriority(item.priority());
            rule.setStatus(item.status() == null || item.status().isBlank()
                    ? null
                    : AdminBillingViews.requireEnum(item.status(), "status",
                            AdminBillingViews.RULE_STATUS));
        }
        if (item.unitPrice() != null && item.unitPrice().signum() < 0) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "unitPrice 不能为负数，实际：" + item.unitPrice(), Map.of("field", "unitPrice"));
        }
        rule.setEffectiveFrom(item.effectiveFrom());
        rule.setEffectiveTo(item.effectiveTo());
        rule.setRemark(AdminBillingViews.trimToNull(item.remark()));

        Instant mergedFrom = item.effectiveFrom() != null ? item.effectiveFrom() : existing == null ? null : existing.getEffectiveFrom();
        Instant mergedTo = item.effectiveTo() != null ? item.effectiveTo() : existing == null ? null : existing.getEffectiveTo();
        // 区间颠倒的规则会被 listEffective 永久漏掉：行在库里、接口回显 ACTIVE、
        // 计价却按别的规则走。「存进去了但不生效」是最难查的形态，提前拦。
        if (mergedFrom != null && mergedTo != null && mergedFrom.isAfter(mergedTo)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "effectiveFrom 不能晚于 effectiveTo：" + code,
                    Map.of("field", "effectiveFrom", "effectiveFrom", mergedFrom, "effectiveTo", mergedTo));
        }
        return rule;
    }

    /**
     * 把请求条目落成 {@code CreditRule}。更新语义同 {@link #toBillingRule}：
     * 没给的列留 null，由 NOT_NULL 更新策略保住库里原值。
     */
    private CreditRule toCreditRule(AdminBillingViews.QuotaRuleUpsertItem item, String code,
                                    CreditRule existing) {
        boolean creating = existing == null;
        CreditRule rule = new CreditRule();
        rule.setCode(code);
        rule.setName(AdminBillingViews.trimToNull(item.name()));
        if (creating) {
            AdminBillingViews.requireText(item.name(), "name");
            rule.setTriggerEvent(AdminBillingViews.requireEnum(
                    item.triggerEvent(), "triggerEvent", AdminBillingViews.CREDIT_TRIGGER_EVENTS));
            rule.setAmount(item.amount() == null ? 0L : item.amount());
            rule.setPeriod(item.period() == null || item.period().isBlank()
                    ? CreditRule.PERIOD_LIFETIME
                    : AdminBillingViews.requireEnum(item.period(), "period", AdminBillingViews.CREDIT_PERIODS));
            rule.setStatus(item.status() == null || item.status().isBlank()
                    ? CreditRule.STATUS_ACTIVE
                    : AdminBillingViews.requireEnum(item.status(), "status",
                            AdminBillingViews.RULE_STATUS));
        } else {
            // trigger_event 是发放触发器，改了等于换了一条规则；允许改，但必须落在
            // ck_credit_rule_event 的六个值内，否则插入/更新会被 CHECK 约束拒成 500。
            rule.setTriggerEvent(item.triggerEvent() == null || item.triggerEvent().isBlank()
                    ? null
                    : AdminBillingViews.requireEnum(item.triggerEvent(), "triggerEvent",
                            AdminBillingViews.CREDIT_TRIGGER_EVENTS));
            rule.setAmount(item.amount());
            rule.setPeriod(item.period() == null || item.period().isBlank()
                    ? null
                    : AdminBillingViews.requireEnum(item.period(), "period", AdminBillingViews.CREDIT_PERIODS));
            rule.setStatus(item.status() == null || item.status().isBlank()
                    ? null
                    : AdminBillingViews.requireEnum(item.status(), "status",
                            AdminBillingViews.RULE_STATUS));
        }
        if (item.amount() != null && item.amount() < 0) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "amount 不能为负数，实际：" + item.amount(), Map.of("field", "amount"));
        }
        rule.setMaxPerPeriod(item.maxPerPeriod());
        rule.setEffectiveFrom(item.effectiveFrom());
        rule.setEffectiveTo(item.effectiveTo());
        rule.setRemark(AdminBillingViews.trimToNull(item.remark()));

        Instant mergedFrom = item.effectiveFrom() != null ? item.effectiveFrom() : existing == null ? null : existing.getEffectiveFrom();
        Instant mergedTo = item.effectiveTo() != null ? item.effectiveTo() : existing == null ? null : existing.getEffectiveTo();
        if (mergedFrom != null && mergedTo != null && mergedFrom.isAfter(mergedTo)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "effectiveFrom 不能晚于 effectiveTo：" + code,
                    Map.of("field", "effectiveFrom", "effectiveFrom", mergedFrom, "effectiveTo", mergedTo));
        }
        return rule;
    }

    private void insertBillingRule(BillingRule rule) {
        try {
            billingRuleMapper.insert(rule);
        } catch (DuplicateKeyException e) {
            // ux_billing_rule_code (code) WHERE deleted_at IS NULL：并发下两个管理员
            // 同时新建同一个 code 时，谁后提交谁撞索引。
            throw new BizException(ErrorCode.CONFLICT,
                    "计费规则 code 已存在（并发创建）：" + rule.getCode(),
                    Map.of("code", rule.getCode()));
        }
    }

    private void insertCreditRule(CreditRule rule) {
        try {
            creditRuleMapper.insert(rule);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.CONFLICT,
                    "发放规则 code 已存在（并发创建）：" + rule.getCode(),
                    Map.of("code", rule.getCode()));
        }
    }

    /**
     * 从 code 约定推断 {@code billing_rule.rule_type}（只用于新建行）。
     *
     * <p>既有行的 code 都是 {@code br:<模型>:input} / {@code br:<模型>:output} /
     * {@code br:stt:default} / {@code br:tts:default} / {@code br:storage:default}
     * 这个形状。认不出来就报错而不是挑一个默认值——见 {@link #upsertRules} 的注释。
     */
    private static String deriveBillingRuleType(String code) {
        String lower = code.toLowerCase(Locale.ROOT);
        if (lower.endsWith(":input")) {
            return BillingRule.TYPE_MODEL_INPUT;
        }
        if (lower.endsWith(":output")) {
            return BillingRule.TYPE_MODEL_OUTPUT;
        }
        if (lower.contains(":stt")) {
            return BillingRule.TYPE_STT;
        }
        if (lower.contains(":tts")) {
            return BillingRule.TYPE_TTS;
        }
        if (lower.contains(":image")) {
            return BillingRule.TYPE_IMAGE;
        }
        if (lower.contains(":storage")) {
            return BillingRule.TYPE_STORAGE;
        }
        if (lower.contains(":subscription")) {
            return BillingRule.TYPE_SUBSCRIPTION;
        }
        throw new BizException(ErrorCode.INVALID_PARAM,
                "无法从 code 推断计费规则的计价类型，新建计费规则须沿用既有命名约定："
                        + "br:<模型>:input、br:<模型>:output、br:stt:*、br:tts:*、br:image:*、"
                        + "br:storage:*、br:subscription:*；实际 code=" + code,
                Map.of("field", "code", "code", code));
    }

    private String actorName(Long adminId) {
        if (adminId == null) {
            return null;
        }
        AppUser user = appUserMapper.findById(adminId);
        return AdminBillingViews.actorNameOf(user);
    }

    /** {@code to} 当天最后一瞬：库侧条件是 {@code <= }，用次日零点减 1 纳秒表示「含当天全部」。 */
    private static Instant endOfDay(LocalDate date) {
        return date.plusDays(1).atStartOfDay(BIZ_ZONE).toInstant().minusNanos(1L);
    }

    private static long value(Long raw) {
        return raw == null ? 0L : raw;
    }

    /** {@code priority} 可空；null 按 0 参与排序（DDL 默认也是 0）。 */
    private static int priorityOf(Integer priority) {
        return priority == null ? 0 : priority;
    }

    private static String nullSafeCode(String code) {
        return code == null ? "" : code;
    }

    /**
     * 一条待写入的计费规则 + 它对应的库中原行（{@code null} 表示要新建）。
     *
     * <p>把「原行」带进来而不是只带一个 {@code isNew} 布尔：更新分支要沿用
     * {@code rule_type}，还要拿 {@code effectiveFrom/effectiveTo} 做合并校验，
     * 这些值只查一次就够，重复 {@code findByCode} 会在并发下读到不同版本。
     */
    private record BillingTarget(BillingRule rule, BillingRule existing) {

        boolean isNew() {
            return existing == null;
        }
    }

    /** 发放规则的同类载体，语义同 {@link BillingTarget}。 */
    private record CreditTarget(CreditRule rule, CreditRule existing) {

        boolean isNew() {
            return existing == null;
        }
    }
}
