package com.diewei.api.common;

import com.diewei.common.context.TenantContext;
import com.diewei.common.context.TenantPrincipal;

/**
 * 取当前请求身份。
 *
 * <p>为什么不直接在 controller 里写 {@code TenantContext.require().userId()}：
 * 需要 sessionId 的场景（改密保留当前会话、会话列表标记 current）要把它解析成 Long，
 * 而解析失败时的处置（视为「不保留 / 不标记」而不是 500）每处都要重复一遍。
 * 收在一个地方，将来改判定只改这里。
 *
 * <p>取不到身份一律由 {@code AuthorizationFilter} 提前拦掉（401），
 * 所以这里不做 null 判空——真到了这里还没有身份，说明过滤器链被改错了，
 * 应当让它抛出来而不是静默放行。
 */
public final class Identity {

    private Identity() {
    }

    /** 当前租户 id；管理员上下文为 null（由 {@code TenantContext.tenantId()} 抛 403 兜住）。 */
    public static Long tenantId() {
        return TenantContext.tenantId();
    }

    /** 当前用户 id。 */
    public static Long userId() {
        return TenantContext.require().userId();
    }

    /** 当前会话 id，解析不出来时为 null。 */
    public static Long sessionId() {
        TenantPrincipal principal = TenantContext.require();
        return principal.sessionIdAsLong();
    }

    /** 当前设备指纹（access token 的 {@code did}），可能为 null。 */
    public static String deviceFingerprint() {
        return TenantContext.require().deviceId();
    }
}
