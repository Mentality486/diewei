package com.diewei.application.admin.auth;

import com.diewei.common.util.Emails;
import com.diewei.domain.user.entity.AppUser;

import java.time.Instant;
import java.util.List;

/**
 * 后台认证与管理员的请求/响应视图（契约 §A-100 / §A-101）。
 *
 * <p><b>为什么这些 record 放在 application 层而不是 {@code com.diewei.admin} 下</b>：
 * 后台的响应体是「服务编排的结果」，不是控制器的私货——{@code AdminAccountDto} 既要出现在
 * 列表里也要出现在创建/更新的响应里，放在控制器包里就得让控制器反过来被服务依赖。
 * 统一放这里，控制器只剩一行转发。
 *
 * <p><b>安全硬约束</b>：{@code AdminAccountDto} 的 {@code email} 只返回脱敏值，
 * 密码哈希与 {@code totp_secret} <b>根本没有字段可以承载</b>——不是「记得不要填」，
 * 而是「填不进去」。
 */
public final class AdminAuthViews {

    private AdminAuthViews() {
    }

    /** 登录请求。{@code totpCode} 是否必填取决于该管理员的 {@code totp_enabled}。 */
    public record AdminLoginRequest(String username, String password, String totpCode) {
    }

    /**
     * 登录响应。
     *
     * <p>与端用户的 {@code LoginResponse} 不同，这里把 {@code admin} 身份信息一并返回：
     * 后台首屏要靠 {@code roles/permissions} 决定菜单与按钮，少一次 {@code GET /admin/me} 往返。
     */
    public record AdminLoginResponse(
            String accessToken,
            String refreshToken,
            int expiresIn,
            AdminMeDto admin) {
    }

    /**
     * 刷新请求。
     *
     * <p>{@code deviceId} 按契约是必填，但管理员没有绑定设备的概念
     * （{@code user_session.device_id} 对管理员恒为 NULL），这里收下只是为了契约一致，
     * 不参与任何校验。
     */
    public record RefreshRequest(String refreshToken, String deviceId) {
    }

    /** 当前登录管理员（{@code GET /admin/me}）。 */
    public record AdminMeDto(
            Long id,
            String username,
            String displayName,
            List<String> roles,
            List<String> permissions,
            boolean totpEnabled,
            Instant lastLoginAt) {
    }

    /** 管理员条目（列表 / 创建 / 更新响应）。 */
    public record AdminAccountDto(
            Long id,
            String username,
            String displayName,
            String email,
            List<String> roles,
            String status,
            boolean totpEnabled,
            Instant lastLoginAt,
            Instant createdAt) {
    }

    /** 新建管理员请求。初始密码由服务端生成并通过邮件下发，请求里没有密码字段。 */
    public record AdminCreateRequest(
            String username,
            String displayName,
            String email,
            List<String> roleCodes,
            Boolean sendInvite) {

        /** 契约：{@code sendInvite} 缺省视为 true。 */
        public boolean inviteByDefault() {
            return sendInvite == null || sendInvite;
        }
    }

    /** 更新管理员请求。{@code reason} 必填，会写进审计日志。 */
    public record AdminUpdateRequest(
            String displayName,
            List<String> roleCodes,
            String status,
            String reason) {
    }

    /** 修改自己的密码请求。 */
    public record AdminPasswordChangeRequest(String oldPassword, String newPassword, String totpCode) {
    }

    /**
     * 重置某个管理员初始口令的请求（{@code POST /api/v1/admin/admins/{id}/reset-password}，R-OPS-02）。
     *
     * <p>{@code reason} 必填（≥5 字），进审计——重置口令是敏感操作，必须留下「谁为什么重置」。
     */
    public record AdminPasswordResetRequest(String reason) {
    }

    /**
     * 重置口令的响应：一次性初始口令<b>明文</b>，仅此端点返回（create 仍按契约不返回）。
     *
     * <p>调用方是超级管理员本人，代理/日志层面也应避免缓存该响应（措辞上「一次性」提示前端只展示不回填）。
     */
    public record AdminPasswordResetView(String username, String initialPassword) {
    }

    /**
     * 由实体与角色码拼装 {@code AdminMeDto}。
     *
     * <p>{@code username} 在 V13 之前是 NULL，这里兜底成显示名或邮箱本地部分：
     * 宁可显示一个不完美的标识，也不要给前端一个 {@code null} 让它渲染出「undefined」。
     */
    public static AdminMeDto toMeDto(AppUser admin, List<String> roles, List<String> permissions) {
        return new AdminMeDto(
                admin.getId(),
                identifier(admin),
                displayName(admin),
                roles == null ? List.of() : roles,
                permissions == null ? List.of() : permissions,
                admin.hasTotpEnabled(),
                admin.getLastLoginAt());
    }

    /**
     * 由实体与角色码拼装 {@code AdminAccountDto}。
     *
     * <p>三处必须改写后再出网：
     * <ol>
     *   <li>邮箱脱敏——后台列表不需要完整邮箱，脱敏后即便截屏外泄也拼不出投放地址；</li>
     *   <li>{@code PENDING_DELETION} 折叠成 {@code DISABLED}——管理员不存在注销冷静期，
     *       直接把库里的内部状态暴露给前端会让契约枚举对不上；</li>
     *   <li>状态兜底——库里未来加了新值而契约还没跟上时，宁可显示 {@code DISABLED}（保守=不给权限）。</li>
     * </ol>
     */
    public static AdminAccountDto toAccountDto(AppUser admin, List<String> roles) {
        return new AdminAccountDto(
                admin.getId(),
                identifier(admin),
                displayName(admin),
                Emails.mask(admin.getEmail()),
                roles == null ? List.of() : roles,
                contractStatus(admin.getStatus()),
                admin.hasTotpEnabled(),
                admin.getLastLoginAt(),
                admin.getCreatedAt());
    }

    /** 库里的状态映射到契约枚举 {@code ACTIVE|DISABLED|LOCKED}。 */
    static String contractStatus(String dbStatus) {
        if (AppUser.STATUS_ACTIVE.equals(dbStatus)) {
            return "ACTIVE";
        }
        if (AppUser.STATUS_LOCKED.equals(dbStatus)) {
            return "LOCKED";
        }
        return "DISABLED";
    }

    /** 登录标识：优先 {@code username}，其次邮箱本地部分，最后 id。 */
    static String identifier(AppUser admin) {
        if (admin.getUsername() != null && !admin.getUsername().isBlank()) {
            return admin.getUsername();
        }
        String email = admin.getEmail();
        if (email != null && !email.isBlank()) {
            int at = email.indexOf('@');
            return at > 0 ? email.substring(0, at) : email;
        }
        return admin.getId() == null ? "" : String.valueOf(admin.getId());
    }

    /** 显示名：空则回落到登录标识，避免前端出现空字符串。 */
    static String displayName(AppUser admin) {
        if (admin.getDisplayName() != null && !admin.getDisplayName().isBlank()) {
            return admin.getDisplayName().trim();
        }
        return identifier(admin);
    }
}
