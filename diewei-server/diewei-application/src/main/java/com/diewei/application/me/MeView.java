package com.diewei.application.me;

import com.diewei.application.auth.UserView;
import com.diewei.application.billing.QuotaSummaryView;
import com.diewei.application.billing.SubscriptionView;

/**
 * {@code GET /api/v1/me} 的聚合结果（对应契约 {@code MeResponse}）。
 *
 * <p>契约要求一次返回账号、资料、设置、额度摘要、订阅（API_SPEC §3.2.1）：
 * App 启动时要靠这一个请求把首页撑起来，分五个接口取会让冷启动多出四轮往返。
 *
 * <p>{@code quota} 与 {@code subscription} 可为 {@code null}：
 * 新用户没订阅、额度账户若因运营操作缺失，也应当能正常渲染首页。
 */
public record MeView(UserView user,
                     ProfileView profile,
                     SettingView settings,
                     QuotaSummaryView quota,
                     SubscriptionView subscription) {
}
