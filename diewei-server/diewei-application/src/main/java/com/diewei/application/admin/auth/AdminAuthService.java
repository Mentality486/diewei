package com.diewei.application.admin.auth;

import com.diewei.application.admin.AdminAudit;
import com.diewei.application.admin.rbac.AdminPermissionService;
import com.diewei.application.auth.AuthTx;
import com.diewei.application.auth.TokenView;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ClientAddresses;
import com.diewei.common.api.ClientInfoHolder;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.port.PasswordHasher;
import com.diewei.common.port.TokenIssuer;
import com.diewei.common.util.Passwords;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.entity.SystemConfig;
import com.diewei.domain.system.mapper.SystemConfigMapper;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.entity.UserSession;
import com.diewei.domain.user.mapper.AppUserMapper;
import com.diewei.domain.user.mapper.UserSessionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 后台认证：登录 / 刷新 / 登出 / 当前身份 / 改密。
 *
 * <p><b>为什么另起一套而不是复用 {@code AuthService}</b>：两者共用「密码校验 + 会话写入」的
 * 基础设施（会话表、令牌签发端口、失败锁定），但<b>判定顺序与容忍度完全不同</b>：
 * 端用户可以长期免登录（refresh 30 天）、有邮箱验证流程、有注销冷静期；
 * 管理员是高风险入口，refresh 只有 8 小时、没有邮箱验证、也没有冷静期。
 * 把两套判定塞进一个方法，改一侧必然误伤另一侧——所以只共用底层端口，业务判定各写各的。
 *
 * <p><b>事务边界</b>：与 {@code AuthService} 一致，本类<b>不加</b> {@code @Transactional}，
 * 复用 {@link AuthTx} 显式划分。「写完之后必须抛异常」的路径（失败计数、重放吊销）走
 * {@code REQUIRES_NEW}，否则异常会把要留痕的写入一起回滚。
 *
 * <p><b>TOTP 降级（本批明确不做真校验）</b>：本环境没有 TOTP 校验库，
 * {@code app_user.totp_secret / totp_enabled} 三列由 V13 先建好。规则是：
 * <ul>
 *   <li>{@code totp_enabled = FALSE}：忽略请求里的 {@code totpCode}（前端可能顺手带一个空串）；</li>
 *   <li>{@code totp_enabled = TRUE} 且未提供 {@code totpCode}：{@code ADMIN_TOTP_REQUIRED}；</li>
 *   <li>{@code totp_enabled = TRUE} 且提供了 {@code totpCode}：{@code ADMIN_TOTP_INVALID}。</li>
 * </ul>
 * 第三条是<b>刻意为之</b>：绝不能因为「暂时没有校验器」就把任何字符串当成验证通过，
 * 那等于给启用了二次验证的账号悄悄降级成一因子。明确失败比假装成功安全。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminAuthService {

    /** 管理员会话的 {@code user_session.audience} 取值（V1 的 {@code ck_user_session_audience} 只允许 USER/ADMIN）。 */
    private static final String AUDIENCE_ADMIN = "ADMIN";

    /** 失败次数上限配置项（V6 种子数据，group=security）。 */
    private static final String CONFIG_LOGIN_FAIL_LIMIT = "security.login_fail_limit";

    /** 锁定时长（分钟）配置项。 */
    private static final String CONFIG_LOCK_MINUTES = "security.lock_minutes";

    /** 取不到配置时的默认失败上限（与 V6 种子一致）。 */
    private static final int DEFAULT_LOGIN_FAIL_LIMIT = 5;

    /** 取不到配置时的默认锁定时长（分钟）。 */
    private static final int DEFAULT_LOCK_MINUTES = 15;

    private final AppUserMapper appUserMapper;
    private final UserSessionMapper userSessionMapper;
    private final SystemConfigMapper systemConfigMapper;
    private final AuthTx authTx;
    private final TokenIssuer tokenIssuer;
    private final PasswordHasher passwordHasher;
    private final AdminAudit adminAudit;
    private final AdminPermissionService adminPermissionService;
    private final Clock clock;

    // ------------------------------------------------------------------ 登录

    /**
     * 管理员登录（{@code POST /api/v1/admin/auth/login}）。
     *
     * <p><b>不泄露账号是否存在</b>：用户名不存在与密码错误都返回同一个
     * {@code ADMIN_AUTH_REQUIRED("用户名或密码不正确")}。若两者给不同错误码，
     * 攻击者可以用后台登录接口把用户名枚举出来，再针对真实存在的账号做撞库。
     */
    public AdminAuthViews.AdminLoginResponse login(AdminAuthViews.AdminLoginRequest request) {
        if (request == null
                || request.username() == null || request.username().isBlank()
                || request.password() == null || request.password().isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "用户名与密码不能为空");
        }
        String username = request.username().trim();
        Instant now = clock.instant();

        AppUser admin = appUserMapper.findByUsername(username);
        if (admin == null || !admin.isAdmin()) {
            // 未命中时不写失败计数（没有行可写），但审计要留：这条痕迹是排查撞库的唯一线索。
            audit(null, null, username, "admin.login_failed", "admin", null,
                    AuditLog.RESULT_FAILURE, "用户名不存在", Map.of("username", username));
            throw new BizException(ErrorCode.ADMIN_AUTH_REQUIRED, "用户名或密码不正确");
        }

        ensureNotLocked(admin, now);
        // 停用与锁定共用 2003：错误码说明里写明「连续失败锁定，或账号被停用」。
        // 这里不能返回「账号已停用」这种更友好的措辞——它同样泄露了账号是否存在。
        if (AppUser.STATUS_DISABLED.equals(admin.getStatus())) {
            audit(null, admin.getId(), admin.getUsername(), "admin.login_failed", "admin", admin.getId(),
                    AuditLog.RESULT_DENIED, "账号已停用", Map.of("status", AppUser.STATUS_DISABLED));
            throw new BizException(ErrorCode.ADMIN_ACCOUNT_LOCKED, "管理员账号已停用，请联系超级管理员");
        }
        if (AppUser.STATUS_PENDING_DELETION.equals(admin.getStatus())) {
            throw new BizException(ErrorCode.ADMIN_ACCOUNT_LOCKED, "管理员账号已停用，请联系超级管理员");
        }

        if (!passwordHasher.matches(request.password(), admin.getPasswordHash())) {
            recordFailure(admin, username, now);
        }

        // 走到这里密码已正确。TOTP 判定放在密码之后：先验密码再提二次验证，
        // 顺序反了会让「这个账号启用了 TOTP」变成可以零成本探测的信息。
        verifyTotp(admin, request.totpCode());

        return establishSession(admin, now);
    }

    /**
     * 锁定检查。
     *
     * <p>锁定期已过不清库里的 {@code locked_until}：下一次成功登录会经
     * {@code recordLoginSuccess} 清零，多写一次 UPDATE 只是无谓的写放大。
     */
    private void ensureNotLocked(AppUser admin, Instant now) {
        Instant lockedUntil = admin.getLockedUntil();
        if (lockedUntil != null && lockedUntil.isAfter(now)) {
            Map<String, Object> payload = Map.of("lockedUntil", lockedUntil.toString());
            audit(null, admin.getId(), admin.getUsername(), "admin.login_failed", "admin", admin.getId(),
                    AuditLog.RESULT_DENIED, "账号处于锁定期", payload);
            throw new BizException(ErrorCode.ADMIN_ACCOUNT_LOCKED, "管理员账号已锁定，请稍后再试", payload);
        }
    }

    /**
     * 记一次失败并在达到阈值时上锁。
     *
     * <p>失败计数走 {@code REQUIRES_NEW}：本方法之后一定要抛异常，
     * 同事务会把刚加的计数一起回滚，连续 5 次锁定就永远触发不了（爆破防护形同虚设）。
     */
    private void recordFailure(AppUser admin, String username, Instant now) {
        int threshold = configInt(CONFIG_LOGIN_FAIL_LIMIT, DEFAULT_LOGIN_FAIL_LIMIT);
        int lockMinutes = configInt(CONFIG_LOCK_MINUTES, DEFAULT_LOCK_MINUTES);
        Instant lockUntil = now.plus(Duration.ofMinutes(lockMinutes));
        authTx.recordLoginFailure(admin.getId(), threshold, lockUntil, now);

        int failures = Optional.ofNullable(admin.getFailedLoginCount()).orElse(0) + 1;
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("failedLoginCount", failures);
        detail.put("threshold", threshold);
        audit(null, admin.getId(), username, "admin.login_failed", "admin", admin.getId(),
                AuditLog.RESULT_FAILURE, "密码不正确", detail);

        if (failures >= threshold) {
            Map<String, Object> payload = Map.of("lockedUntil", lockUntil.toString());
            throw new BizException(ErrorCode.ADMIN_ACCOUNT_LOCKED,
                    "连续登录失败次数过多，账号已临时锁定", payload);
        }
        throw new BizException(ErrorCode.ADMIN_AUTH_REQUIRED, "用户名或密码不正确");
    }

    /** TOTP 降级判定，见类注释。 */
    private void verifyTotp(AppUser admin, String totpCode) {
        if (!admin.hasTotpEnabled()) {
            return;
        }
        if (totpCode == null || totpCode.isBlank()) {
            throw new BizException(ErrorCode.ADMIN_TOTP_REQUIRED, "该账号已启用动态验证码，请填写 totpCode");
        }
        // 不假装通过：本环境没有任何 TOTP 校验器（无第三方库），
        // 任何 code 都无法被真正验证，只能明确失败。
        throw new BizException(ErrorCode.ADMIN_TOTP_INVALID,
                "本环境未接入 TOTP 校验器，已启用动态验证码的账号暂时无法登录");
    }

    /**
     * 签发管理员会话。
     *
     * <p>会话行的三处特殊之处：
     * <ul>
     *   <li>{@code audience='ADMIN'}——刷新时必须校验它，否则端用户的 refresh token
     *       能在这个接口上换到一张管理员 access token（越权）；</li>
     *   <li>{@code tenant_id=NULL}——{@code ck_app_user_tenant} 要求 ADMIN 无租户；</li>
     *   <li>{@code device_id=NULL}——后台是浏览器，没有 App 那种稳定设备标识。</li>
     * </ul>
     */
    private AdminAuthViews.AdminLoginResponse establishSession(AppUser admin, Instant now) {
        authTx.recordLoginSuccess(admin.getId(), now);

        String familyId = tokenIssuer.newTokenFamilyId();
        TokenIssuer.IssuedRefreshToken refresh = tokenIssuer.issueRefreshToken();

        UserSession session = new UserSession();
        session.setTenantId(null);
        session.setUserId(admin.getId());
        session.setDeviceId(null);
        session.setTokenFamilyId(familyId);
        session.setRefreshTokenHash(refresh.hash());
        session.setAudience(AUDIENCE_ADMIN);
        session.setIssuedAt(now);
        // 后台 refresh 按契约只给 8 小时（JwtTokenIssuer 里做了上限钳制）
        session.setExpiresAt(tokenIssuer.adminRefreshTokenExpiry(now));
        stampClient(session);

        Long sessionId = authTx.createSession(session);
        String accessToken = tokenIssuer.issueAdminAccessToken(admin.getId(), String.valueOf(sessionId));

        audit(null, admin.getId(), admin.getUsername(), "admin.login", "admin_session", sessionId,
                AuditLog.RESULT_SUCCESS, "后台登录成功", Map.of("sessionId", sessionId));

        AdminAuthViews.AdminMeDto me = AdminAuthViews.toMeDto(
                reloginSnapshot(admin),
                adminPermissionService.roleCodesOf(admin.getId()),
                adminPermissionService.permissionCodesOf(admin.getId()).stream().sorted().toList());

        return new AdminAuthViews.AdminLoginResponse(
                accessToken,
                refresh.plaintext(),
                (int) tokenIssuer.adminAccessTokenTtlSeconds(),
                me);
    }

    /**
     * 重新读一次账号行，让登录响应里的 {@code lastLoginAt} 是本次时间。
     *
     * <p>不直接改内存里的对象：那条 {@code recordLoginSuccess} 是在数据库里做的，
     * 把内存值补上只是让响应体与库一致，改实体再序列化容易让人误以为实体被持久化过。
     */
    private AppUser reloginSnapshot(AppUser admin) {
        AppUser fresh = appUserMapper.findById(admin.getId());
        return fresh == null ? admin : fresh;
    }

    // ------------------------------------------------------------------ 刷新

    /**
     * 刷新管理员令牌（{@code POST /api/v1/admin/auth/refresh}）。
     *
     * <p>与端用户刷新同构（轮换 + 重放检测），但多一道<b>audience 校验</b>：
     * 只有 {@code user_session.audience='ADMIN'} 的行才能在这里换到管理员令牌。
     * 少了这一句，任何人把自己账号的 refresh token 发到这个接口，
     * 都会拿到一张 {@code aud=ADMIN} 的访问令牌——他的 userId 会被当成管理员 id。
     */
    public TokenView refresh(AdminAuthViews.RefreshRequest request) {
        if (request == null || request.refreshToken() == null || request.refreshToken().isBlank()) {
            throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID, "登录状态已失效，请重新登录");
        }
        Instant now = clock.instant();
        String hash = tokenIssuer.hashRefreshToken(request.refreshToken());

        UserSession session = userSessionMapper.findByRefreshTokenHash(hash);
        if (session == null || !AUDIENCE_ADMIN.equals(session.getAudience())) {
            // 端用户的令牌在这里必须表现为「不存在」，不能提示「这不是管理员令牌」。
            throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID, "登录状态已失效，请重新登录");
        }

        if (session.isRotated()) {
            authTx.revokeFamily(session.getTokenFamilyId(), UserSession.REVOKE_REUSE_DETECTED, now);
            audit(null, session.getUserId(), null, "admin.refresh_reuse", "admin_session", session.getId(),
                    AuditLog.RESULT_DENIED, "已轮换的 refresh token 被再次使用，已吊销该令牌家族",
                    Map.of("familyId", session.getTokenFamilyId()));
            throw new BizException(ErrorCode.REFRESH_TOKEN_REUSED, "检测到凭证重放，请重新登录");
        }
        if (session.isDead(now)) {
            throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID, "登录状态已失效，请重新登录");
        }

        AppUser admin = appUserMapper.findById(session.getUserId());
        if (admin == null || !admin.isAdmin() || !AppUser.STATUS_ACTIVE.equals(admin.getStatus())) {
            // 停用/删除的管理员不能靠刷新续命：否则把某人停用后，他还能用旧票继续调后台。
            throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID, "登录状态已失效，请重新登录");
        }

        TokenIssuer.IssuedRefreshToken next = tokenIssuer.issueRefreshToken();
        UserSession newSession = new UserSession();
        newSession.setTenantId(null);
        newSession.setUserId(admin.getId());
        newSession.setDeviceId(null);
        newSession.setTokenFamilyId(session.getTokenFamilyId());
        newSession.setRefreshTokenHash(next.hash());
        newSession.setAudience(AUDIENCE_ADMIN);
        newSession.setIssuedAt(now);
        newSession.setExpiresAt(tokenIssuer.adminRefreshTokenExpiry(now));
        stampClient(newSession);

        Long newSessionId = authTx.rotateSession(session.getId(), newSession, now);
        String accessToken = tokenIssuer.issueAdminAccessToken(admin.getId(), String.valueOf(newSessionId));

        return new TokenView(accessToken, next.plaintext(),
                (int) tokenIssuer.adminAccessTokenTtlSeconds(), "Bearer");
    }

    // ------------------------------------------------------------------ 登出

    /**
     * 登出（{@code POST /api/v1/admin/auth/logout}）。
     *
     * <p>契约无请求体，所以只按当前 access token 的 {@code sid} 吊销那一张会话；
     * 取不到 {@code sid}（令牌不是本次签发、或异常来源）时按「退出全部」处理——
     * 「至少把该管理员踢干净」比留下一个说不清的活会话更安全。
     *
     * <p>幂等：{@code revoke} 自带 {@code revoked_at IS NULL} 守卫，重复调用不会报错。
     */
    public void logout(Long adminId, Long sessionId) {
        if (adminId == null) {
            throw new BizException(ErrorCode.ADMIN_AUTH_REQUIRED, "登录状态已失效，请重新登录");
        }
        Instant now = clock.instant();
        if (sessionId == null) {
            int revoked = authTx.revokeAllOfUser(adminId, null, UserSession.REVOKE_LOGOUT, now);
            audit(null, adminId, null, "admin.logout_all", "admin", adminId,
                    AuditLog.RESULT_SUCCESS, "吊销会话数=" + revoked, Map.of("revokedCount", revoked));
            return;
        }
        authTx.revokeSession(sessionId, UserSession.REVOKE_LOGOUT, now);
        audit(null, adminId, null, "admin.logout", "admin_session", sessionId,
                AuditLog.RESULT_SUCCESS, null, Map.of("sessionId", sessionId));
    }

    // -------------------------------------------------------------- 当前身份

    /**
     * 当前登录管理员（{@code GET /api/v1/admin/me}）。
     *
     * <p>角色与权限<b>每次都从库里现算</b>（{@code AdminPermissionService}），不走
     * {@code AdminPermissionCache}：这个接口的语义是「我现在的权限是什么」，
     * 若读到 60 秒内的旧缓存，刚被降权的管理员会看到自己还能点，然后每一个操作都吃 2002。
     */
    public AdminAuthViews.AdminMeDto me(Long adminId) {
        AppUser admin = requireAdmin(adminId);
        return AdminAuthViews.toMeDto(
                admin,
                adminPermissionService.roleCodesOf(adminId),
                adminPermissionService.permissionCodesOf(adminId).stream().sorted().toList());
    }

    // ---------------------------------------------------------------- 改密

    /**
     * 修改自己的密码（{@code PUT /api/v1/admin/me/password}）。
     *
     * <p>三处与端用户不同：
     * <ol>
     *   <li>强度用 {@link Passwords#checkAdminPassword}（≥12 位 + 四类字符取三类），
     *       比端用户严——后台一个弱口令等于全平台数据泄露；</li>
     *   <li>改完吊销<b>除当前会话外</b>的全部会话，当前会话保留，
     *       否则用户改完密码立刻被踢出登录页，会以为改密失败；</li>
     *   <li>已启用 TOTP 的账号同样按降级规则明确失败（不允许借改密绕过二次验证）。</li>
     * </ol>
     */
    public void changePassword(Long adminId, Long currentSessionId,
                               AdminAuthViews.AdminPasswordChangeRequest request) {
        if (request == null
                || request.oldPassword() == null || request.oldPassword().isEmpty()
                || request.newPassword() == null || request.newPassword().isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "原密码与新密码都不能为空");
        }
        AppUser admin = requireAdmin(adminId);
        if (!passwordHasher.matches(request.oldPassword(), admin.getPasswordHash())) {
            audit(null, adminId, admin.getUsername(), "admin.password_change_failed", "admin", adminId,
                    AuditLog.RESULT_FAILURE, "原密码不正确", null);
            throw new BizException(ErrorCode.PASSWORD_MISMATCH, "原密码不正确");
        }
        verifyTotp(admin, request.totpCode());

        // 强度不足由 checkAdminPassword 抛 1102；同一密码也要拦，否则「改密」可以什么都不改。
        Passwords.checkAdminPassword(request.newPassword());
        if (request.oldPassword().equals(request.newPassword())) {
            throw new BizException(ErrorCode.PASSWORD_TOO_WEAK, "新密码不能与原密码相同");
        }

        Instant now = clock.instant();
        authTx.updatePasswordHash(adminId, passwordHasher.encode(request.newPassword()), now);
        int revoked = authTx.revokeAllOfUser(adminId, currentSessionId,
                UserSession.REVOKE_PASSWORD_CHANGED, now);

        audit(null, adminId, admin.getUsername(), "admin.password_change", "admin", adminId,
                AuditLog.RESULT_SUCCESS, "吊销其它会话数=" + revoked, Map.of("revokedCount", revoked));
    }

    // ------------------------------------------------------------------ 工具

    /** 取一个必须存在且确实是管理员（{@code user_type='ADMIN'}）的账号。 */
    AppUser requireAdmin(Long adminId) {
        if (adminId == null) {
            throw new BizException(ErrorCode.ADMIN_AUTH_REQUIRED, "登录状态已失效，请重新登录");
        }
        AppUser admin = appUserMapper.findById(adminId);
        if (admin == null || !admin.isAdmin()) {
            throw new BizException(ErrorCode.ADMIN_AUTH_REQUIRED, "登录状态已失效，请重新登录");
        }
        return admin;
    }

    /**
     * 落库客户端来源。
     *
     * <p>{@code ip_address} 是 INET 列，写 {@code "unknown"} 会被 PG 拒成整条插入失败；
     * 取不到地址时留 NULL——「来源未知」的真值是 NULL，不是一个叫 unknown 的地址。
     */
    private void stampClient(UserSession session) {
        String ip = ClientInfoHolder.ip();
        session.setIpAddress(ClientAddresses.UNKNOWN.equals(ip) ? null : ip);
        session.setUserAgent(ClientInfoHolder.userAgent());
    }

    /**
     * 读一个整数配置项。
     *
     * <p>取不到、不是数字、或不是正数时用默认值而不是抛异常：
     * 一条配置写错就把整个后台登录打死，代价远大于「用默认阈值」。
     * 但会 warn 一行，让写错的那次配置变更是可发现的。
     */
    private int configInt(String key, int fallback) {
        try {
            SystemConfig config = systemConfigMapper.findByKey(key);
            if (config == null || config.getConfigValue() == null) {
                return fallback;
            }
            int value = Integer.parseInt(config.getConfigValue().trim());
            return value > 0 ? value : fallback;
        } catch (RuntimeException ex) {
            log.warn("配置项 {} 读取失败，改用默认值 {}: {}", key, fallback, ex.toString());
            return fallback;
        }
    }

    /** 写一条管理员审计（{@code tenantId} 恒 null：管理员没有租户）。 */
    private void audit(Long tenantId, Long requestUserId, String actorName, String action,
                       String resourceType, Long resourceId, String result, String reason,
                       Map<String, Object> detail) {
        adminAudit.record(tenantId, requestUserId, actorName, action, resourceType, resourceId,
                result, reason, detail);
    }
}
