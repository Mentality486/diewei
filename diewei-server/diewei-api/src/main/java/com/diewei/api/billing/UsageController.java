package com.diewei.api.billing;

import com.diewei.api.common.Identity;
import com.diewei.application.billing.UsageByModelView;
import com.diewei.application.billing.UsageQueryService;
import com.diewei.application.billing.UsageSummaryView;
import com.diewei.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用量（契约 §usage）：按日聚合与按模型聚合。
 *
 * <p><b>两个端点都只返回计量，不返回任何正文</b>：契约明确「不返回消息内容，
 * 只给计量」。这不只是隐私姿态——{@code model_usage} 里压根没有正文列，
 * 想返回也没有，这个设计在库层就堵死了「用量页顺手展示聊天内容」的可能。
 *
 * <p><b>默认区间 30 天</b>：契约写「默认 30 天前~今天」。上线上限 366 天，
 * 因为 {@code model_usage} 按 {@code created_at} 月分区，跨一年以上的查询会扫
 * 12+ 个分区且聚合结果对用户没有意义（套餐是按月的）。超限返 1001 并给出
 * 「请按自然月逐月查询」——比静默截断好，静默截断会让用户以为「这个月没用量」。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class UsageController {

    private final UsageQueryService usageQueryService;

    /** 用量汇总（契约 {@code GET /usage/summary}）。 */
    @GetMapping("/usage/summary")
    public ApiResponse<UsageSummaryView> summary(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return ApiResponse.ok(usageQueryService.summary(
                Identity.tenantId(), Identity.userId(), from, to));
    }

    /** 按模型聚合（契约 {@code GET /usage/by-model}）。 */
    @GetMapping("/usage/by-model")
    public ApiResponse<UsageByModelView.UsageByModelListView> byModel(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return ApiResponse.ok(usageQueryService.byModel(
                Identity.tenantId(), Identity.userId(), from, to));
    }
}
