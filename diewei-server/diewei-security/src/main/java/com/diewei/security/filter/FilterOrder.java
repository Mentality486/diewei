package com.diewei.security.filter;

/**
 * 过滤器顺序常量，集中定义避免各处 {@code @Order} 数字互相踩。
 *
 * <p>顺序来自 MODULE_DESIGN §4.1：
 * <pre>
 * RequestIdFilter → CorsFilter → AdminOrUserTokenFilter
 *   → TenantContextFilter → RateLimitFilter → AuthorizationFilter → Controller
 * </pre>
 *
 * <p>相邻值留 10 的间隔，方便以后插入新过滤器时不必重排。
 */
public final class FilterOrder {

    /** 1. 请求标识（最早，保证 401 响应也带 requestId）。 */
    public static final int REQUEST_ID = 10;

    /** 2. 跨域。 */
    public static final int CORS = 20;

    /** 3. Token 解析。 */
    public static final int TOKEN = 30;

    /** 4. 租户上下文（当前与 3 合并，保留占位以便将来拆分租户校验逻辑）。 */
    public static final int TENANT_CONTEXT = 40;

    /** 5. 限流。 */
    public static final int RATE_LIMIT = 50;

    /** 6. 授权。 */
    public static final int AUTHORIZATION = 60;

    private FilterOrder() {
    }
}
