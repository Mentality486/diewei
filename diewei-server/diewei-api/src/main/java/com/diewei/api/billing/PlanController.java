package com.diewei.api.billing;

import com.diewei.application.billing.PlanService;
import com.diewei.application.billing.PlanView;
import com.diewei.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 套餐目录（契约 {@code GET /plans}）。
 *
 * <p><b>这是全平台唯一的公开业务接口</b>（{@code auth: NONE}）：落地页、App 内套餐页、
 * 支付前的比价页都要在未登录状态下列套餐。它因此被加进
 * {@code AdminOrUserTokenFilter.PUBLIC_PATHS}——白名单语义是「漏加一个即 401」，
 * 加进来之后仍然可以带 Token 访问（公开路径上无效 Token 会被忽略当作未登录，
 * 不会 401），所以同一个接口既能给未登录的落地页用，也能给已登录的 App 用。
 *
 * <p><b>为什么不在响应里带「当前用户是否已订阅该套餐」</b>：公开接口拿不到身份，
 * 混进登录态相关的字段会让缓存与压测都变复杂。客户端用 {@code GET /subscription}
 * 单独取自己的订阅，两份数据在前端合并。
 *
 * <p><b>为什么不返回下架套餐</b>：{@code SubscriptionPlanMapper#listActive}
 * 只取 {@code status='ACTIVE'}。下架套餐的历史订阅仍然有效（订阅行里存了
 * {@code plan_code} 快照），但它不该出现在「可以买什么」的列表里。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class PlanController {

    private final PlanService planService;

    /** 套餐列表（契约 {@code GET /plans}）。 */
    @GetMapping("/plans")
    public ApiResponse<PlanView.PlanListView> list() {
        return ApiResponse.ok(planService.list());
    }
}
