package com.diewei.common.api;

/**
 * 客户端地址与 User-Agent 的解析工具。
 *
 * <p>抽出来是因为有两个读者：限流过滤器（按 IP 计数）与来源记录过滤器（写进会话行）。
 * 两边各写一份的后果不是"重复代码"，而是<b>两处对同一请求算出不同的 IP</b>——
 * 用户被限流时客服看到的是另一个地址，排查会走进死胡同。
 */
public final class ClientAddresses {

    /** {@code user_session.user_agent} 的列宽（V8），超长必须截断，否则 PG 报 value too long。 */
    public static final int USER_AGENT_MAX = 512;

    /**
     * 地址解析不出来时的占位值。
     *
     * <p>限流需要它（{@code "ip:unknown"} 好歹是个键），但写库时<b>必须</b>换成 NULL：
     * {@code user_session.ip_address} 是 INET 列，字符串 {@code "unknown"} 会被 PG 拒成
     * SQL 语法错误，整条会话插入都会失败——为了记一条来源，把登录也搞挂了。
     */
    public static final String UNKNOWN = "unknown";

    private ClientAddresses() {
    }

    /**
     * 解析客户端 IP。
     *
     * <p>{@code trustForwarded=false}（默认）时只信 {@code remoteAddr}：
     * 这两个头客户端可以随便写，默认信任等于允许攻击者为每一次请求伪造一个新地址，
     * 所有按 IP 计数的策略立即失效——而且<b>失效得很安静</b>，接口看起来还在限流。
     *
     * <p>只有确实部署在会覆写该头的反向代理之后才把开关打开。
     * {@code X-Forwarded-For} 取最左段：那是原始客户端，右侧是逐跳追加的代理地址。
     *
     * @return 永不为 null；两者都拿不到时返回 {@code "unknown"}
     */
    public static String resolve(String remoteAddr, String forwardedFor, String realIp,
                                 boolean trustForwarded) {
        if (trustForwarded) {
            String first = firstHop(forwardedFor);
            if (first != null) {
                return first;
            }
            String real = trimToNull(realIp);
            if (real != null) {
                return real;
            }
        }
        String direct = trimToNull(remoteAddr);
        return direct != null ? direct : UNKNOWN;
    }

    /**
     * 截断 User-Agent 到列宽以内。
     *
     * <p>按字符截断而非字节：PG 的 {@code VARCHAR(512)} 单位是字符，按字节切会把
     * 一个多字节字符劈成半个，写库时直接报编码错误。
     */
    public static String truncateUserAgent(String userAgent) {
        String value = trimToNull(userAgent);
        if (value == null) {
            return null;
        }
        return value.length() <= USER_AGENT_MAX ? value : value.substring(0, USER_AGENT_MAX);
    }

    private static String firstHop(String forwardedFor) {
        String value = trimToNull(forwardedFor);
        if (value == null) {
            return null;
        }
        int comma = value.indexOf(',');
        String first = (comma < 0) ? value : value.substring(0, comma);
        return trimToNull(first);
    }

    private static String trimToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.strip();
    }
}
