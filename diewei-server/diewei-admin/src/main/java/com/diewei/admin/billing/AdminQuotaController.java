package com.diewei.admin.billing;

import com.diewei.application.admin.billing.AdminBillingViews;
import com.diewei.application.admin.billing.AdminQuotaService;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.OffsetPage;
import com.diewei.common.api.PageQuery;
import com.diewei.common.context.TenantContext;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台「额度」接口（第 9 批）：账户、流水、计费规则、异常账户。
 *
 * <p><b>四个端点合在一个控制器</b>：它们共用 {@code quota:read}/{@code quota:write}
 * 两个权限码，且都是「额度」这一个领域对象的四个切面。拆开只会让权限注解
 * 分散在四个文件里，改一次权限口径要改四处。
 *
 * <p><b>这里只有查询 + 一条配置写入（规则）</b>：真正的额度调整
 * （给某个用户加/扣额度）会直接改变用户的可用余额，需要幂等键与二次确认，
 * 在 {@code /admin/users/{id}/quota/adjust} 上单独实现，与「改计价规则」分开——
 * 规则影响的是「以后怎么算」，调整影响的是「这个账户现在有多少」，
 * 混在一个入口里会让审计日志无法区分这两类完全不同的事故。
 */
@RestController
@RequestMapping("/api/v1/admin/quota")
@RequiredArgsConstructor
public class AdminQuotaController {

    private final AdminQuotaService quotaService;

    /**
     * 额度账户分页（契约 {@code GET /admin/quota/accounts}）。
     *
     * <p>{@code lowBalance=true} 只看余额不足一成总授予的账户
     * （口径在 Mapper 的 SQL 里，不在这里算，否则「列表」与「总数」会算成两套）。
     */
    @GetMapping("/accounts")
    @RequirePermission(PermissionCode.QUOTA_READ)
    public ApiResponse<OffsetPage<AdminBillingViews.AdminQuotaAccountView>> accounts(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String quotaType,
            @RequestParam(required = false) Boolean lowBalance,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(quotaService.listAccounts(
                userId, quotaType, lowBalance, PageQuery.of(page, size)));
    }

    /**
     * 额度流水分页（契约 {@code GET /admin/quota/transactions}）。
     *
     * <p>{@code from}/{@code to} 是 {@code yyyy-MM-dd} 的<b>业务日期</b>（按东八区切日），
     * 不是时间戳：运营查账时说的是「12 月 7 号这天」，而库里 {@code created_at} 是 UTC。
     * 转换在服务层做，控制器保持与契约同形。
     *
     * <p>{@code txType} 走契约七值（{@code ADMIN_ADJUST} 是运营调整的出口名），
     * 服务层负责与库里的 {@code ADJUST} 互转。
     */
    @GetMapping("/transactions")
    @RequirePermission(PermissionCode.QUOTA_READ)
    public ApiResponse<OffsetPage<AdminBillingViews.AdminQuotaTransactionView>> transactions(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String txType,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(quotaService.listTransactions(
                userId, txType, from, to, PageQuery.of(page, size)));
    }

    /**
     * 计费与赠送规则（契约 {@code GET /admin/quota/rules}）。
     *
     * <p>一次返回两张表的全量：{@code billing_rule}（按用量计价）与
     * {@code credit_rule}（注册赠送等）。契约把它设计成不分页的
     * {@code items}，因为这是平台级配置，总量是几十行；分页反而会让
     * 「改规则」这个动作要跨页挑条目。
     */
    @GetMapping("/rules")
    @RequirePermission(PermissionCode.QUOTA_READ)
    public ApiResponse<AdminBillingViews.QuotaRuleListView> rules() {
        return ApiResponse.ok(quotaService.listRules());
    }

    /**
     * 按 code 批量 upsert 规则（契约 {@code PUT /admin/quota/rules}）。
     *
     * <p>为什么是 {@code PUT} 而不是 {@code PATCH}：契约把它定义成
     * 「按 code 全量覆盖 + 幂等」，重复提交同一份 body 结果一致。
     * 这里不做「先删后建」——删掉再建会换主键，历史审计里指向旧 id 的记录
     * 就断了线。
     *
     * <p>{@code reason} 必填（≥5 字），不足抛 2012：规则直接决定扣多少额度，
     * 没有原因的调价事后无法追责。
     */
    @PutMapping("/rules")
    @RequirePermission(PermissionCode.QUOTA_WRITE)
    public ApiResponse<AdminBillingViews.QuotaRuleListView> upsertRules(
            @RequestBody AdminBillingViews.QuotaRuleUpsertRequest request) {
        return ApiResponse.ok(quotaService.upsertRules(request, TenantContext.require().userId()));
    }

    /**
     * 额度异常账户（契约 {@code GET /admin/quota/anomalies}）。
     *
     * <p>三类判定（负余额 / 超额授予 / 结算不一致）都在 Mapper 的一条 SQL 里，
     * 与 {@code /accounts} 共用同一份表数据。本端点<b>只读</b>：
     * 发现异常后要不要修是人工决策，接口自动「修数据」会把真实的账目问题抹掉。
     */
    @GetMapping("/anomalies")
    @RequirePermission(PermissionCode.QUOTA_READ)
    public ApiResponse<OffsetPage<AdminBillingViews.AdminQuotaAnomalyView>> anomalies(
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(quotaService.listAnomalies(PageQuery.of(page, size)));
    }
}
