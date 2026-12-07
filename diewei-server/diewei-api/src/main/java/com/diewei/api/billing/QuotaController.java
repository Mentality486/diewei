package com.diewei.api.billing;

import com.diewei.api.common.Identity;
import com.diewei.application.billing.QuotaQueryService;
import com.diewei.application.billing.QuotaSummaryView;
import com.diewei.application.billing.QuotaTransactionListView;
import com.diewei.application.billing.QuotaTransactionView;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.CursorPage;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 额度（契约 §quota）：我的额度、额度流水。
 *
 * <p><b>为什么额度与订阅是两个控制器</b>：额度是「还能用多少」（每次对话都读），
 * 订阅是「买了什么」（改套餐时才看）。前者是高频只读，将来要加缓存与实时刷新；
 * 后者涉及幂等与支付意向，写入路径复杂。放在一个类里会让「只读」与「有副作用」
 * 两种心智混在一起。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class QuotaController {

    private final QuotaQueryService quotaQueryService;

    /** 我的额度（契约 {@code GET /quota}）。 */
    @GetMapping("/quota")
    public ApiResponse<QuotaSummaryView> summary() {
        return ApiResponse.ok(quotaQueryService.summary(Identity.tenantId(), Identity.userId()));
    }

    /**
     * 额度流水（契约 {@code GET /quota/transactions}）。
     *
     * <p>{@code quotaType} 不传表示不过滤（契约标注 optional）；传了非法值返 1001 而不是
     * 静默返回空页——空页会让用户以为「没有流水」，而真相是他的筛选词写错了。
     */
    @GetMapping("/quota/transactions")
    public ApiResponse<QuotaTransactionListView> transactions(
            @RequestParam(required = false) String quotaType,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit) {
        CursorPage<QuotaTransactionView> page = quotaQueryService.transactions(
                Identity.tenantId(), Identity.userId(), quotaType, cursor, limit);
        return ApiResponse.ok(new QuotaTransactionListView(
                page.items(), page.nextCursor(), page.hasMore()));
    }
}
