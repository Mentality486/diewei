package com.diewei.application.admin.user;

import com.diewei.application.admin.AdminAudit;
import com.diewei.application.billing.QuotaQueryService;
import com.diewei.application.billing.QuotaSummaryView;
import com.diewei.application.billing.UsageQueryService;
import com.diewei.application.billing.UsageSummaryView;
import com.diewei.application.common.PlanResolver;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.PageQuery;
import com.diewei.common.port.ExpiringStore;
import com.diewei.domain.billing.entity.QuotaAccount;
import com.diewei.domain.billing.entity.QuotaTransaction;
import com.diewei.domain.billing.mapper.AdminQuotaAdjustMapper;
import com.diewei.domain.billing.mapper.QuotaAccountMapper;
import com.diewei.domain.billing.mapper.QuotaTransactionMapper;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.entity.UserDevice;
import com.diewei.domain.user.mapper.AdminUserStatsMapper;
import com.diewei.domain.user.mapper.AppUserMapper;
import com.diewei.domain.user.mapper.UserDeviceMapper;
import com.diewei.domain.user.mapper.UserSessionMapper;
import com.diewei.domain.user.model.AdminUserListRow;
import com.diewei.domain.user.model.ErrorCountRow;
import com.diewei.domain.user.model.UserStatRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 后台用户管理（契约 §25：{@code /api/v1/admin/users**}，8 个端点）。
 *
 * <p><b>这一类的核心约束是「能看元数据，不能看内容」</b>：运营要封禁一个人、
 * 要给他补额度、要查他最近踩了什么错误，这些都不需要读到聊天正文。
 * 所以本类不 import 任何 {@code conversation} 域的 Mapper，消息数只能经
 * {@code AdminUserStatsMapper} 拿 {@code COUNT}——这条边界靠依赖关系保证，
 * 而不是靠每个方法自觉。
 *
 * <p><b>管理员没有租户</b>：{@code TenantContext.tenantId()} 在管理员上下文里会抛
 * {@code FORBIDDEN}，所以凡是要租户的地方都从<b>被操作用户那一行</b>取
 * （{@code app_user.tenant_id}），既不越权也不炸。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminUserService {

    /** 契约里 {@code recentErrorCodes} 的上限（{@code api_schemas.py}：「最多 5 项」）。 */
    private static final int RECENT_ERROR_LIMIT = 5;

    /** 错误码按「最近 30 天」统计（契约原文）。 */
    private static final int RECENT_ERROR_DAYS = 30;

    /** 额度调整幂等键的 Redis 前缀（与 {@code QuotaService} 的键空间隔开，见类内注释）。 */
    private static final String ADJUST_KEY_PREFIX = "admin:quota-adjust:";

    /** 流水表 {@code idempotency_key} 列宽 128；这里再套一层前缀与业务流水区分。 */
    private static final String ADJUST_TX_KEY_PREFIX = "admin:adjust:";

    /** 幂等窗口 1 小时：契约原文「（Redis 1h）」。 */
    private static final Duration ADJUST_IDEMPOTENCY_TTL = Duration.ofHours(1);

    /** 契约里 {@code UserStatusUpdateRequest.status} 只允许这两个值。 */
    private static final List<String> WRITABLE_STATUSES = List.of("ACTIVE", "DISABLED");

    /** 列表筛选允许的状态（库 {@code ck_app_user_status} 的四值）。 */
    private static final List<String> FILTERABLE_STATUSES =
            List.of("ACTIVE", "LOCKED", "DISABLED", "PENDING_DELETION");

    /** 契约里 {@code quotaType} 的三值（与 {@code ck_quota_type} 一致）。 */
    private static final List<String> QUOTA_TYPES = List.of("TOKEN", "STORAGE", "CALL");

    /** 「本月」按业务时区算，与 {@code UsageQueryService} 的口径一致。 */
    private static final ZoneId BIZ_ZONE = ZoneId.of("Asia/Shanghai");

    /** 吊销原因。库列是 {@code VARCHAR(64)} 且无 CHECK 约束，可自定义。 */
    private static final String ADMIN_REVOKE = "ADMIN_REVOKE";

    private final AppUserMapper appUserMapper;
    private final AdminUserStatsMapper statsMapper;
    private final UserDeviceMapper userDeviceMapper;
    private final UserSessionMapper userSessionMapper;
    private final QuotaAccountMapper quotaAccountMapper;
    private final QuotaTransactionMapper quotaTransactionMapper;
    private final AdminQuotaAdjustMapper quotaAdjustMapper;
    private final QuotaQueryService quotaQueryService;
    private final UsageQueryService usageQueryService;
    private final PlanResolver planResolver;
    private final AdminAudit adminAudit;
    private final ExpiringStore expiringStore;
    private final Clock clock;

    // ------------------------------------------------------------------ 列表 / 详情

    /**
     * 用户列表（契约 {@code GET /admin/users}）。
     *
     * <p><b>N+1 是这里唯一的性能风险</b>：一页 20 个用户，若逐个查 Agent 数、
     * 设备数、消息数、token 用量就是 80 次往返。所以先取一页用户，再用
     * {@code IN (...)} 一次取齐各类计数——{@code AdminUserStatsMapper} 的方法都是这个形状。
     * 空页时直接短路，因为 {@code IN ()} 是语法错误而不是「空集」。
     */
    public AdminUserViews.AdminUserList list(String keyword, String status, String planCode,
                                             Integer page, Integer size) {
        PageQuery pq = PageQuery.of(page, size);

        String normalizedStatus = AdminUserViews.normalizeEnum(status);
        if (normalizedStatus != null && !FILTERABLE_STATUSES.contains(normalizedStatus)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "status 取值非法，允许：" + String.join("/", FILTERABLE_STATUSES));
        }

        // FREE 不是一条订阅行而是「没有生效订阅」，必须走 NOT EXISTS 分支，
        // 否则筛 FREE 永远查不出人（注册时不会写 subscription 行，见 PlanResolver）。
        String normalizedPlan = AdminUserViews.normalizeEnum(planCode);
        boolean freePlan = "FREE".equals(normalizedPlan);
        String planFilter = freePlan ? null : normalizedPlan;

        String trimmedKeyword = keyword == null || keyword.isBlank() ? null : keyword.trim();

        List<AdminUserListRow> rows = statsMapper.listPage(trimmedKeyword, normalizedStatus,
                planFilter, freePlan, pq.size(), pq.offset());
        long total = statsMapper.countPage(trimmedKeyword, normalizedStatus, planFilter, freePlan);

        List<Long> ids = new ArrayList<>(rows.size());
        for (AdminUserListRow row : rows) {
            ids.add(row.getId());
        }

        TenantScoped scoped = new TenantScoped(ids);
        Map<Long, Long> agents = scoped.counts(StatKind.AGENT);
        Map<Long, Long> devices = scoped.counts(StatKind.DEVICE);
        Map<Long, Long> messages = scoped.counts(StatKind.MESSAGE);
        Map<Long, Long> tokens = scoped.counts(StatKind.TOKEN_THIS_MONTH);
        Map<Long, List<AdminUserViews.ErrorCountDto>> errors = scoped.recentErrors();

        List<AdminUserViews.AdminUserDto> items = new ArrayList<>(rows.size());
        for (AdminUserListRow row : rows) {
            items.add(toDto(row, agents, devices, messages, tokens, errors));
        }
        return new AdminUserViews.AdminUserList(items, total, pq.page(), pq.size());
    }

    /**
     * 用户详情（契约 {@code GET /admin/users/{id}}）。
     *
     * <p>与列表用同一套计数逻辑（同一份 SQL），只是只有一个 id。
     * 不给详情单独写一套「一次查齐」的 SQL：两处口径一旦分叉，
     * 就会出现「列表说 3 个 Agent、点进去说 2 个」这种没人能解释的差异。
     */
    public AdminUserViews.AdminUserDto detail(Long userId) {
        AppUser user = requireEndUser(userId);

        TenantScoped scoped = new TenantScoped(List.of(userId));
        Map<Long, Long> agents = scoped.counts(StatKind.AGENT);
        Map<Long, Long> devices = scoped.counts(StatKind.DEVICE);
        Map<Long, Long> messages = scoped.counts(StatKind.MESSAGE);
        Map<Long, Long> tokens = scoped.counts(StatKind.TOKEN_THIS_MONTH);
        Map<Long, List<AdminUserViews.ErrorCountDto>> errors = scoped.recentErrors();

        AdminUserListRow row = new AdminUserListRow();
        row.setId(user.getId());
        row.setTenantId(user.getTenantId());
        row.setEmail(user.getEmail());
        row.setDisplayName(user.getDisplayName());
        row.setStatus(user.getStatus());
        row.setPlanCode(planResolver.planCodeOf(user.getTenantId(), userId));
        row.setCreatedAt(user.getCreatedAt());
        row.setLastLoginAt(user.getLastLoginAt());

        return toDto(row, agents, devices, messages, tokens, errors);
    }

    // ------------------------------------------------------------------ 状态变更

    /**
     * 封禁 / 解封（契约 {@code PATCH /admin/users/{id}/status}）。
     *
     * <p><b>为什么「吊销会话」是默认建议开启的</b>：access token 的有效期是 15 分钟，
     * 只改 {@code app_user.status} 的话，被封禁的人手里的 token 还能再用最多 15 分钟
     * （契约原文：「否则最长 15 分钟仍可访问」）。所以 {@code revokeSessions=true} 时就地吊销。
     *
     * <p><b>不保留任何会话</b>（{@code keepSessionId} 传 {@code null}）：封禁是运营
     * 对<b>别人</b>的操作，不存在「保留操作者当前会话」的需求——那个参数是给用户
     * 自己改密码用的。
     *
     * <p><b>幂等</b>：契约把该接口标成「设置目标状态（幂等）」。目标状态已经等于
     * 请求状态时照常返回当前视图，但仍写一条审计——重复点击与「又封了一次」
     * 在运维视角是两件事，审计里都该能看到动作发生过。
     */
    @Transactional
    public AdminUserViews.AdminUserDto updateStatus(Long adminId, Long userId,
                                                    AdminUserViews.UserStatusUpdateRequest request) {
        if (request == null) {
            // @RequestBody 缺省 required=true，正常请求到不了这里；写成显式 400 而不是
            // 让后面的 request.reason() 抛 NPE——NPE 会被统一异常处理器吞成 500，
            // 前端只能看到「服务器错误」，而真实原因是「没带请求体」。
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        AppUser user = requireEndUser(userId);
        String actorName = actorNameOf(adminId);

        String target = AdminUserViews.normalizeEnum(request.status());
        if (target == null || !WRITABLE_STATUSES.contains(target)) {
            throw new BizException(ErrorCode.USER_STATE_INVALID,
                    "目标状态只能是 ACTIVE 或 DISABLED：LOCKED 由登录失败策略写入、"
                            + "PENDING_DELETION 由用户自己申请，均不可由后台手工设置",
                    Map.of("supportedStatus", WRITABLE_STATUSES,
                            "currentStatus", String.valueOf(user.getStatus())));
        }
        String reason = requireReason(request.reason());
        boolean revokeSessions = Boolean.TRUE.equals(request.revokeSessions());

        Instant now = clock.instant();
        String before = user.getStatus();

        appUserMapper.updateStatus(userId, target, now);
        int revoked = revokeSessions
                ? userSessionMapper.revokeAllOfUser(userId, null, ADMIN_REVOKE, now)
                : 0;

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("fromStatus", before);
        detail.put("toStatus", target);
        detail.put("revokeSessions", revokeSessions);
        detail.put("revokedSessionCount", revoked);
        detail.put("targetUserId", userId);
        detail.put("targetTenantId", user.getTenantId());
        adminAudit.record(user.getTenantId(), adminId, actorName,
                "ADMIN_USER_STATUS_CHANGE", "admin_user", userId,
                AuditLog.RESULT_SUCCESS, reason, detail);

        log.info("后台变更用户状态 adminId={} userId={} {} -> {} 吊销会话 {} 条",
                adminId, userId, before, target, revoked);
        return detail(userId);
    }

    // ------------------------------------------------------------------ 设备

    /** 用户设备列表（契约 {@code GET /admin/users/{id}/devices}，含已解绑）。 */
    public AdminUserViews.AdminDeviceList devices(Long userId) {
        requireEndUser(userId);
        List<UserDevice> rows = userDeviceMapper.listByUser(userId);
        List<AdminUserViews.AdminDeviceDto> items = new ArrayList<>(rows.size());
        for (UserDevice device : rows) {
            items.add(new AdminUserViews.AdminDeviceDto(
                    device.getId(),
                    device.getDeviceId(),
                    device.getPlatform(),
                    device.getDeviceModel(),
                    device.getAppVersion(),
                    device.getLastActiveAt(),
                    // 表里没有 ip_address 列（V1 建表时未加），见 AdminDeviceDto 注释
                    null,
                    device.getRevokedAt() != null
            ));
        }
        return new AdminUserViews.AdminDeviceList(items);
    }

    /**
     * 强制解绑设备（契约 {@code DELETE /admin/users/{id}/devices/{deviceId}}）。
     *
     * <p><b>{@code deviceId} 是客户端指纹字符串，不是自增主键</b>——这是本接口最容易踩的坑。
     * 契约的 OpenAPI 把它声明成 {@code int64}（{@code api_endpoints.py} 里
     * {@code F("did", "int64", "设备记录 ID")}），但 {@code user_device.device_id} 实际是
     * {@code VARCHAR(128)} 的指纹串（App 侧生成的 UUID 风格串）。若按契约字面把它当
     * {@code Long} 接收，所有真实请求都会 400；所以控制器收 {@code String}，
     * 这里先按指纹定位记录，再按记录主键吊销。
     *
     * <p><b>必须连带吊销该设备的会话</b>：{@code user_session.device_id} 指向
     * {@code user_device.id}。只置 {@code revoked_at} 的话，那台手机上的 refresh token
     * 仍能换出新 access token，「解绑」就只是个摆设。
     */
    @Transactional
    public void unbindDevice(Long adminId, Long userId,
                             String deviceFingerprint, String reason) {
        AppUser user = requireEndUser(userId);
        String actorName = actorNameOf(adminId);
        if (deviceFingerprint == null || deviceFingerprint.isBlank()) {
            throw new BizException(ErrorCode.DEVICE_NOT_FOUND, "deviceId 不能为空（客户端设备指纹）");
        }
        String fingerprint = deviceFingerprint.trim();
        // 用被操作用户的真实 tenantId 而不是管理员（管理员没有租户），指纹在租户内唯一
        UserDevice device =
                userDeviceMapper.findByFingerprint(user.getTenantId(), userId, fingerprint);
        if (device == null) {
            throw new BizException(ErrorCode.DEVICE_NOT_FOUND,
                    "该用户名下不存在这个设备指纹",
                    Map.of("deviceId", fingerprint));
        }

        Instant now = clock.instant();
        userDeviceMapper.revoke(device.getId(), now);
        int revokedSessions = userSessionMapper.revokeByDevice(device.getId(), ADMIN_REVOKE, now);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("deviceRecordId", device.getId());
        detail.put("deviceFingerprint", fingerprint);
        detail.put("platform", device.getPlatform());
        detail.put("revokedSessionCount", revokedSessions);
        detail.put("targetUserId", userId);
        detail.put("targetTenantId", user.getTenantId());
        // 原因不是契约必填项（DELETE 没有 body），但审计里没有原因等于没有证据
        adminAudit.record(user.getTenantId(), adminId, actorName,
                "ADMIN_DEVICE_UNBIND", "user_device", device.getId(),
                AuditLog.RESULT_SUCCESS,
                reason == null || reason.isBlank() ? "后台强制解绑设备" : reason.trim(), detail);

        log.info("后台强制解绑设备 adminId={} userId={} device={} 吊销会话 {} 条",
                adminId, userId, fingerprint, revokedSessions);
    }

    // ------------------------------------------------------------------ 额度

    /** 用户额度详情（契约 {@code GET /admin/users/{id}/quota}），复用第 8 批的查询服务。 */
    public QuotaSummaryView quota(Long userId) {
        AppUser user = requireEndUser(userId);
        return quotaQueryService.summary(user.getTenantId(), userId);
    }

    /**
     * 调整用户额度（契约 {@code POST /admin/users/{id}/quota/adjust}）。
     *
     * <p><b>为什么必须带 {@code Idempotency-Key}</b>：这是一个「点一下真加钱」的接口。
     * 后台页面在弱网下重发一次、运营手抖点两下，都会变成真金白银的重复发放，
     * 而事后对账只能看到「两次都是一次合法调整」。契约原文明确要求 1 小时幂等。
     *
     * <p><b>原子性与口径</b>：
     * <ul>
     *   <li>先 {@code SELECT ... FOR UPDATE} 锁住额度账户行，再读、再改——
     *       单靠 {@code version_no} 只能保证「单次 UPDATE 不丢」，管不住
     *       「两个事务各自读到旧值再各自写」这类跨行错乱。</li>
     *   <li>正数走 {@code total_granted += amount}（补发），负数走
     *       {@code used_amount += |amount|}（回收）。两条 UPDATE 都带
     *       {@code version_no} 条件作为最后一道闸。</li>
     *   <li>{@code available_amount} 不写：库触发器 {@code trg_quota_account_guard}
     *       每次 UPDATE 后重算，应用层再算一遍只会制造第二套口径。</li>
     *   <li>{@code quota_transaction} 是<b>追加型表</b>（复合主键 {@code (id, tenant_id)}
     *       + 禁 UPDATE 触发器），只 insert、绝不 updateById。</li>
     * </ul>
     *
     * <p><b>{@code expireAt} 只进审计</b>：{@code quota_transaction} 上没有过期时间列
     * （过期由 {@code TX_EXPIRE} 流水与周期重置表达）。为了不写假数据，
     * 这里不把它塞进 {@code remark} 假装存下来了，而是原样记进 {@code audit_log}
     * 的 detail——那里是它唯一能被如实保存的地方。
     */
    @Transactional
    public AdminUserViews.QuotaAdjustResponse adjustQuota(
            Long adminId, Long userId,
            AdminUserViews.QuotaAdjustRequest request, String idempotencyKeyHeader) {

        if (request == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        String actorName = actorNameOf(adminId);
        String quotaType = AdminUserViews.normalizeEnum(request.quotaType());
        if (quotaType == null || !QUOTA_TYPES.contains(quotaType)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "quotaType 取值非法，允许：" + String.join("/", QUOTA_TYPES));
        }
        Long rawAmount = request.amount();
        if (rawAmount == null || rawAmount == 0L) {
            throw new BizException(ErrorCode.QUOTA_AMOUNT_INVALID,
                    "调整量不能为 0：amount 正数增加、负数扣减");
        }
        long amount = rawAmount;
        String reason = requireReason(request.reason());
        Instant expireAt = request.expireAt();

        String idempotencyKey = requireIdempotencyKey(idempotencyKeyHeader);
        String fingerprint = userId + "|" + quotaType + "|" + amount + "|" + reason + "|" + expireAt;

        AppUser user = requireEndUser(userId);
        Long tenantId = user.getTenantId();

        // 令牌级重放：同键同参回放既有流水，同键不同参直接拒（1012）
        AdminUserViews.QuotaAdjustResponse replay = replayOf(idempotencyKey, fingerprint, tenantId);
        if (replay != null) {
            log.info("额度调整命中幂等键，回放结果 key={} transactionId={}",
                    idempotencyKey, replay.transactionId());
            return replay;
        }

        // 行锁把「读-判-写」串起来；锁粒度是单个额度账户，只有一次 UPDATE 的时长
        Long accountId = quotaAccountMapper.lockAccount(tenantId, userId, quotaType);
        if (accountId == null) {
            throw new BizException(ErrorCode.QUOTA_ACCOUNT_NOT_FOUND,
                    "该用户没有 " + quotaType + " 额度账户，无法调整",
                    Map.of("quotaType", quotaType));
        }
        QuotaAccount account = quotaAccountMapper.findOne(tenantId, userId, quotaType);
        if (account == null) {
            throw new BizException(ErrorCode.QUOTA_ACCOUNT_NOT_FOUND,
                    "该用户没有 " + quotaType + " 额度账户，无法调整",
                    Map.of("quotaType", quotaType));
        }

        long before = valueOf(account.getAvailableAmount());
        long after = before + amount;
        if (after < 0) {
            // 提前拦在应用层：放行到 SQL 会撞 ck_quota_nonneg，变成一个 500
            throw new BizException(ErrorCode.QUOTA_AMOUNT_INVALID,
                    "扣减幅度超过当前可用额度",
                    Map.of("availableAmount", before, "requestedDelta", amount));
        }

        Instant now = clock.instant();
        long expectedVersion = valueOf(account.getVersionNo());
        int updated = amount > 0
                ? quotaAdjustMapper.grantMore(accountId, amount, expectedVersion, now)
                : quotaAdjustMapper.consumeMore(accountId, -amount, expectedVersion, now);
        if (updated == 0) {
            // 行锁理论上已排除并发；走到这里是有人绕过锁（直连库/另一事务已提交）
            log.warn("额度调整乐观锁冲突 userId={} quotaType={} version={}",
                    userId, quotaType, expectedVersion);
            throw new BizException(ErrorCode.CONFLICT,
                    "额度账户刚被其他操作修改，请重试",
                    Map.of("quotaType", quotaType));
        }

        QuotaTransaction tx = new QuotaTransaction();
        tx.setTenantId(tenantId);
        tx.setUserId(userId);
        tx.setAccountId(accountId);
        tx.setQuotaType(quotaType);
        tx.setTxType(QuotaTransaction.TX_ADJUST);
        tx.setAmount(amount);
        // balance_after 记调整后的可用额度：流水页直接展示这一列，
        // 若记成「调整量」，用户会把余额看成差额
        tx.setBalanceAfter(after);
        tx.setIdempotencyKey(ADJUST_TX_KEY_PREFIX + idempotencyKey);
        tx.setRefType("ADMIN_ADJUST");
        tx.setRefId(adminId);
        tx.setRemark(truncate(reason, 200));
        tx.setOperatorId(adminId);
        try {
            quotaTransactionMapper.insert(tx);
        } catch (DuplicateKeyException e) {
            // ux_quota_tx_idem(tenant_id, idempotency_key) 撞了：同一个键被并发用了两次。
            // 事务会整体回滚（账户的 UPDATE 一并撤销），所以抛出去是安全的。
            throw new BizException(ErrorCode.IDEMPOTENCY_MISMATCH,
                    "该 Idempotency-Key 已被另一笔调整占用，请换一个新键重试");
        }

        remember(idempotencyKey, fingerprint);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("quotaType", quotaType);
        detail.put("amount", amount);
        detail.put("beforeAvailable", before);
        detail.put("afterAvailable", after);
        detail.put("transactionId", tx.getId());
        detail.put("expireAt", expireAt == null ? null : expireAt.toString());
        detail.put("targetUserId", userId);
        detail.put("targetTenantId", tenantId);
        adminAudit.record(tenantId, adminId, actorName,
                "ADMIN_QUOTA_ADJUST", "quota_account", accountId,
                AuditLog.RESULT_SUCCESS, reason, detail);

        log.info("后台调整额度 adminId={} userId={} {} {} -> 可用 {}",
                adminId, userId, quotaType, amount, after);
        return new AdminUserViews.QuotaAdjustResponse(tx.getId(), after, quotaType);
    }

    // ------------------------------------------------------------------ 用量

    /**
     * 用户用量统计（契约 {@code GET /admin/users/{id}/usage}）。
     *
     * <p>直接复用第 8 批的 {@link UsageQueryService#summary}：日期区间解析、
     * 时区（{@code Asia/Shanghai}）、成本现算都是与用户端 {@code GET /usage/summary}
     * 同一套。后台另写一份会让「同一个用户，后台和 App 看到两个不同的本月用量」。
     *
     * <p>唯一的区别是<b>租户来自被查用户</b>而不是登录态——管理员没有租户。
     */
    public UsageSummaryView usage(Long userId, String from, String to) {
        AppUser user = requireEndUser(userId);
        return usageQueryService.summary(user.getTenantId(), userId, from, to);
    }

    // ------------------------------------------------------------------ 组装

    private AdminUserViews.AdminUserDto toDto(AdminUserListRow row,
                                              Map<Long, Long> agents,
                                              Map<Long, Long> devices,
                                              Map<Long, Long> messages,
                                              Map<Long, Long> tokens,
                                              Map<Long, List<AdminUserViews.ErrorCountDto>> errors) {
        Long id = row.getId();
        return new AdminUserViews.AdminUserDto(
                id,
                row.getTenantId(),
                AdminUserViews.maskEmail(row.getEmail()),
                row.getDisplayName(),
                row.getStatus(),
                row.getPlanCode() == null ? PlanResolver.DEFAULT_PLAN_CODE : row.getPlanCode(),
                AdminUserViews.clampCount(valueOf(agents, id)),
                AdminUserViews.clampCount(valueOf(devices, id)),
                valueOf(messages, id),
                valueOf(tokens, id),
                row.getCreatedAt(),
                row.getLastLoginAt(),
                // 没有错误时给空数组而不是 null：前端少一个分支，
                // 且契约把该字段标成「最多 5 项」的数组而非可空对象
                errors.getOrDefault(id, List.of())
        );
    }

    // ------------------------------------------------------------------ 内部工具

    /**
     * 取一个「存在且是端用户」的账号。
     *
     * <p>管理员 id 传进来时也返回 {@code USER_NOT_FOUND}：后台用户管理页操作不到管理员
     * （那是 {@code /admin/admins} 的职责，且管理员没有租户，后续按租户的查询都会崩）。
     * 统一报「用户不存在」而不是「这是管理员」，避免这个接口变成管理员 id 探测器。
     */
    private AppUser requireEndUser(Long userId) {
        if (userId == null) {
            throw new BizException(ErrorCode.USER_NOT_FOUND, "用户 ID 不能为空");
        }
        AppUser user = appUserMapper.findById(userId);
        if (user == null || !AppUser.USER_TYPE_END_USER.equals(user.getUserType())) {
            throw new BizException(ErrorCode.USER_NOT_FOUND, "用户不存在",
                    Map.of("userId", userId));
        }
        return user;
    }

    private String requireReason(String reason) {
        if (reason == null || reason.trim().length() < 5) {
            throw new BizException(ErrorCode.REASON_REQUIRED,
                    "必须填写操作原因（至少 5 个字符），它会进审计日志");
        }
        String trimmed = reason.trim();
        if (trimmed.length() > 500) {
            throw new BizException(ErrorCode.INVALID_PARAM, "操作原因最多 500 字");
        }
        return trimmed;
    }

    private String requireIdempotencyKey(String headerKey) {
        if (headerKey == null || headerKey.isBlank()) {
            throw new BizException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED,
                    "缺少 Idempotency-Key：额度调整会真实改变余额，重复提交必须能被识别");
        }
        String trimmed = headerKey.trim();
        if (trimmed.length() > 64) {
            throw new BizException(ErrorCode.INVALID_PARAM, "Idempotency-Key 长度不得超过 64");
        }
        return trimmed;
    }

    /**
     * 判断该幂等键是否已处理过。
     *
     * @return 非 null 表示「同键同参已处理」，直接回放；
     *         同键不同参抛 {@code 1012}；从未出现过返回 null 继续正常流程
     */
    private AdminUserViews.QuotaAdjustResponse replayOf(String idempotencyKey,
                                                       String fingerprint,
                                                       Long tenantId) {
        String stored;
        try {
            stored = expiringStore.get(ADJUST_KEY_PREFIX + idempotencyKey).orElse(null);
        } catch (RuntimeException e) {
            // Redis 不可用时不能拒掉写请求：库里还有唯一索引兜底
            log.warn("读额度调整幂等键失败 key={}：{}", idempotencyKey, e.toString());
            stored = null;
        }
        if (stored == null) {
            return null;
        }
        if (!stored.equals(fingerprint)) {
            throw new BizException(ErrorCode.IDEMPOTENCY_MISMATCH,
                    "该 Idempotency-Key 已用于另一次额度调整，请为新请求使用新的键");
        }
        // findByIdempotencyKey 返回 Optional（Mapper 里就是这么声明的），这里取 orElse(null)
        // 与「键在但查不到流水」共用同一条「当作未处理」的分支
        QuotaTransaction existing = quotaTransactionMapper.findByIdempotencyKey(
                tenantId, ADJUST_TX_KEY_PREFIX + idempotencyKey).orElse(null);
        if (existing == null) {
            // 键在但流水读不到：上一轮事务很可能回滚了。当作未处理，重放一次。
            return null;
        }
        return new AdminUserViews.QuotaAdjustResponse(
                existing.getId(),
                valueOf(existing.getBalanceAfter()),
                existing.getQuotaType());
    }

    private void remember(String idempotencyKey, String fingerprint) {
        try {
            expiringStore.set(ADJUST_KEY_PREFIX + idempotencyKey, fingerprint,
                    ADJUST_IDEMPOTENCY_TTL);
        } catch (RuntimeException e) {
            // 与 SubscriptionService 同一取舍：库已经改了，此时报错只会让客户端重试
            log.warn("写额度调整幂等键失败 key={}：{}", idempotencyKey, e.toString());
        }
    }

    private static String truncate(String raw, int max) {
        if (raw == null) {
            return null;
        }
        return raw.length() <= max ? raw : raw.substring(0, max);
    }

    private static long valueOf(Map<Long, Long> map, Long key) {
        Long found = map.get(key);
        return found == null ? 0L : found;
    }

    private static long valueOf(Long raw) {
        return raw == null ? 0L : raw;
    }

    /**
     * 取管理员展示名写审计。
     *
     * <p>查不到也不影响主流程——审计丢一个名字，好过整单操作失败。
     * 展示名缺失时退回邮箱：审计表存名字是为了让审计页不必 join {@code app_user}。
     */
    private String actorNameOf(Long adminId) {
        if (adminId == null) {
            return null;
        }
        AppUser admin = appUserMapper.findById(adminId);
        if (admin == null) {
            return null;
        }
        if (admin.getDisplayName() != null && !admin.getDisplayName().isBlank()) {
            return admin.getDisplayName().trim();
        }
        return admin.getEmail();
    }

    /**
     * 「一批用户的计数」查询器。
     *
     * <p><b>为什么要按租户分组</b>：后台列表是跨租户的，一页里可能混有不同租户的用户。
     * 而 {@code agent} / {@code message} / {@code model_usage} 都按 {@code tenant_id} 隔离，
     * 必须带上正确的租户才能既查得准又不越权。租户从 {@code app_user} 行取，
     * 绝不从前端参数取。
     *
     * <p>{@code model_usage} 是<b>按 created_at 做的 RANGE 月分区</b>，所以时间窗不是
     * 可选优化而是分区裁剪的前提——不给范围会扫全部 14 个分区。
     */
    private final class TenantScoped {

        private final List<Long> userIds;

        private final Map<Long, List<Long>> byTenant = new HashMap<>();

        /** {@code model_usage} 的统计窗口：本月第一天到今天结束（业务时区）。 */
        private final Instant monthFrom;

        private final Instant monthTo;

        private TenantScoped(List<Long> userIds) {
            this.userIds = userIds;
            LocalDate thisMonth = LocalDate.now(clock.withZone(BIZ_ZONE)).withDayOfMonth(1);
            this.monthFrom = thisMonth.atStartOfDay(BIZ_ZONE).toInstant();
            this.monthTo = thisMonth.plusMonths(1).atStartOfDay(BIZ_ZONE).toInstant();
            if (!userIds.isEmpty()) {
                for (AdminUserListRow brief : statsMapper.listBriefByIds(userIds)) {
                    if (brief.getTenantId() == null) {
                        continue;
                    }
                    byTenant.computeIfAbsent(brief.getTenantId(), k -> new ArrayList<>())
                            .add(brief.getId());
                }
            }
        }

        private Map<Long, Long> counts(StatKind kind) {
            Map<Long, Long> result = new HashMap<>();
            if (kind == StatKind.DEVICE) {
                // 设备表按 user_id 就能定域（同一 user_id 不跨租户），无需分组
                for (Long uid : userIds) {
                    result.put(uid, userDeviceMapper.countByUser(uid));
                }
                return result;
            }
            for (Map.Entry<Long, List<Long>> entry : byTenant.entrySet()) {
                Long tenantId = entry.getKey();
                List<Long> ids = entry.getValue();
                List<UserStatRow> rows = switch (kind) {
                    case AGENT -> statsMapper.countAgents(tenantId, ids);
                    case MESSAGE -> statsMapper.countMessages(tenantId, ids);
                    case TOKEN_THIS_MONTH -> statsMapper.sumTokens(tenantId, ids, monthFrom, monthTo);
                    case DEVICE -> List.of();
                };
                for (UserStatRow row : rows) {
                    result.put(row.getUserId(), valueOf(row.getStatValue()));
                }
            }
            return result;
        }

        private Map<Long, List<AdminUserViews.ErrorCountDto>> recentErrors() {
            Map<Long, List<AdminUserViews.ErrorCountDto>> result = new HashMap<>();
            Instant errorFrom = clock.instant().minus(Duration.ofDays(RECENT_ERROR_DAYS));
            Instant errorTo = clock.instant();
            for (Map.Entry<Long, List<Long>> entry : byTenant.entrySet()) {
                for (ErrorCountRow row : statsMapper.listRecentErrorCodes(
                        entry.getKey(), entry.getValue(), errorFrom, errorTo, RECENT_ERROR_LIMIT)) {
                    result.computeIfAbsent(row.getUserId(), k -> new ArrayList<>())
                            .add(new AdminUserViews.ErrorCountDto(
                                    row.getCode(), valueOf(row.getCount())));
                }
            }
            return result;
        }
    }

    /** 用户维度统计的种类。用枚举而不是多个布尔参数，避免调用点传错位置。 */
    private enum StatKind {
        AGENT,
        DEVICE,
        MESSAGE,
        TOKEN_THIS_MONTH
    }
}
