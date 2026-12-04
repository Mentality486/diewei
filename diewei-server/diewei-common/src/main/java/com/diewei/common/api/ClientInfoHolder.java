package com.diewei.common.api;

/**
 * 客户端来源信息（IP 与 User-Agent）的请求级上下文。
 *
 * <p>为什么用 ThreadLocal 而不是让调用方逐层传参：真正需要它的地方在很深处
 * （{@code AuthService} 建会话行时），中间隔了 controller 与应用服务两层，
 * 每层都加两个参数只为把它们送到最后一步，会让所有签名都被这两个"顺路"字段污染。
 *
 * <p>为什么放在 {@code common}：{@code diewei-application} 故意不依赖 spring-web，
 * 应用层拿不到 {@code HttpServletRequest}。由 security 模块的过滤器填入，
 * 应用层只读字符串——这样"谁能拿到原始请求"这件事仍然只发生在 web 层。
 *
 * <p>归属：过滤器在 {@code finally} 里必须 {@link #clear()}。
 * 线程池复用会让上一位访客的 IP 出现在下一位的审计记录里，这是最坏的一种串号。
 */
public final class ClientInfoHolder {

    private static final ThreadLocal<String> IP = new ThreadLocal<>();
    private static final ThreadLocal<String> USER_AGENT = new ThreadLocal<>();

    private ClientInfoHolder() {
    }

    /**
     * 写入本次请求的客户端信息。
     *
     * @param ip        已解析出真实客户端的 IP 字符串，允许 null
     * @param userAgent 原始 User-Agent，超长会被截断，允许 null
     */
    public static void set(String ip, String userAgent) {
        IP.set(blankToNull(ip));
        USER_AGENT.set(ClientAddresses.truncateUserAgent(userAgent));
    }

    /** 本次请求的客户端 IP；未设置时返回 null（不是空串，便于直接落库为 NULL）。 */
    public static String ip() {
        return IP.get();
    }

    /** 本次请求的 User-Agent（已截断）；未设置时返回 null。 */
    public static String userAgent() {
        return USER_AGENT.get();
    }

    /** 清理。必须在过滤器 finally 中调用。 */
    public static void clear() {
        IP.remove();
        USER_AGENT.remove();
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.strip();
    }
}
