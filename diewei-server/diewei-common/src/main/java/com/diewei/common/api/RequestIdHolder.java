package com.diewei.common.api;

import org.slf4j.MDC;

/**
 * 请求标识holder：把 {@code request_id} 读写收敛到一处，避免各处写死 MDC key。
 *
 * <p>写入方：{@code RequestIdFilter}（入站生成/透传）与 {@code diewei-worker} 的消费入口。
 * 读取方：{@code ApiResponse}、日志格式、{@code audit_log} 与 {@code model_usage} 落库。
 *
 * <p>为什么用 {@link MDC} 而不是自己的 ThreadLocal：日志 pattern 里直接写 {@code %X{requestId}}
 * 就能带上，不必在每处 log 调用手工传参。虚拟线程下 MDC 是逐线程的，不会串号。
 */
public final class RequestIdHolder {

    /** MDC 与 HTTP 头共用的键名。 */
    public static final String KEY = "requestId";

    /** 入站请求头名（网关或客户端可透传，缺失则服务端生成）。 */
    public static final String HEADER = "X-Request-Id";

    private RequestIdHolder() {
    }

    /** 写入当前请求标识；传 {@code null} 等价于清除。 */
    public static void set(String requestId) {
        if (requestId == null) {
            MDC.remove(KEY);
        } else {
            MDC.put(KEY, requestId);
        }
    }

    /**
     * 读取当前请求标识。
     *
     * @return 当前 {@code requestId}；无上下文时返回空串而不是 {@code null}，
     *         避免响应体出现 {@code null} 让客户端解析分支变多。
     */
    public static String current() {
        String id = MDC.get(KEY);
        return id == null ? "" : id;
    }

    /** 清理，必须在 {@code finally} 中调用（与 {@code TenantContext.clear()} 同址）。 */
    public static void clear() {
        MDC.remove(KEY);
    }
}
