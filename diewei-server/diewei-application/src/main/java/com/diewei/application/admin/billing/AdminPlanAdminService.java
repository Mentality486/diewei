package com.diewei.application.admin.billing;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.diewei.application.admin.AdminAudit;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.billing.entity.SubscriptionPlan;
import com.diewei.domain.billing.mapper.SubscriptionPlanMapper;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.mapper.AppUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 后台「订阅套餐」服务（第 9 批）：列表、新建、局部更新。
 *
 * <p><b>契约状态与库值不同域</b>：{@code ck_plan_status} 只允许
 * {@code ACTIVE/ARCHIVED}，而契约枚举是 {@code ACTIVE/DISABLED}。
 * 入参按 {@link AdminBillingViews#dbPlanStatus} 把 {@code DISABLED} 落成
 * {@code ARCHIVED}（两者语义都是「不再对外售卖」），出口把 {@code ARCHIVED}
 * <b>原样透传</b>——改写成 {@code DISABLED} 会让运营在后台看到的与库里的真值
 * 永远差一个词，对账时无法解释。
 *
 * <p><b>{@code features} 是 JSONB，实体却用 {@code String} 承载且没挂类型处理器</b>：
 * 直接 {@code insert/updateById} 会走 {@code varchar} 绑定，PG 报
 * {@code column "features" is of type jsonb but expression is of type character varying}。
 * 因此本类的写路径分两步：先按普通列写（把 {@code features} 置 null，
 * MyBatis-Plus 的 {@code NOT_NULL} 策略会跳过该列，落库取 DDL 默认的 {@code '{}'}），
 * 再用 {@code LambdaUpdateWrapper.setSql("features = {0}::jsonb", json)} 单独补写。
 * 这样不依赖实体与 Mapper 的改造（它们不在本分片的改动范围里），
 * 也不会因为列类型而被迫放弃 {@code PATCH} 的「只改请求里出现的字段」语义。
 *
 * <p><b>创建后 {@code code} 不可改</b>（契约原文）：{@code subscription.plan_code}
 * 是历史事实，改了会让老订阅指向一个不存在的套餐。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminPlanAdminService {

    private static final String ACTION_CREATE = "admin.subscription-plan-create";
    private static final String ACTION_UPDATE = "admin.subscription-plan-update";
    private static final String RESOURCE_TYPE = "subscription_plan";

    private final SubscriptionPlanMapper planMapper;
    private final AppUserMapper appUserMapper;
    private final AdminAudit adminAudit;

    // =========================================================================
    // 列表
    // =========================================================================

    /**
     * 套餐列表（契约 {@code GET /admin/subscription-plans}，无分页）。
     *
     * <p>用 {@code listPage(null, ...)} 拉全量而不是 {@code listActive()}：
     * 后台必须看得见归档档位，否则「下架」就等于「再也无法编辑」。
     * 套餐是几十行的平台配置表，一次全量不会有性能问题。
     */
    public AdminBillingViews.PlanListView list(String status) {
        String dbStatus = status == null || status.isBlank()
                ? null
                : dbStatusOf(status);
        List<SubscriptionPlan> plans = planMapper.listPage(dbStatus, Integer.MAX_VALUE, 0L);
        List<AdminBillingViews.AdminPlanView> items = new ArrayList<>(plans.size());
        for (SubscriptionPlan plan : plans) {
            items.add(AdminBillingViews.AdminPlanView.of(plan));
        }
        return new AdminBillingViews.PlanListView(items);
    }

    // =========================================================================
    // 新建
    // =========================================================================

    /**
     * 新建套餐（契约 {@code POST /admin/subscription-plans}，成功 201）。
     *
     * <p>{@code code} 是全局唯一（{@code ux_subscription_plan_code}，
     * 部分唯一索引带 {@code WHERE deleted_at IS NULL}）。撞了抛 1006 而不是 500：
     * 「这个 code 已经有人用了」是可以直接告诉运营的信息。
     */
    @Transactional
    public AdminBillingViews.AdminPlanView create(AdminBillingViews.PlanUpsertRequest request, Long adminId) {
        if (request == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        // reason/code 在 try 外声明，catch 里要用它们落失败审计；初值 null 表示
        // 「连原因都没给全」——这种请求本身恰恰是最该被记下来的一种。
        String reason = null;
        String code = null;
        // 审计里的管理员展示名必须在进入 try 之前取好：catch 块里再查库时，
        // PG 事务已经因前面的失败语句进入 aborted 状态（SQLState 25P02），
        // 任何新查询都会抛 "current transaction is aborted"，
        // 把本该是 409/400 的业务拒绝变成 500，且原本的失败原因被掩盖。
        String actorDisplayName = actorName(adminId);
        try {
            reason = AdminBillingViews.requireReason(request.reason());
            code = AdminBillingViews.requireText(request.code(), "code");
            String name = AdminBillingViews.requireText(request.name(), "name");
            Integer tier = AdminBillingViews.parseTier(request.tier());

            SubscriptionPlan entity = new SubscriptionPlan();
            entity.setCode(code);
            entity.setName(name);
            entity.setTier(tier == null ? 0 : tier);
            entity.setPriceMonthly(nonNegative(request.priceMonthly(), "priceMonthly", BigDecimal.ZERO));
            entity.setPriceYearly(nonNegative(request.priceYearly(), "priceYearly", BigDecimal.ZERO));
            entity.setCurrency(currencyOf(request.currency()));
            entity.setMonthlyTokenQuota(nonNegative(request.monthlyTokenQuota(), "monthlyTokenQuota", 0L));
            entity.setStorageQuotaBytes(nonNegative(request.storageQuotaBytes(), "storageQuotaBytes", 0L));
            entity.setKnowledgeDocLimit(nonNegative(request.knowledgeDocLimit(), "knowledgeDocLimit", 0));
            entity.setAgentLimit(nonNegative(request.agentLimit(), "agentLimit", 1));
            String dbStatus = AdminBillingViews.dbPlanStatus(request.status());
            entity.setStatus(dbStatus == null ? "ACTIVE" : dbStatus);
            entity.setSortOrder(request.sortOrder() == null ? 0 : request.sortOrder());
            // 置 null 让 MyBatis-Plus 的 NOT_NULL 策略跳过该列，取 DDL 默认 '{}'；
            // 真正的 features 在下面用 ::jsonb 显式写（见类注释）
            entity.setFeatures(null);
            planMapper.insert(entity);

            String featuresJson = AdminBillingViews.featuresJson(request.features());
            if (featuresJson != null) {
                writeFeatures(entity.getId(), featuresJson);
            }

            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("code", code);
            detail.put("tier", entity.getTier());
            detail.put("priceMonthly", entity.getPriceMonthly());
            detail.put("status", entity.getStatus());
            if (request.features() != null) {
                detail.put("featureKeys", new ArrayList<>(request.features().keySet()));
            }
            adminAudit.record(null, adminId, actorDisplayName, ACTION_CREATE, RESOURCE_TYPE,
                    entity.getId(), AuditLog.RESULT_SUCCESS, reason, detail);

            log.info("管理员新建套餐 id={} code={} tier={} status={} adminId={}",
                    entity.getId(), code, entity.getTier(), entity.getStatus(), adminId);
            return reloadView(entity.getId());
        } catch (DuplicateKeyException e) {
            adminAudit.recordIndependent(null, adminId, actorDisplayName, ACTION_CREATE, RESOURCE_TYPE,
                    null, AuditLog.RESULT_FAILURE, reason,
                    failureDetail(code, ErrorCode.CONFLICT.code(), "code 已存在"));
            throw new BizException(ErrorCode.CONFLICT,
                    "套餐 code 已存在：" + code, Map.of("code", code));
        } catch (BizException e) {
            // 参数不合法（如价格负数、status 非法）同样要留痕：运营反复提交同一个
            // 非法值却查不到原因，是后台最常见的支持工单。失败审计必须 REQUIRES_NEW，
            // 否则它会跟着本方法的事务一起回滚。
            adminAudit.recordIndependent(null, adminId, actorDisplayName, ACTION_CREATE, RESOURCE_TYPE,
                    null, AuditLog.RESULT_FAILURE, reason,
                    failureDetail(code, e.errorCode().code(), e.displayMessage()));
            throw e;
        }
    }

    // =========================================================================
    // 局部更新
    // =========================================================================

    /**
     * 局部更新套餐（契约 {@code PATCH /admin/subscription-plans/{id}}）。
     *
     * <p><b>只覆盖请求里出现的字段</b>（{@code PlanUpsertRequest} 除 {@code reason}
     * 外全部可空）。{@code code} 传入即忽略（契约：创建后不可改）。
     *
     * <p>改价格只影响新订阅，不回算已有订阅——订阅的金额事实在支付流水里，
     * 不在套餐行上。审计里记下新旧价格，便于解释「同一天两个价格」。
     */
    @Transactional
    public AdminBillingViews.AdminPlanView patch(Long id, AdminBillingViews.PlanUpsertRequest request, Long adminId) {
        if (id == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "套餐 id 不能为空");
        }
        if (request == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        // reason 在 try 外声明、catch 里要用它落失败审计；初值 null 表示
        // 「连原因都没给全」——这种请求本身恰恰是最该被记下来的一种。
        String reason = null;
        // 审计里的管理员展示名必须在进入 try 之前取好：catch 块里再查库时，
        // PG 事务已经因前面的失败语句进入 aborted 状态（SQLState 25P02），
        // 任何新查询都会抛 "current transaction is aborted"，
        // 把本该是 409/400 的业务拒绝变成 500，且原本的失败原因被掩盖。
        String actorDisplayName = actorName(adminId);
        try {
            return doPatch(id, request, adminId, reason = AdminBillingViews.requireReason(request.reason()));
        } catch (BizException e) {
            // 拒绝也留痕：本方法在 @Transactional 里，异常会把同一事务内写入的审计行
            // 一起回滚，所以失败审计必须走 REQUIRES_NEW 的 recordIndependent。
            adminAudit.recordIndependent(null, adminId, actorDisplayName, ACTION_UPDATE, RESOURCE_TYPE,
                    id, AuditLog.RESULT_FAILURE, reason,
                    failureDetail(null, e.errorCode().code(), e.displayMessage()));
            throw e;
        }
    }

    /** {@link #patch} 的主体：校验与写库（失败审计由调用方在事务外落下）。 */
    private AdminBillingViews.AdminPlanView doPatch(Long id, AdminBillingViews.PlanUpsertRequest request,
                                                    Long adminId, String reason) {
        SubscriptionPlan existing = planMapper.selectById(id);
        if (existing == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "套餐不存在：" + id, Map.of("id", id));
        }

        SubscriptionPlan update = new SubscriptionPlan();
        update.setId(id);
        // code 不可改：不赋值即不更新（NOT_NULL 策略），传进来的值直接忽略
        if (request.name() != null) {
            update.setName(AdminBillingViews.requireText(request.name(), "name"));
        }
        if (request.tier() != null) {
            Integer tier = AdminBillingViews.parseTier(request.tier());
            if (tier == null) {
                // 显式传了 tier 但是空白串：不能当成「没改」，否则运营以为改了档位、
                // 库里其实一动没动，而审计里还记着这次调用。
                throw new BizException(ErrorCode.INVALID_PARAM,
                        "tier 不能为空白字符串，实际：" + request.tier(), Map.of("field", "tier"));
            }
            update.setTier(tier);
        }
        if (request.priceMonthly() != null) {
            update.setPriceMonthly(nonNegative(request.priceMonthly(), "priceMonthly", BigDecimal.ZERO));
        }
        if (request.priceYearly() != null) {
            update.setPriceYearly(nonNegative(request.priceYearly(), "priceYearly", BigDecimal.ZERO));
        }
        if (request.currency() != null) {
            // currencyOf 对空白串回落 "CNY"：那在「新建」时是合理默认，在「局部更新」
            // 里却会把 USD 套餐静默改回 CNY。所以这里显式拒绝空白串。
            String currency = AdminBillingViews.trimToNull(request.currency());
            if (currency == null) {
                throw new BizException(ErrorCode.INVALID_PARAM,
                        "currency 不能为空白字符串", Map.of("field", "currency"));
            }
            update.setCurrency(currency.toUpperCase(Locale.ROOT));
        }
        if (request.monthlyTokenQuota() != null) {
            update.setMonthlyTokenQuota(nonNegative(request.monthlyTokenQuota(), "monthlyTokenQuota", 0L));
        }
        if (request.storageQuotaBytes() != null) {
            update.setStorageQuotaBytes(nonNegative(request.storageQuotaBytes(), "storageQuotaBytes", 0L));
        }
        if (request.knowledgeDocLimit() != null) {
            update.setKnowledgeDocLimit(nonNegative(request.knowledgeDocLimit(), "knowledgeDocLimit", 0));
        }
        if (request.agentLimit() != null) {
            update.setAgentLimit(nonNegative(request.agentLimit(), "agentLimit", 1));
        }
        if (request.status() != null) {
            update.setStatus(dbStatusOf(request.status()));
        }
        if (request.sortOrder() != null) {
            update.setSortOrder(request.sortOrder());
        }
        // 只带 reason、一个字段都没给的 PATCH 是合法的空操作，但 updateById 在没有
        // 任何非空列时会生成 `UPDATE subscription_plan  WHERE id = ?`（SET 子句为空），
        // PostgreSQL 直接报语法错。这种情况只写审计、不动库。
        boolean hasColumnChange = update.getName() != null || update.getTier() != null
                || update.getPriceMonthly() != null || update.getPriceYearly() != null
                || update.getCurrency() != null || update.getMonthlyTokenQuota() != null
                || update.getStorageQuotaBytes() != null || update.getKnowledgeDocLimit() != null
                || update.getAgentLimit() != null || update.getStatus() != null
                || update.getSortOrder() != null;
        if (hasColumnChange) {
            planMapper.updateById(update);
        }

        String featuresJson = AdminBillingViews.featuresJson(request.features());
        if (featuresJson != null) {
            writeFeatures(id, featuresJson);
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", existing.getCode());
        detail.put("oldPriceMonthly", existing.getPriceMonthly());
        detail.put("newPriceMonthly", request.priceMonthly() == null
                ? existing.getPriceMonthly() : update.getPriceMonthly());
        detail.put("oldStatus", existing.getStatus());
        detail.put("newStatus", request.status() == null
                ? existing.getStatus() : update.getStatus());
        adminAudit.record(null, adminId, actorName(adminId), ACTION_UPDATE, RESOURCE_TYPE, id,
                AuditLog.RESULT_SUCCESS, reason, detail);

        log.info("管理员更新套餐 id={} code={} adminId={} reason={}",
                id, existing.getCode(), adminId, reason);
        return reloadView(id);
    }

    // =========================================================================
    // 内部
    // =========================================================================

    /**
     * 显式写 {@code features}（JSONB）。
     *
     * <p>为什么必须带 {@code ::jsonb}：JDBC 把 {@code String} 按 {@code varchar} 绑定，
     * PG 不会为 {@code jsonb} 列做隐式转换，直接报类型不匹配。
     */
    private void writeFeatures(Long id, String json) {
        LambdaUpdateWrapper<SubscriptionPlan> wrapper = new LambdaUpdateWrapper<>();
        wrapper.eq(SubscriptionPlan::getId, id)
                .setSql("features = {0}::jsonb", json);
        planMapper.update(null, wrapper);
    }

    private AdminBillingViews.AdminPlanView reloadView(Long id) {
        SubscriptionPlan reloaded = planMapper.selectById(id);
        if (reloaded == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "套餐不存在：" + id, Map.of("id", id));
        }
        return AdminBillingViews.AdminPlanView.of(reloaded);
    }

    private static String dbStatusOf(String apiStatus) {
        return AdminBillingViews.dbPlanStatus(apiStatus);
    }

    /**
     * 失败审计的 detail。
     *
     * <p>不能用 {@code Map.of(...)} 直接拼：{@code code} 在「reason 就没通过校验」
     * 的那条路径上还是 null，而 {@code Map.of} 遇到 null 值会抛
     * {@code NullPointerException}——失败审计自己炸掉，2012 会变成 500。
     */
    private static Map<String, Object> failureDetail(String code, String errorCode, String error) {
        Map<String, Object> detail = new LinkedHashMap<>();
        if (code != null) {
            detail.put("code", code);
        }
        detail.put("errorCode", errorCode);
        if (error != null) {
            detail.put("error", error);
        }
        return detail;
    }

    private static String currencyOf(String currency) {
        String v = AdminBillingViews.trimToNull(currency);
        return v == null ? "CNY" : v.toUpperCase(Locale.ROOT);
    }

    private static BigDecimal nonNegative(BigDecimal value, String field, BigDecimal fallback) {
        if (value == null) {
            return fallback;
        }
        if (value.signum() < 0) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    field + " 不能为负数，实际：" + value, Map.of("field", field));
        }
        return value;
    }

    private static long nonNegative(Long value, String field, long fallback) {
        if (value == null) {
            return fallback;
        }
        if (value < 0) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    field + " 不能为负数，实际：" + value, Map.of("field", field));
        }
        return value;
    }

    private static int nonNegative(Integer value, String field, int fallback) {
        if (value == null) {
            return fallback;
        }
        if (value < 0) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    field + " 不能为负数，实际：" + value, Map.of("field", field));
        }
        return value;
    }

    private String actorName(Long adminId) {
        if (adminId == null) {
            return null;
        }
        AppUser user = appUserMapper.findById(adminId);
        return AdminBillingViews.actorNameOf(user);
    }
}
