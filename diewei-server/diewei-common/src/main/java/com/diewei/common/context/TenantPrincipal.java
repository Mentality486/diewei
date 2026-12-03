package com.diewei.common.context;

/**
 * 当前请求的租户与用户身份。
 *
 * <p>字段全部来自已验签的 Token，<b>绝不</b>从请求参数或请求体取（AGENTS §6 安全红线 3）。
 *
 * @param tenantId  租户 ID；管理员为 {@code null}
 * @param userId    用户 ID
 * @param agentIdHint 客户端声称的当前 Agent，仅作提示，服务端必须再校验归属
 * @param deviceId  设备标识；Web 后台为 {@code null}
 * @param requestId 请求标识，冗余一份便于落库时不再读 MDC
 */
public record TenantPrincipal(
        Long tenantId,
        Long userId,
        Long agentIdHint,
        String deviceId,
        String requestId
) {

    /** 构造端用户身份（必有租户）。 */
    public static TenantPrincipal ofUser(Long tenantId, Long userId, String deviceId, String requestId) {
        return new TenantPrincipal(tenantId, userId, null, deviceId, requestId);
    }

    /** 构造管理员身份（无租户）。 */
    public static TenantPrincipal ofAdmin(Long userId, String requestId) {
        return new TenantPrincipal(null, userId, null, null, requestId);
    }

    /** 是否为管理员身份。 */
    public boolean isAdmin() {
        return tenantId == null;
    }
}
