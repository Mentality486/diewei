package com.diewei.application.billing;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.port.PasswordHasher;
import com.diewei.domain.user.entity.DataDeletionRequest;
import com.diewei.domain.user.entity.UserSession;
import com.diewei.domain.user.mapper.AppUserMapper;
import com.diewei.domain.user.mapper.DataDeletionRequestMapper;
import com.diewei.domain.user.mapper.UserSessionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 账号注销申请的受理、查询与撤销。
 *
 * <p><b>三个动作的业务语义（契约 §Account）</b>：
 * <ol>
 *   <li><b>申请</b>：校验密码 → 建 COOLING 申请（执行时刻 +7 天）→ 账号置
 *       {@code PENDING_DELETION} → 吊销全部会话。立即吊销会话的理由：用户既然申请注销，
 *       留在别的设备上的登录态就不该继续能用；而「冷静期内还能反悔」是靠
 *       {@code /cancel} 重新登录来实现的，不需要保留旧会话。</li>
 *   <li><b>查询</b>：{@code PENDING_DELETION} 状态下仍可调用（1103 的例外），
 *       用来展示冷静期还剩多久。</li>
 *   <li><b>撤销</b>：仅 COOLING 可撤；已开始执行返回 1905。撤销后账号恢复 {@code ACTIVE}。</li>
 * </ol>
 *
 * <p><b>为什么是 7 天</b>：契约写死 7 天（{@code execute_at = now() + 7d}），
 * 不是配置项。冷静期长短是产品承诺，让运维改配置意味着「同一份协议对不同用户不一样」。
 *
 * <p><b>为什么申请要 {@code auth.password} 限流档</b>：注销不可逆，必须要求重新输入密码
 * （防的是「手机被人捡到、锁屏没锁、Token 还能用」）。密码错返 {@code 1907}。
 *
 * <p><b>为什么「重复申请」返 1906 而不是幂等返回当前申请</b>：契约明确
 * {@code Idempotency: 已有 COOLING 申请时返回 1906（不重复创建）}。区别在于
 * 「取消续费」那种操作重复做没有副作用，而重复申请注销说明用户没意识到自己已经申请过——
 * 把真实状态告诉他（1906 的 message 会带剩余天数），比悄悄返回一个 200 更安全。
 */
@Service
public class AccountDeletionService {

    private static final Logger log = LoggerFactory.getLogger(AccountDeletionService.class);

    /** 冷静期长度。契约写死 7 天。 */
    static final Duration COOLING_OFF = Duration.ofDays(7);

    /** 一次扫描最多处理多少条（避免一次把整天的申请都拉进内存）。 */
    static final int SWEEP_BATCH = 20;

    static final String STATUS_ACTIVE = "ACTIVE";
    static final String STATUS_PENDING_DELETION = "PENDING_DELETION";

    private final DataDeletionRequestMapper requestMapper;
    private final AppUserMapper appUserMapper;
    private final UserSessionMapper sessionMapper;
    private final PasswordHasher passwordHasher;
    private final SubjectHasher subjectHasher;
    private final BillingAudit audit;
    private final java.time.Clock clock;

    public AccountDeletionService(DataDeletionRequestMapper requestMapper,
                                  AppUserMapper appUserMapper,
                                  UserSessionMapper sessionMapper,
                                  PasswordHasher passwordHasher,
                                  SubjectHasher subjectHasher,
                                  BillingAudit audit,
                                  java.time.Clock clock) {
        this.requestMapper = requestMapper;
        this.appUserMapper = appUserMapper;
        this.sessionMapper = sessionMapper;
        this.passwordHasher = passwordHasher;
        this.subjectHasher = subjectHasher;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * 提交注销申请。
     *
     * <p>顺序刻意是「先校验密码、再查重、最后写库」：密码错的时候不该泄露
     * 「你其实已经申请过一次了」——那等于给撞库者一个免费的状态探测。
     *
     * <p><b>为什么保留当前会话、只吊销其它设备的会话</b>（第 8 批 smoke_billing 抓出来的死路）：
     * 契约同时要求「申请时吊销全部会话」与「冷静期内可撤销」，而登录在
     * {@code PENDING_DELETION} 下被 1113 拦死（{@code AuthService} 的 login 与 refresh 两处）。
     * 三条一起成立时，用户提交申请的那一刻就把自己锁在门外——access token 最长 15 分钟，
     * 之后既登不进来、旧票又全废，撤销接口永远调不到，7 天后账号必然被删。
     * 「冷静期能反悔」是这条产品线的全部价值，不能靠运气实现。
     * 折中方案是保留发起申请的那台设备：它已经用密码确认过身份，也是用户最可能回来看状态的地方。
     *
     * @param currentSessionId 当前会话 id（不吊销它），可为 null（解析不出身份时退化为吊销全部）
     */
    @Transactional
    public AccountDeletionView request(Long tenantId, Long userId, String password, String reason,
                                       Long currentSessionId) {
        var user = appUserMapper.selectById(userId);
        if (user == null || !tenantId.equals(user.getTenantId())) {
            // 认证链路上 userId 一定存在；走到这里说明账号已被并发删除。
            throw new BizException(ErrorCode.UNAUTHENTICATED, "登录状态已失效，请重新登录");
        }
        String hash = user.getPasswordHash();
        if (hash == null || !passwordHasher.matches(password, hash)) {
            throw new BizException(ErrorCode.PASSWORD_MISMATCH, "密码不正确");
        }

        DataDeletionRequest active = requestMapper.findActive(tenantId, userId);
        if (active != null) {
            throw coolingOff(active);
        }

        Instant now = clock.instant();
        DataDeletionRequest request = new DataDeletionRequest();
        request.setTenantId(tenantId);
        request.setUserId(userId);
        request.setSubjectHash(subjectHasher.hash(tenantId, userId));
        request.setScopeType(DataDeletionRequest.SCOPE_FULL_ACCOUNT);
        request.setReason(trimToNull(reason, 200));
        request.setStatus(DataDeletionRequest.STATUS_PENDING);
        request.setRequestedAt(now);
        request.setExecuteAt(now.plus(COOLING_OFF).truncatedTo(ChronoUnit.SECONDS));

        // 并发点：两个请求同时通过上面的 findActive，插入时撞 ux_deletion_active。
        // ON CONFLICT DO NOTHING 让第二个静默失败，再回查一次拿到真实申请。
        if (requestMapper.insertIgnoreActive(request) == 0) {
            DataDeletionRequest existing = requestMapper.findActive(tenantId, userId);
            if (existing != null) {
                throw coolingOff(existing);
            }
            // 极端情况：撞了唯一索引但查不到进行中的——说明刚被撤销或执行完，让用户重试。
            throw new BizException(ErrorCode.CONFLICT, "注销申请状态已变化，请刷新后重试");
        }

        appUserMapper.updateStatus(userId, STATUS_PENDING_DELETION, now);
        // 吊销其它设备的会话，保留当前这条：否则冷静期内既登不回来（1113）、
        // 旧票也全废，撤销接口就永远调不到（见方法注释）。
        int revoked = sessionMapper.revokeAllOfUser(userId, currentSessionId,
                UserSession.REVOKE_USER_ACTION, now);

        audit.record(tenantId, userId, BillingAudit.RESOURCE_ACCOUNT_DELETION, "request_deletion",
                request.getId(), java.util.Map.of("executeAt", request.getExecuteAt().toString(),
                        "revokedSessions", revoked,
                        "keptSession", currentSessionId == null ? "none" : String.valueOf(currentSessionId)));
        log.info("账号注销申请已受理 tenantId={} userId={} requestId={} executeAt={} revokedSessions={} keptSession={}",
                tenantId, userId, request.getId(), request.getExecuteAt(), revoked, currentSessionId);

        return AccountDeletionMappings.toView(request);
    }

    /**
     * 查询当前状态。
     *
     * <p>没有申请记录时返回 {@code null}（契约 err 里有 1904，但那是「按 id 查一个不存在的申请」；
     * 这里的语义是「我的注销状态」，没申请过就是空，不该报错——App 首页会无条件拉一次）。
     */
    public AccountDeletionView status(Long tenantId, Long userId) {
        DataDeletionRequest latest = requestMapper.findLatest(tenantId, userId);
        return latest == null ? null : AccountDeletionMappings.toView(latest);
    }

    /**
     * 撤销申请。
     *
     * <p>三种返回：
     * <ul>
     *   <li>没有申请 → 1904；</li>
     *   <li>已 CANCELLED / SUCCEEDED / FAILED → 幂等返回当前状态（契约「已撤销再撤销返回当前状态」）；</li>
     *   <li>RUNNING → 1905（数据正在删，撤回只会得到一个半删账号）。</li>
     * </ul>
     */
    @Transactional
    public AccountDeletionView cancel(Long tenantId, Long userId) {
        DataDeletionRequest latest = requestMapper.findLatest(tenantId, userId);
        if (latest == null) {
            throw new BizException(ErrorCode.DELETION_REQUEST_NOT_FOUND, "没有可撤销的注销申请");
        }
        if (DataDeletionRequest.STATUS_RUNNING.equals(latest.getStatus())) {
            throw new BizException(ErrorCode.DELETION_ALREADY_EXECUTED,
                    "注销已开始执行，无法撤销。如仍需使用请重新注册（同一邮箱在数据清除完成后可再次注册）");
        }
        if (!DataDeletionRequest.STATUS_PENDING.equals(latest.getStatus())
                && !DataDeletionRequest.STATUS_SCHEDULED.equals(latest.getStatus())) {
            // CANCELLED / SUCCEEDED / FAILED：幂等返回
            return AccountDeletionMappings.toView(latest);
        }

        Instant now = clock.instant();
        if (requestMapper.cancel(latest.getId(), now) == 0) {
            // 抢输：同时有人把它推进到了 RUNNING。
            DataDeletionRequest after = requestMapper.findLatest(tenantId, userId);
            if (after != null && DataDeletionRequest.STATUS_RUNNING.equals(after.getStatus())) {
                throw new BizException(ErrorCode.DELETION_ALREADY_EXECUTED, "注销已开始执行，无法撤销");
            }
            return after == null ? null : AccountDeletionMappings.toView(after);
        }
        appUserMapper.updateStatus(userId, STATUS_ACTIVE, now);

        audit.record(tenantId, userId, BillingAudit.RESOURCE_ACCOUNT_DELETION, "cancel_deletion",
                latest.getId(), java.util.Map.of());
        log.info("账号注销申请已撤销 tenantId={} userId={} requestId={}", tenantId, userId, latest.getId());
        return AccountDeletionMappings.toView(requestMapper.findLatest(tenantId, userId));
    }

    /** 到期扫描的取数（供 {@code AccountDeletionSweeper} 使用）。 */
    public List<DataDeletionRequest> listDue(int limit) {
        return requestMapper.listDue(clock.instant(), Math.min(Math.max(limit, 1), SWEEP_BATCH));
    }

    /**
     * 排期：PENDING/SCHEDULED → 保持 SCHEDULED，然后调用方投递任务。
     *
     * <p>返回 {@code true} 表示本次由我推进，可以投递；{@code false} 表示别人先推进了。
     */
    @Transactional
    public boolean markScheduled(Long id) {
        return requestMapper.markScheduled(id) > 0;
    }

    private BizException coolingOff(DataDeletionRequest active) {
        // 算的是「离执行还有多久」，不是「提交了多久」——用户真正关心的是还剩几天能反悔。
        // 向上取整：剩 6 天 23 小时说成「还剩 7 天」符合直觉，说「还剩 6 天」会让人
        // 以为少了一天；不足一天时至少也要说「不到 1 天」而不是 0 天。
        long seconds = Math.max(0, java.time.Duration.between(clock.instant(), active.getExecuteAt()).getSeconds());
        long days = (seconds + 86_399) / 86_400;
        return new BizException(ErrorCode.DELETION_COOLING_OFF,
                "你已提交过注销申请，仍在冷静期内：还剩 " + Math.max(days, 1) + " 天（到期时间 "
                        + active.getExecuteAt() + "）。如需放弃注销请调用撤销接口");
    }

    private static String trimToNull(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) : trimmed;
    }
}
