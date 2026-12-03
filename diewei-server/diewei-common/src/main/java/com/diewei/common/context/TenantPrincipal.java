package com.diewei.common.context;

/**
 * 当前请求的租户与用户身份。
 *
 * <p>字段全部来自已验签的 Token，<b>绝不</b>从请求参数或请求体取（AGENTS §6 安全红线 3）。
 *
 * @param tenantId  租户 ID；管理员为 {@code null}
 * @param userId    用户 ID
 * @param agentIdHint 客户端声称的当前 Agent，仅作提示，服务端必须再校验归属
 * @param deviceId  设备指纹（客户端串）；Web 后台为 {@code null}
 * @param sessionId 当前 access token 所属的会话 ID；改密时用于「保留当前会话」，
 *                  没有它就只能把当前会话也踢掉，用户改完密码立刻被登出
 * @param requestId 请求标识，冗余一份便于落库时不再读 MDC
 */
public record TenantPrincipal(
        Long tenantId,
        Long userId,
        Long agentIdHint,
        String deviceId,
        String sessionId,
        String requestId
) {

    /** 构造端用户身份（必有租户）。 */
    public static TenantPrincipal ofUser(Long tenantId, Long userId, String deviceId,
                                         String sessionId, String requestId) {
        return new TenantPrincipal(tenantId, userId, null, deviceId, sessionId, requestId);
    }

    /**
     * 构造管理员身份（无租户、{@code deviceId} 为 {@code null}）。
     *
     * <p>管理员也有会话（后台 access token 15 分钟、refresh 8 小时），
     * 所以 {@code sessionId} 照样要带上——改密时同样需要「保留当前会话」。
     */
    public static TenantPrincipal ofAdmin(Long userId, String sessionId, String requestId) {
        return new TenantPrincipal(null, userId, null, null, sessionId, requestId);
    }

    /** 是否为管理员身份。 */
    public boolean isAdmin() {
        return tenantId == null;
    }

    /**
     * 会话 ID 转为长整型。
     *
     * <p>JWT 里的 {@code sid} 是字符串，这里做一次解析；解析不出说明令牌被篡改过
     * （签名对但载荷不合规只可能来自我们自己的签发 bug），返回 {@code null} 让调用方
     * 退化成「不保留当前会话」，而不是抛异常把一次改密变成 500。
     */
    public Long sessionIdAsLong() {
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(sessionId);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
