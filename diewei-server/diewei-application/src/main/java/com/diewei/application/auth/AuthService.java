package com.diewei.application.auth;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ClientAddresses;
import com.diewei.common.api.ClientInfoHolder;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.port.ExpiringStore;
import com.diewei.common.port.MailSender;
import com.diewei.common.port.PasswordHasher;
import com.diewei.common.port.TokenIssuer;
import com.diewei.common.util.Emails;
import com.diewei.common.util.Passwords;
import com.diewei.domain.billing.entity.CreditRule;
import com.diewei.domain.billing.entity.SubscriptionPlan;
import com.diewei.domain.billing.mapper.CreditRuleMapper;
import com.diewei.domain.billing.mapper.SubscriptionPlanMapper;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.entity.MailSendLog;
import com.diewei.domain.tenant.entity.Tenant;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.entity.UserDevice;
import com.diewei.domain.user.entity.UserProfile;
import com.diewei.domain.user.entity.UserSession;
import com.diewei.domain.user.entity.UserSetting;
import com.diewei.domain.user.mapper.AppUserMapper;
import com.diewei.domain.user.mapper.UserDeviceMapper;
import com.diewei.domain.user.mapper.UserProfileMapper;
import com.diewei.domain.user.mapper.UserSessionMapper;
import com.diewei.domain.user.mapper.UserSettingMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * 认证用例编排。
 *
 * <p>本类<b>不加 {@code @Transactional}</b>：事务边界集中在 {@link AuthTx}，
 * 原因见其类注释（「写完之后必须抛异常」的路径需要独立事务，否则失败计数与吊销会被回滚）。
 *
 * <p>三条贯穿全类的约定：
 * <ol>
 *   <li><b>不泄露账号是否存在</b>：登录失败一律 1002、找回密码与重发验证一律返回成功，
 *       否则接口就成了「这个邮箱注册过没有」的探测器。</li>
 *   <li><b>限流用 1005</b>：与 {@code ERROR_CODES.md} 一致（1005 RATE_LIMITED，429）。</li>
 *   <li><b>验证码/重置令牌只存哈希或短 TTL 键</b>：库里与 Redis 里都不落明文凭证。</li>
 * </ol>
 */
@Slf4j
@Service
public class AuthService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private static final String AUDIENCE_USER = "USER";

    private static final String PLATFORM_UNKNOWN = "WEB";

    private final AuthTx tx;
    private final AppUserMapper appUserMapper;
    private final UserSessionMapper userSessionMapper;
    private final UserDeviceMapper userDeviceMapper;
    private final UserProfileMapper userProfileMapper;
    private final UserSettingMapper userSettingMapper;
    private final CreditRuleMapper creditRuleMapper;
    private final SubscriptionPlanMapper subscriptionPlanMapper;
    private final ExpiringStore store;
    private final MailSender mailSender;
    private final PasswordHasher passwordHasher;
    private final TokenIssuer tokenIssuer;
    private final Clock clock;

    public AuthService(AuthTx tx,
                       AppUserMapper appUserMapper,
                       UserSessionMapper userSessionMapper,
                       UserDeviceMapper userDeviceMapper,
                       UserProfileMapper userProfileMapper,
                       UserSettingMapper userSettingMapper,
                       CreditRuleMapper creditRuleMapper,
                       SubscriptionPlanMapper subscriptionPlanMapper,
                       ExpiringStore store,
                       MailSender mailSender,
                       PasswordHasher passwordHasher,
                       TokenIssuer tokenIssuer,
                       Clock clock) {
        this.tx = tx;
        this.appUserMapper = appUserMapper;
        this.userSessionMapper = userSessionMapper;
        this.userDeviceMapper = userDeviceMapper;
        this.userProfileMapper = userProfileMapper;
        this.userSettingMapper = userSettingMapper;
        this.creditRuleMapper = creditRuleMapper;
        this.subscriptionPlanMapper = subscriptionPlanMapper;
        this.store = store;
        this.mailSender = mailSender;
        this.passwordHasher = passwordHasher;
        this.tokenIssuer = tokenIssuer;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ 注册

    /**
     * 注册（API_SPEC §3.1.1）。
     *
     * <p>同一事务内建租户、用户、资料、设置、初始额度；<b>不签发令牌</b>——契约要求验证邮箱后才能登录。
     *
     * <p>邮箱重复的判断交给数据库唯一索引 {@code ux_app_user_email}：
     * 先查后插在并发下会漏（两个请求同时查询都返回「不存在」），
     * 所以这里仍会 `find` 一次用于给出更友好的错误，但真正的闸门是 {@code DuplicateKeyException}。
     */
    public RegisterView register(RegisterCommand cmd) {
        String emailNormalized = Emails.normalize(cmd.email());
        if (!Emails.isAcceptable(emailNormalized)) {
            throw new BizException(ErrorCode.INVALID_PARAM, "邮箱格式不正确");
        }
        String passwordProblem = Passwords.describeUserPasswordProblem(cmd.password());
        if (passwordProblem != null) {
            throw new BizException(ErrorCode.PASSWORD_TOO_WEAK, passwordProblem);
        }
        if (appUserMapper.findByEmailNormalized(emailNormalized) != null) {
            throw new BizException(ErrorCode.EMAIL_ALREADY_REGISTERED, "该邮箱已注册，请直接登录或找回密码");
        }

        Instant now = clock.instant();

        Tenant tenant = new Tenant();
        tenant.setCode(nextTenantCode());
        tenant.setName(defaultTenantName(cmd.displayName()));
        tenant.setType("PERSONAL");
        tenant.setStatus("ACTIVE");
        tenant.setPlanCode("FREE");

        AppUser user = new AppUser();
        user.setUserType("END_USER");
        user.setEmail(emailNormalized);
        user.setEmailNormalized(emailNormalized);
        user.setPasswordHash(passwordHasher.encode(cmd.password()));
        user.setDisplayName(cmd.displayName().strip());
        // 契约 §3.1.1：注册即 ACTIVE；「能不能登录」由 email_verified 判定（D-056）
        user.setStatus("ACTIVE");
        user.setEmailVerified(Boolean.FALSE);
        user.setFailedLoginCount(0);
        user.setRegisteredChannel(cmd.channel());

        UserProfile profile = new UserProfile();
        profile.setNickname(cmd.displayName().strip());
        profile.setTimezone("Asia/Shanghai");
        profile.setLocale("zh-CN");

        UserSetting setting = new UserSetting();
        setting.setThemeMode("SYSTEM");
        setting.setLanguage("zh-CN");
        setting.setNotificationEnabled(Boolean.TRUE);
        setting.setStreamEnabled(Boolean.TRUE);
        setting.setAutoPlayTts(Boolean.FALSE);
        setting.setMemoryAutoSave(Boolean.TRUE);
        setting.setContextMessageLimit(20);

        long signupQuota = resolveSignupQuota(now);

        Long tenantId;
        try {
            tenantId = tx.createAccount(tenant, user, profile, setting, signupQuota);
        } catch (DuplicateKeyException ex) {
            // 唯一索引兜底：并发注册同一邮箱时上面那次 find 可能都返回空
            throw new BizException(ErrorCode.EMAIL_ALREADY_REGISTERED, "该邮箱已注册，请直接登录或找回密码");
        }

        // 验证码与邮件都在账号建好之后：发信失败不应该让注册回滚
        issueVerifyCode(user.getId(), emailNormalized, cmd.displayName());

        audit(AuditLog.ACTOR_USER, user.getId(), emailNormalized, "auth.register",
                "user", user.getId(), AuditLog.RESULT_SUCCESS, null, tenantId);

        return new RegisterView(user.getId(), tenantId, true, AuthKeys.VERIFY_EXPIRES_IN_SECONDS);
    }

    /**
     * 取注册赠送额度。
     *
     * <p><b>口径按 D-089 定为「套餐月配额」</b>：注册即刻送的额度取
     * {@code subscription_plan(FREE).monthly_token_quota}（V6 种子 200000），
     * 而不是 {@code credit_rule.cr:signup}（V6 种子 500）。
     *
     * <p>为什么换口径：500 token 只够一次普通对话（实测一条消息 = 173 输入 + 24 输出），
     * 新用户第二句话就 402 额度不足，而且第一轮预扣 {@code min(maxOutputTokens, available)}
     * 会把 500 整段占住，表现为「刚注册就欠费」。同时改套餐档位时新用户额度自动跟着走，
     * 不再需要二次改数据。{@code cr:signup} 已由 V10 停用，避免两套口径叠加。
     *
     * <p>兜底顺序：套餐查不到 → 退回 {@code credit_rule}；两者都没有则不赠送（返回 0），
     * 注册仍然成功——契约没规定「必须有赠送」。
     */
    private long resolveSignupQuota(Instant now) {
        long fromPlan = planMonthlyQuota();
        if (fromPlan > 0) {
            return fromPlan;
        }
        CreditRule rule = creditRuleMapper.findActiveByEvent(CreditRule.EVENT_SIGNUP);
        if (rule == null || !rule.isEffective(now)) {
            log.warn("套餐与 credit_rule 均未给出注册赠送额度，本次注册不赠送");
            return 0L;
        }
        long fromRule = Math.max(0L, rule.amountAsLong());
        log.warn("套餐未配置月度配额，回退 credit_rule 赠送 {} token", fromRule);
        return fromRule;
    }

    /** FREE 套餐的月配额；表里没数据时返回 0（不是异常）。 */
    private long planMonthlyQuota() {
        SubscriptionPlan plan = subscriptionPlanMapper.findByCode("FREE");
        if (plan == null || plan.getMonthlyTokenQuota() == null) {
            return 0L;
        }
        return Math.max(0L, plan.getMonthlyTokenQuota());
    }

    // -------------------------------------------------------------- 验证邮箱

    /**
     * 校验邮箱验证码（API_SPEC §3.1.2）。
     *
     * <p>按 D-056 置 {@code email_verified = TRUE}，<b>不动 {@code status}</b>：
     * status 表达生命周期，验证状态表达事实，混一列后「未验证」与「被封禁」无法并存。
     *
     * <p>重复验证已激活邮箱视为成功（幂等），避免用户点两下邮件里的按钮看到报错。
     */
    public void verifyEmail(String rawEmail, String code) {
        String emailNormalized = Emails.normalize(rawEmail);
        AppUser user = appUserMapper.findByEmailNormalized(emailNormalized);
        if (user == null) {
            // 不暴露邮箱是否存在，统一按「验证码不正确」处理
            throw new BizException(ErrorCode.VERIFY_CODE_INVALID, "验证码不正确");
        }
        if (user.hasVerifiedEmail()) {
            return;
        }

        String codeKey = AuthKeys.verifyCode(emailNormalized);
        Optional<String> current = store.get(codeKey);
        if (current.isEmpty()) {
            throw new BizException(ErrorCode.VERIFY_CODE_EXPIRED, "验证码已过期，请重新获取");
        }

        String attemptsKey = AuthKeys.verifyAttempts(emailNormalized);
        long attempts = store.increment(attemptsKey, AuthKeys.VERIFY_CODE_TTL);
        if (attempts > AuthKeys.VERIFY_CODE_MAX_ATTEMPTS) {
            // 尝试次数用尽即作废该码，避免慢速爆破
            store.delete(codeKey);
            throw new BizException(ErrorCode.VERIFY_CODE_EXPIRED, "验证码尝试次数过多，请重新获取");
        }
        if (!current.get().equals(code.strip())) {
            throw new BizException(ErrorCode.VERIFY_CODE_INVALID, "验证码不正确");
        }

        Instant now = clock.instant();
        tx.markEmailVerified(user.getId(), now);
        store.delete(codeKey);
        store.delete(attemptsKey);

        audit(AuditLog.ACTOR_USER, user.getId(), emailNormalized, "auth.verify_email",
                "user", user.getId(), AuditLog.RESULT_SUCCESS, null, user.getTenantId());
    }

    /**
     * 重发验证码（API_SPEC §3.1.3）。
     *
     * <p>无论邮箱是否存在都返回成功（防枚举），但<b>限流仍然生效</b>：
     * 「60 秒一次、每日 5 次」是契约写明的节流，不因防枚举而放弃，
     * 否则这个接口就成了免费的邮件轰炸器。
     */
    public void resendVerification(String rawEmail) {
        String emailNormalized = Emails.normalize(rawEmail);
        enforceResendLimits(emailNormalized, AuthKeys::resendCooldown, AuthKeys::resendDaily);

        AppUser user = appUserMapper.findByEmailNormalized(emailNormalized);
        if (user == null || user.hasVerifiedEmail()) {
            // 静默成功：对外表现与「已发送」完全一致
            log.debug("resend-verification 静默跳过 email={}", Emails.mask(emailNormalized));
            return;
        }
        issueVerifyCode(user.getId(), emailNormalized, user.getDisplayName());
    }

    /** 生成 6 位验证码、落 Redis（10 分钟）、发信、记录投递日志。 */
    private void issueVerifyCode(Long userId, String emailNormalized, String displayName) {
        String code = nextVerifyCode();
        store.set(AuthKeys.verifyCode(emailNormalized), code, AuthKeys.VERIFY_CODE_TTL);
        store.delete(AuthKeys.verifyAttempts(emailNormalized));

        String subject = "迭未 · 邮箱验证码";
        String body = "你好 " + displayName + "：\n\n你的验证码是 " + code
                + "，10 分钟内有效。请勿将验证码告知他人。\n\n若并非你本人操作，请忽略本邮件。";
        sendMail(userId, emailNormalized, MailSendLog.TYPE_VERIFY_EMAIL, subject, body);
    }

    /**
     * 重发/找回共用的节流：60 秒冷却 + 每 24 小时 5 次。
     *
     * <p>键前缀由调用方给，两类邮件各自计数（理由见 {@link AuthKeys#forgotCooldown}）。
     * 顺序刻意是「先记日限、再查冷却」：日限用 {@code INCR} 自增，即使随后被冷却拒掉，
     * 这次尝试也已经计数——否则把冷却时间压到极限可以无限发信。
     */
    private void enforceResendLimits(String emailNormalized,
                                     Function<String, String> cooldownKey,
                                     Function<String, String> dailyKey) {
        long daily = store.increment(dailyKey.apply(emailNormalized), AuthKeys.RESEND_DAILY_WINDOW);
        if (daily > AuthKeys.RESEND_DAILY_LIMIT) {
            throw new BizException(ErrorCode.RATE_LIMITED, "今日发送次数已达上限，请明天再试");
        }

        String cooldown = cooldownKey.apply(emailNormalized);
        if (store.get(cooldown).isPresent()) {
            throw new BizException(ErrorCode.RATE_LIMITED, "请求过于频繁，请稍后再试");
        }
        store.set(cooldown, "1", AuthKeys.RESEND_COOLDOWN);
    }

    // ------------------------------------------------------------------ 登录

    /**
     * 登录（API_SPEC §3.1.4）。
     *
     * <p>失败路径的写操作（累加失败计数、审计）走 {@code REQUIRES_NEW}，
     * 因为本方法紧随其后会抛 401/423——同一事务里抛异常会把累加一起回滚，锁定永远不触发。
     *
     * <p>判定顺序刻意是「锁定 → 状态 → 密码 → 邮箱验证」：
     * 把「邮箱未验证」放在密码之后，攻击者无法用它探测账号存在性。
     */
    public LoginView login(String rawEmail, String rawPassword, String deviceFingerprint,
                           String deviceName, String platform) {
        String emailNormalized = Emails.normalize(rawEmail);
        Instant now = clock.instant();

        AppUser user = appUserMapper.findByEmailNormalized(emailNormalized);
        if (user == null) {
            audit(AuditLog.ACTOR_SYSTEM, null, emailNormalized, "auth.login_failed",
                    "user", null, AuditLog.RESULT_FAILURE, "账号不存在", null);
            throw new BizException(ErrorCode.UNAUTHENTICATED, "邮箱或密码不正确");
        }

        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now)) {
            throw new BizException(ErrorCode.ACCOUNT_LOCKED, "账号已锁定，请稍后再试",
                    Map.of("lockedUntil", user.getLockedUntil().toString()));
        }
        if ("DISABLED".equals(user.getStatus())) {
            throw new BizException(ErrorCode.ACCOUNT_DISABLED, "账号已被禁用，请联系客服");
        }
        if ("PENDING_DELETION".equals(user.getStatus())) {
            throw new BizException(ErrorCode.ACCOUNT_PENDING_DELETION, "账号正在注销处理中");
        }

        if (!passwordHasher.matches(rawPassword, user.getPasswordHash())) {
            Instant lockUntil = now.plus(AuthKeys.LOGIN_LOCK_DURATION);
            tx.recordLoginFailure(user.getId(), AuthKeys.LOGIN_FAILURE_THRESHOLD, lockUntil, now);
            audit(AuditLog.ACTOR_USER, user.getId(), emailNormalized, "auth.login_failed",
                    "user", user.getId(), AuditLog.RESULT_FAILURE, "密码不正确", user.getTenantId());

            int failures = Optional.ofNullable(user.getFailedLoginCount()).orElse(0) + 1;
            if (failures >= AuthKeys.LOGIN_FAILURE_THRESHOLD) {
                throw new BizException(ErrorCode.ACCOUNT_LOCKED, "连续登录失败次数过多，账号已临时锁定",
                        Map.of("lockedUntil", lockUntil.toString()));
            }
            throw new BizException(ErrorCode.UNAUTHENTICATED, "邮箱或密码不正确");
        }

        if (!user.hasVerifiedEmail()) {
            throw new BizException(ErrorCode.EMAIL_NOT_VERIFIED, "请先完成邮箱验证");
        }

        tx.recordLoginSuccess(user.getId(), now);

        Long deviceRowId = bindDevice(user, deviceFingerprint, deviceName, platform, now);
        String fingerprint = deviceFingerprint == null || deviceFingerprint.isBlank()
                ? null : deviceFingerprint.strip();

        String familyId = tokenIssuer.newTokenFamilyId();
        TokenIssuer.IssuedRefreshToken refresh = tokenIssuer.issueRefreshToken();

        UserSession session = new UserSession();
        session.setTenantId(user.getTenantId());
        session.setUserId(user.getId());
        session.setDeviceId(deviceRowId);
        session.setTokenFamilyId(familyId);
        session.setRefreshTokenHash(refresh.hash());
        session.setAudience(AUDIENCE_USER);
        session.setIssuedAt(now);
        session.setExpiresAt(tokenIssuer.refreshTokenExpiry(now));
        stampClient(session);

        Long sessionId = tx.createSession(session);
        String accessToken = tokenIssuer.issueAccessToken(user.getId(), user.getTenantId(), fingerprint,
                String.valueOf(sessionId));

        audit(AuditLog.ACTOR_USER, user.getId(), emailNormalized, "auth.login",
                "user", user.getId(), AuditLog.RESULT_SUCCESS, null, user.getTenantId());

        TokenView tokens = new TokenView(accessToken, refresh.plaintext(),
                (int) tokenIssuer.accessTokenTtlSeconds(), "Bearer");
        return new LoginView(tokens, toView(user));
    }

    /**
     * 把本次请求的客户端来源写进会话行（V8）。
     *
     * <p>来源由 {@code ClientInfoFilter} 放进请求级上下文，应用层不依赖 spring-web，
     * 因此这里只读两个字符串。拿不到时留 null——老客户端、脚本直连、单测都没有这个上下文，
     * 编一个占位值会让「来源未知」和「来源就是这个值」分不开。
     */
    private void stampClient(UserSession session) {
        String ip = ClientInfoHolder.ip();
        // ip_address 是 INET 列，写 "unknown" 会被 PG 拒成 SQL 语法错误（整条插入失败）。
        // 取不到地址时只能留 NULL——「来源未知」的真值是 NULL，不是一个叫 unknown 的地址。
        session.setIpAddress(ClientAddresses.UNKNOWN.equals(ip) ? null : ip);
        session.setUserAgent(ClientInfoHolder.userAgent());
    }

    /**
     * 绑定设备，返回 {@code user_device.id}（可为 null）。
     *
     * <p>契约里 {@code deviceId} 是可选的：没有它就不建设备行，会话的 {@code device_id} 留空。
     * 强行编一个指纹会让「设备管理」里出现用户没见过的幽灵设备。
     */
    private Long bindDevice(AppUser user, String deviceFingerprint, String deviceName,
                            String platform, Instant now) {
        if (deviceFingerprint == null || deviceFingerprint.isBlank()) {
            return null;
        }
        String fingerprint = deviceFingerprint.strip();
        return userDeviceMapper.upsertByFingerprint(user.getTenantId(), user.getId(), fingerprint,
                platform == null ? PLATFORM_UNKNOWN : platform, deviceName, null, null, null, now);
    }

    // ------------------------------------------------------------------ 刷新

    /**
     * 刷新令牌（API_SPEC §3.1.5）。
     *
     * <p><b>重放检测</b>：命中一张 {@code revoked_at != null && revoke_reason='ROTATED'} 的行，
     * 说明这张票已经被换过一次——正常客户端不会这么干，只能是泄露。
     * 此时吊销<b>整个 token 家族</b>再抛 1107。选家族而非设备维度，是因为家族就是一条登录线的轮换链，
     * 误伤更小（同设备的其它登录线不受影响）。
     *
     * <p>注销必须走 {@code REQUIRES_NEW}：本方法随后抛 1107，
     * 同事务回滚等于把刚做的止血撤销掉。
     */
    public TokenView refresh(String rawRefreshToken, String deviceFingerprint) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID, "登录状态已失效，请重新登录");
        }
        Instant now = clock.instant();
        String hash = tokenIssuer.hashRefreshToken(rawRefreshToken);

        UserSession session = userSessionMapper.findByRefreshTokenHash(hash);
        if (session == null) {
            throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID, "登录状态已失效，请重新登录");
        }

        if (session.isRotated()) {
            tx.revokeFamily(session.getTokenFamilyId(), UserSession.REVOKE_REUSE_DETECTED, now);
            audit(AuditLog.ACTOR_SYSTEM, session.getUserId(), null, "auth.refresh_reuse",
                    "user_session", session.getId(), AuditLog.RESULT_DENIED,
                    "检测到已轮换的 refresh token 被再次使用，已吊销该令牌家族", session.getTenantId());
            throw new BizException(ErrorCode.REFRESH_TOKEN_REUSED, "检测到凭证重放，请重新登录");
        }
        if (session.isDead(now)) {
            throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID, "登录状态已失效，请重新登录");
        }

        AppUser user = appUserMapper.selectById(session.getUserId());
        if (user == null) {
            throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID, "登录状态已失效，请重新登录");
        }
        // 注销冷静期内的账号允许刷新：「撤销注销」必须能调得到。
        // 契约里 refresh 的 errors 列表本来就没有 1113（只有 login 有），
        // 而 access token 只活 15 分钟——若这里也拦，用户提交申请后就再也没法反悔了。
        if (!user.isLoginable() && !"PENDING_DELETION".equals(user.getStatus())) {
            throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID, "登录状态已失效，请重新登录");
        }

        // 设备指纹不一致：可能是同一张票被搬到另一台设备用，直接按无效处理
        if (deviceFingerprint != null && !deviceFingerprint.isBlank() && session.getDeviceId() != null) {
            UserDevice bound = userDeviceMapper.findOwnedById(session.getDeviceId(), user.getId());
            if (bound != null && !deviceFingerprint.strip().equals(bound.getDeviceId())) {
                throw new BizException(ErrorCode.REFRESH_TOKEN_INVALID, "登录状态已失效，请重新登录");
            }
        }

        TokenIssuer.IssuedRefreshToken next = tokenIssuer.issueRefreshToken();
        UserSession newSession = new UserSession();
        newSession.setTenantId(session.getTenantId());
        newSession.setUserId(session.getUserId());
        newSession.setDeviceId(session.getDeviceId());
        newSession.setTokenFamilyId(session.getTokenFamilyId());
        newSession.setRefreshTokenHash(next.hash());
        newSession.setAudience(AUDIENCE_USER);
        newSession.setIssuedAt(now);
        newSession.setExpiresAt(tokenIssuer.refreshTokenExpiry(now));
        stampClient(newSession);

        Long newSessionId = tx.rotateSession(session.getId(), newSession, now);

        String fingerprint = deviceFingerprint == null || deviceFingerprint.isBlank()
                ? null : deviceFingerprint.strip();
        String accessToken = tokenIssuer.issueAccessToken(user.getId(), session.getTenantId(), fingerprint,
                String.valueOf(newSessionId));

        return new TokenView(accessToken, next.plaintext(),
                (int) tokenIssuer.accessTokenTtlSeconds(), "Bearer");
    }

    // ------------------------------------------------------------------ 登出

    /**
     * 登出（API_SPEC §3.1.6）。
     *
     * <p>{@code refreshToken} 与 {@code allDevices} 都可选且都能为空：
     * 客户端可能在本地令牌已丢失时仍要「退出所有设备」。
     * 契约声明该接口幂等——重复登出必须成功，所以查不到会话时静默返回。
     */
    public void logout(Long userId, String rawRefreshToken, boolean allDevices) {
        Instant now = clock.instant();
        if (allDevices) {
            int revoked = tx.revokeAllOfUser(userId, null, UserSession.REVOKE_LOGOUT, now);
            audit(AuditLog.ACTOR_USER, userId, null, "auth.logout_all",
                    "user", userId, AuditLog.RESULT_SUCCESS, "吊销会话数=" + revoked, null);
            return;
        }
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        UserSession session = userSessionMapper.findByRefreshTokenHash(
                tokenIssuer.hashRefreshToken(rawRefreshToken));
        if (session == null || !session.getUserId().equals(userId)) {
            // 不属于本人的令牌不能被拿来探测别人的会话是否存在
            return;
        }
        tx.revokeSession(session.getId(), UserSession.REVOKE_LOGOUT, now);
        audit(AuditLog.ACTOR_USER, userId, null, "auth.logout",
                "user_session", session.getId(), AuditLog.RESULT_SUCCESS, null, session.getTenantId());
    }

    // -------------------------------------------------------------- 找回密码

    /**
     * 申请重置密码（API_SPEC §3.1.7）。
     *
     * <p>无论邮箱是否存在都返回成功。令牌是 32 字节随机串，Redis 里只存它的 SHA-256，
     * 键值指向 userId：即使 Redis 泄露，拿到哈希也无法还原出可用令牌。
     */
    public void forgotPassword(String rawEmail) {
        String emailNormalized = Emails.normalize(rawEmail);
        enforceResendLimits(emailNormalized, AuthKeys::forgotCooldown, AuthKeys::forgotDaily);

        AppUser user = appUserMapper.findByEmailNormalized(emailNormalized);
        if (user == null) {
            log.debug("forgot-password 静默跳过 email={}", Emails.mask(emailNormalized));
            return;
        }

        TokenIssuer.IssuedRefreshToken token = tokenIssuer.issueRefreshToken();
        store.set(AuthKeys.resetToken(token.hash()), String.valueOf(user.getId()), AuthKeys.RESET_TOKEN_TTL);

        String subject = "迭未 · 重置密码";
        String body = "你好 " + user.getDisplayName() + "：\n\n重置令牌：" + token.plaintext()
                + "\n\n30 分钟内有效，且仅可使用一次。若非你本人操作，请忽略本邮件并尽快修改密码。";
        sendMail(user.getId(), emailNormalized, MailSendLog.TYPE_RESET_PASSWORD, subject, body);
    }

    /**
     * 重置密码（API_SPEC §3.1.8）。
     *
     * <p>令牌一次性：先读后删，删成功才继续。这样并发提交两个相同令牌时只有一个能改成功，
     * 另一个按「链接已失效」处理（1110），符合契约「重复提交返回 1110」。
     *
     * <p>成功后吊销全部会话：密码被重置往往意味着原密码已泄露，
     * 保留旧会话等于让攻击者继续在线。
     */
    public void resetPassword(String rawToken, String newPassword) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new BizException(ErrorCode.RESET_TOKEN_INVALID, "重置链接已失效，请重新申请");
        }
        String passwordProblem = Passwords.describeUserPasswordProblem(newPassword);
        if (passwordProblem != null) {
            throw new BizException(ErrorCode.PASSWORD_TOO_WEAK, passwordProblem);
        }

        String key = AuthKeys.resetToken(tokenIssuer.hashRefreshToken(rawToken));
        Optional<String> owner = store.get(key);
        if (owner.isEmpty()) {
            throw new BizException(ErrorCode.RESET_TOKEN_INVALID, "重置链接已失效，请重新申请");
        }
        if (!store.delete(key)) {
            // 另一个并发请求已经消费掉这个令牌
            throw new BizException(ErrorCode.RESET_TOKEN_INVALID, "重置链接已失效，请重新申请");
        }

        Long userId = Long.valueOf(owner.get());
        Instant now = clock.instant();
        tx.updatePasswordHash(userId, passwordHasher.encode(newPassword), now);
        int revoked = tx.revokeAllOfUser(userId, null, UserSession.REVOKE_PASSWORD_CHANGED, now);

        audit(AuditLog.ACTOR_USER, userId, null, "auth.password_reset",
                "user", userId, AuditLog.RESULT_SUCCESS, "吊销会话数=" + revoked, null);
    }

    /**
     * 修改密码（API_SPEC §3.1.9）。
     *
     * <p>成功后吊销<b>除当前会话外</b>的全部会话：当前设备刚改完密码，
     * 把它也踢掉会让用户以为改密失败。当前会话由 access token 的 {@code sid} 提供。
     */
    public void changePassword(Long userId, Long currentSessionId, String oldPassword, String newPassword) {
        AppUser user = appUserMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHENTICATED, "登录状态已失效，请重新登录");
        }
        if (!passwordHasher.matches(oldPassword, user.getPasswordHash())) {
            throw new BizException(ErrorCode.PASSWORD_MISMATCH, "原密码不正确");
        }
        String passwordProblem = Passwords.describeUserPasswordProblem(newPassword);
        if (passwordProblem != null) {
            throw new BizException(ErrorCode.PASSWORD_TOO_WEAK, passwordProblem);
        }
        if (oldPassword.equals(newPassword)) {
            throw new BizException(ErrorCode.PASSWORD_TOO_WEAK, "新密码不能与原密码相同");
        }

        Instant now = clock.instant();
        tx.updatePasswordHash(userId, passwordHasher.encode(newPassword), now);
        int revoked = tx.revokeAllOfUser(userId, currentSessionId, UserSession.REVOKE_PASSWORD_CHANGED, now);

        audit(AuditLog.ACTOR_USER, userId, null, "auth.password_change",
                "user", userId, AuditLog.RESULT_SUCCESS, "吊销其它会话数=" + revoked, user.getTenantId());
    }

    // ------------------------------------------------------------------ 会话

    /**
     * 会话列表（API_SPEC §3.1.10）。
     *
     * <p>只返回未吊销且未过期的会话；{@code current=true} 标记本次请求所用会话。
     * 设备名与平台来自 {@code user_device}，没有绑定设备时留空（客户端显示「未知设备」）。
     */
    public List<SessionView> listSessions(Long userId, Long currentSessionId) {
        Instant now = clock.instant();
        List<UserSession> sessions = userSessionMapper.listActive(userId, now);
        List<SessionView> views = new ArrayList<>(sessions.size());
        for (UserSession session : sessions) {
            String fingerprint = null;
            String deviceName = null;
            String platform = null;
            if (session.getDeviceId() != null) {
                UserDevice device = userDeviceMapper.findOwnedById(session.getDeviceId(), userId);
                if (device != null) {
                    fingerprint = device.getDeviceId();
                    deviceName = device.getDeviceModel();
                    platform = device.getPlatform();
                }
            }
            views.add(new SessionView(
                    session.getId(),
                    fingerprint,
                    deviceName,
                    platform,
                    session.getIpAddress(),
                    session.getIssuedAt(),
                    null,
                    currentSessionId != null && currentSessionId.equals(session.getId())));
        }
        return views;
    }

    /**
     * 吊销指定会话（API_SPEC §3.1.11）。
     *
     * <p>不允许吊销当前会话（契约）：当前会话要用登出接口，否则用户点完「下线」自己也被踢出，
     * 却看不到任何结果页。
     */
    public void revokeSession(Long userId, Long currentSessionId, Long sessionId) {
        UserSession session = userSessionMapper.findOwnedById(sessionId, userId);
        if (session == null || session.isDead(clock.instant())) {
            throw new BizException(ErrorCode.SESSION_NOT_FOUND, "会话不存在或已失效");
        }
        if (sessionId.equals(currentSessionId)) {
            throw new BizException(ErrorCode.CONFLICT, "不能吊销当前会话，请使用退出登录");
        }
        Instant now = clock.instant();
        tx.revokeSession(sessionId, UserSession.REVOKE_USER_ACTION, now);
        audit(AuditLog.ACTOR_USER, userId, null, "auth.session_revoke",
                "user_session", sessionId, AuditLog.RESULT_SUCCESS, null, session.getTenantId());
    }

    // ------------------------------------------------------------------ 内部

    /** 统一的审计写入；失败只告警不让业务失败（见 {@link AuthTx#logAudit}）。 */
    private void audit(String actorType, Long actorId, String actorName, String action,
                       String resourceType, Long resourceId, String result, String reason, Long tenantId) {
        AuditLog entry = new AuditLog();
        entry.setTenantId(tenantId);
        entry.setActorType(actorType);
        entry.setActorId(actorId);
        entry.setActorName(actorName);
        entry.setAction(action);
        entry.setResourceType(resourceType);
        entry.setResourceId(resourceId);
        entry.setResult(result);
        entry.setReason(reason);
        entry.setDetail("{}");
        tx.logAudit(entry);
    }

    /** 发信并记录投递结果；{@link MailSender#send} 不抛异常，所以这里只需读结果。 */
    private void sendMail(Long userId, String toEmail, String mailType, String subject, String body) {
        MailSender.SendResult result = mailSender.send(
                new MailSender.MailMessage(toEmail, mailType, subject, body));

        MailSendLog entry = new MailSendLog();
        entry.setUserId(userId);
        entry.setToEmail(toEmail);
        entry.setMailType(mailType);
        entry.setSubject(subject);
        entry.setProvider(result.provider());
        entry.setMessageId(result.messageId());
        entry.setSendStatus(result.sendStatus());
        entry.setFailReason(result.failReason());
        tx.logMail(entry);
    }

    private UserView toView(AppUser user) {
        String avatarUrl = null;
        UserProfile profile = userProfileMapper.findByUserId(user.getId());
        if (profile != null && profile.getAvatarMediaId() != null) {
            avatarUrl = "/api/v1/media/" + profile.getAvatarMediaId();
        }
        return new UserView(user.getId(), user.getTenantId(), user.getEmail(), user.getDisplayName(),
                user.getStatus(), user.hasVerifiedEmail(), avatarUrl);
    }

    /** 6 位数字验证码（含前导零）。 */
    private static String nextVerifyCode() {
        return String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
    }

    /**
     * 租户编码：{@code T} + 12 位大写字母数字。
     *
     * <p>不用自增 id 拼串：那会把「平台有多少租户」泄露给任何看到编码的人。
     * 有唯一索引 {@code ux_tenant_code} 兜底，撞了会抛 {@code DuplicateKeyException}——
     * 32^12 的空间下这个概率可以忽略，真撞了让用户重试即可。
     */
    private static String nextTenantCode() {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder sb = new StringBuilder(13).append('T');
        for (int i = 0; i < 12; i++) {
            sb.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    private static String defaultTenantName(String displayName) {
        String base = displayName == null ? "" : displayName.strip();
        if (base.isEmpty()) {
            base = "用户";
        }
        return base.length() > 120 ? base.substring(0, 120) : base;
    }
}
