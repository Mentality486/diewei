package com.diewei.application.auth;

import com.diewei.common.api.RequestIdHolder;
import com.diewei.common.util.Emails;
import com.diewei.domain.billing.entity.QuotaAccount;
import com.diewei.domain.billing.entity.QuotaTransaction;
import com.diewei.domain.billing.mapper.QuotaAccountMapper;
import com.diewei.domain.billing.mapper.QuotaTransactionMapper;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.entity.MailSendLog;
import com.diewei.domain.system.mapper.AuditLogMapper;
import com.diewei.domain.system.mapper.MailSendLogMapper;
import com.diewei.domain.tenant.entity.Tenant;
import com.diewei.domain.tenant.mapper.TenantMapper;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.entity.UserProfile;
import com.diewei.domain.user.entity.UserSession;
import com.diewei.domain.user.entity.UserSetting;
import com.diewei.domain.user.mapper.AppUserMapper;
import com.diewei.domain.user.mapper.UserProfileMapper;
import com.diewei.domain.user.mapper.UserSessionMapper;
import com.diewei.domain.user.mapper.UserSettingMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * 认证流程的事务边界。
 *
 * <p><b>为什么单独成类而不是在 {@code AuthService} 上标 {@code @Transactional}</b>：
 * 认证里有大量「写完之后必须抛异常」的路径——登录失败要累加失败计数然后返回 401，
 * 检测到 refresh 重放要吊销整族然后返回 1107。如果这些写操作和业务异常在同一个事务里，
 * 异常一出事务回滚，<b>失败计数和吊销动作会被一起撤销</b>：
 * <ul>
 *   <li>失败计数不涨 → 连续 5 次锁定永远不会触发（爆破防护形同虚设）；</li>
 *   <li>重放检测的吊销被回滚 → 攻击者拿到旧票可以无限刷新。</li>
 * </ul>
 * 所以这些「必须留下痕迹」的写操作一律 {@code REQUIRES_NEW}；
 * 账号创建这类「要么全成要么全不成」的操作仍走普通事务。
 *
 * <p>另外 {@code @Transactional} 靠代理生效，同类内自调用不走代理，所以必须放在独立 Bean 上。
 */
@Slf4j
@Component
public class AuthTx {

    private final TenantMapper tenantMapper;
    private final AppUserMapper appUserMapper;
    private final UserProfileMapper userProfileMapper;
    private final UserSettingMapper userSettingMapper;
    private final UserSessionMapper userSessionMapper;
    private final QuotaAccountMapper quotaAccountMapper;
    private final QuotaTransactionMapper quotaTransactionMapper;
    private final AuditLogMapper auditLogMapper;
    private final MailSendLogMapper mailSendLogMapper;

    public AuthTx(TenantMapper tenantMapper,
                  AppUserMapper appUserMapper,
                  UserProfileMapper userProfileMapper,
                  UserSettingMapper userSettingMapper,
                  UserSessionMapper userSessionMapper,
                  QuotaAccountMapper quotaAccountMapper,
                  QuotaTransactionMapper quotaTransactionMapper,
                  AuditLogMapper auditLogMapper,
                  MailSendLogMapper mailSendLogMapper) {
        this.tenantMapper = tenantMapper;
        this.appUserMapper = appUserMapper;
        this.userProfileMapper = userProfileMapper;
        this.userSettingMapper = userSettingMapper;
        this.userSessionMapper = userSessionMapper;
        this.quotaAccountMapper = quotaAccountMapper;
        this.quotaTransactionMapper = quotaTransactionMapper;
        this.auditLogMapper = auditLogMapper;
        this.mailSendLogMapper = mailSendLogMapper;
    }

    /**
     * 账号创建的全部落库动作（租户、用户、资料、设置、初始额度、赠送流水）。
     *
     * <p>契约要求这一组在<b>同一事务</b>内（API_SPEC §3.1.1）：任一失败都必须整体回退，
     * 否则会出现「用户建好了但额度没送」或「租户孤立无用户」这类只能人工修数据才能收拾的局面。
     *
     * @param tenant      已设好 code/name 的租户实体（id 由库生成后回填）
     * @param user        已设好基础字段的用户实体（tenantId 在这里填入）
     * @param profile     资料默认行
     * @param setting     设置默认行
     * @param signupQuota 注册赠送额度；{@code <= 0} 表示不赠送（credit_rule 未配置时）
     * @return 生成后的租户 id
     */
    @Transactional
    public Long createAccount(Tenant tenant,
                              AppUser user,
                              UserProfile profile,
                              UserSetting setting,
                              long signupQuota) {
        tenantMapper.insert(tenant);
        Long tenantId = tenant.getId();
        if (tenantId == null) {
            throw new IllegalStateException(
                    "租户创建后未回填 id：检查 mybatis-plus 的 id-type 与 useGeneratedKeys 配置");
        }

        user.setTenantId(tenantId);
        appUserMapper.insert(user);
        Long userId = user.getId();
        if (userId == null) {
            throw new IllegalStateException("用户创建后未回填 id");
        }

        profile.setTenantId(tenantId);
        profile.setUserId(userId);
        userProfileMapper.insert(profile);

        setting.setTenantId(tenantId);
        setting.setUserId(userId);
        userSettingMapper.insert(setting);

        if (signupQuota > 0) {
            QuotaAccount account = new QuotaAccount();
            account.setTenantId(tenantId);
            account.setUserId(userId);
            account.setQuotaType("TOKEN");
            account.setTotalGranted(signupQuota);
            account.setUsedAmount(0L);
            account.setReservedAmount(0L);
            // available_amount 由触发器 trg_quota_account_guard 重算，这里写 0 只是占位
            account.setAvailableAmount(0L);
            account.setStatus("ACTIVE");
            quotaAccountMapper.insert(account);
            Long accountId = account.getId();
            if (accountId == null) {
                throw new IllegalStateException("额度账户创建后未回填 id");
            }

            QuotaTransaction tx = new QuotaTransaction();
            tx.setTenantId(tenantId);
            tx.setUserId(userId);
            tx.setAccountId(accountId);
            tx.setQuotaType("TOKEN");
            tx.setTxType(QuotaTransaction.TX_GRANT);
            tx.setAmount(signupQuota);
            tx.setBalanceAfter(signupQuota);
            // 幂等键在租户内唯一；用 tenantId 而非 userId，语义是「一租户一次注册赠送」
            tx.setIdempotencyKey("grant:signup:" + tenantId);
            tx.setRefType("SIGNUP");
            tx.setRemark("注册赠送（credit_rule: cr:signup）");
            quotaTransactionMapper.insert(tx);
        }
        return tenantId;
    }

    /**
     * 记一次登录失败并在达到阈值时上锁。
     *
     * <p>{@code REQUIRES_NEW}：调用方随后会抛 401/423，若共用一个事务这次累加会被回滚。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordLoginFailure(Long userId, int threshold, Instant lockUntil, Instant now) {
        appUserMapper.recordLoginFailure(userId, threshold, lockUntil, now);
    }

    /** 登录成功：清零计数、解锁定、刷新 last_login_at。失败不该影响登录本身，故独立事务。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordLoginSuccess(Long userId, Instant now) {
        appUserMapper.recordLoginSuccess(userId, now);
    }

    /**
     * 写入一条会话并回填 id（access token 的 {@code sid} 需要它）。
     *
     * <p>用普通事务而非 {@code REQUIRES_NEW}：签发令牌是登录/刷新的正常路径，
     * 外层后续失败应当一起回退，否则会留下一张无人持有的会话行。
     */
    @Transactional
    public Long createSession(UserSession session) {
        userSessionMapper.insert(session);
        Long id = session.getId();
        if (id == null) {
            throw new IllegalStateException("会话创建后未回填 id，access token 的 sid 将为空");
        }
        return id;
    }

    /**
     * 吊销整个刷新令牌家族。
     *
     * <p>{@code REQUIRES_NEW} 是安全要求而非性能选择：检测到重放后调用方立刻抛 1107，
     * 若吊销与异常同事务，回滚等于<b>把刚做完的止血撤销掉</b>。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int revokeFamily(String familyId, String reason, Instant now) {
        return userSessionMapper.revokeFamily(familyId, reason, now);
    }

    /**
     * 轮换：把旧会话置为 ROTATED 并插入新会话，两步在同一事务内。
     *
     * <p>不能分两次调用：若「吊销旧」成功而「插入新」失败，用户会在刷新途中被静默登出——
     * 客户端拿到的是异常，而服务端已经没有可用会话了。
     *
     * @return 新会话 id（access token 的 {@code sid}）
     */
    @Transactional
    public Long rotateSession(Long oldSessionId, UserSession newSession, Instant now) {
        userSessionMapper.revoke(oldSessionId, UserSession.REVOKE_ROTATED, now);
        return createSession(newSession);
    }

    /** 吊销单个会话；已吊销的不重复处理（SQL 自带 {@code revoked_at IS NULL}）。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeSession(Long sessionId, String reason, Instant now) {
        userSessionMapper.revoke(sessionId, reason, now);
    }

    /**
     * 吊销某用户全部（或除指定会话外的）会话。
     *
     * <p>{@code REQUIRES_NEW}：改密成功后要踢掉其它设备，而改密本身可能因后续步骤失败回滚；
     * 「已经泄露的旧密码对应的会话」不能因为回滚而继续可用。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int revokeAllOfUser(Long userId, Long keepSessionId, String reason, Instant now) {
        return userSessionMapper.revokeAllOfUser(userId, keepSessionId, reason, now);
    }

    /** 更新密码哈希。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void updatePasswordHash(Long userId, String passwordHash, Instant now) {
        appUserMapper.updatePasswordHash(userId, passwordHash, now);
    }

    /** 标记邮箱已验证。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markEmailVerified(Long userId, Instant now) {
        appUserMapper.markEmailVerified(userId, now);
    }

    /**
     * 写一条审计日志（登录、登录失败、改密、登出等）。
     *
     * <p>{@code REQUIRES_NEW}：安全红线要求「敏感操作全部进 {@code audit_log}」（AGENTS.md §9.6），
     * 而登录失败、改密这类动作的调用方随后会抛业务异常。若与异常同事务，
     * 审计记录会随回滚一起消失——<b>最该被审计的失败尝试恰好一条都记不下来</b>。
     *
     * <p>本方法**吞掉异常**并只记录日志：审计写失败不应让登录失败变成 500，
     * 但也不能静默——所以落 {@code log.error} 由告警规则接走。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logAudit(AuditLog entry) {
        // request_id 统一在这里补，不让每个调用方各写一遍：
        // AGENTS.md §6.5 要求 requestId 贯穿日志、model_usage、audit_log，
        // 而调用方（AuthService 的 audit()）在深层私有方法里，拿不到也不该关心入口上下文。
        if (entry.getRequestId() == null || entry.getRequestId().isBlank()) {
            String rid = RequestIdHolder.current();
            entry.setRequestId(rid.isBlank() ? null : rid);
        }
        try {
            auditLogMapper.insert(entry);
        } catch (RuntimeException ex) {
            log.error("审计日志写入失败 action={} result={}", entry.getAction(), entry.getResult(), ex);
        }
    }

    /**
     * 记录一封外发邮件（验证码、重置链接）。
     *
     * <p>同 {@link #logAudit}：{@code REQUIRES_NEW} + 吞异常。邮件发不出去不该让注册失败，
     * 但必须留下可查的痕迹，否则「用户说没收到」无从排查（R-EXT-05）。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logMail(MailSendLog entry) {
        if (entry.getRequestId() == null || entry.getRequestId().isBlank()) {
            String rid = RequestIdHolder.current();
            entry.setRequestId(rid.isBlank() ? null : rid);
        }
        try {
            mailSendLogMapper.insert(entry);
        } catch (RuntimeException ex) {
            log.error("邮件投递记录写入失败 to={} type={}", Emails.mask(entry.getToEmail()), entry.getMailType(), ex);
        }
    }
}
