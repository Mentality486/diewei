package com.diewei.application.admin.auth;

import com.diewei.application.admin.AdminAudit;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.OffsetPage;
import com.diewei.common.api.PageQuery;
import com.diewei.common.api.RequestIdHolder;
import com.diewei.common.port.MailSender;
import com.diewei.common.port.PasswordHasher;
import com.diewei.common.util.Emails;
import com.diewei.domain.rbac.entity.Role;
import com.diewei.domain.rbac.mapper.RoleMapper;
import com.diewei.domain.rbac.mapper.UserRoleMapper;
import com.diewei.domain.rbac.model.UserRoleCodeRow;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.entity.MailSendLog;
import com.diewei.domain.system.mapper.MailSendLogMapper;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.mapper.AppUserMapper;
import com.diewei.domain.user.mapper.UserSessionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 管理员账号管理与角色分配（契约 §A-101，{@code /api/v1/admin/admins}）。
 *
 * <p><b>为什么角色分配必须在这里而不是在 {@code AdminRoleService}</b>：
 * 角色定义（有哪些角色、每个角色有哪些权限码）是平台的静态目录，只读；
 * 而「谁能当管理员」「谁被摘掉了超管」是账号生命周期的一部分，
 * 要和 {@code app_user} 的写入放在同一个事务里，否则会出现
 * 「账号已停用但角色还在」这种半状态——本类因此持有
 * {@link UserRoleMapper} 的写路径，{@code AdminRoleService} 只读。
 *
 * <p><b>初始密码走邮件、不经接口</b>（契约明确写了这一点）：创建时服务端生成一个
 * 满足管理员强度的随机口令，落库存哈希，明文只进 {@code MailSender}。
 * 本环境的 SMTP 通道尚未接入（TBD-06，{@code LoggingMailSender.isDeliverable()=false}），
 * 因此 {@code sendInvite=true} 时邮件只会被记一条 {@code mail_send_log}（{@code SKIPPED}），
 * <b>新管理员在接入 SMTP 之前无法登录</b>。这里不去打印明文、也不把密码塞进任何响应：
 * 那等于用「方便调试」换掉整个后台的账号安全。宁可功能暂时缺一块，也不伪造一个能用。
 *
 * <p><b>缓存失效不在本类</b>：{@code AdminPermissionCache} 在 {@code diewei-security} 模块，
 * 而本模块（{@code diewei-application}）不依赖它。角色变更后清缓存由 admin 层的
 * {@code AdminController} 在服务方法返回（事务已提交）之后调用，顺序由调用方保证，
 * 理由见那边的注释。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminAccountService {

    /** 管理员账号的注册渠道标记（{@code app_user.registered_channel} 无 CHECK 约束，可自定义）。 */
    private static final String CHANNEL_ADMIN_WEB = "ADMIN_WEB";

    /** 操作原因的最小长度（契约 {@code AdminUpdateRequest.reason} 要求 ≥5）。 */
    private static final int MIN_REASON_LENGTH = 5;

    /** 操作原因的最大长度（契约上限 500，超长会撑爆审计明细）。 */
    private static final int MAX_REASON_LENGTH = 500;

    /** 用户名的长度与字符集（契约只给了 4~64，这里把字符集也定死，避免不可输入的怪名）。 */
    private static final int USERNAME_MIN_LENGTH = 4;

    private static final int USERNAME_MAX_LENGTH = 64;

    /** 初始口令长度：远高于 {@code Passwords.ADMIN_MIN_LENGTH}，随机串没有记忆负担。 */
    private static final int INITIAL_PASSWORD_LENGTH = 24;

    /** 初始口令字符集：只取大小写字母、数字、以及两个不会被邮件客户端误转义的符号。 */
    private static final char[] PASSWORD_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789-_".toCharArray();

    private static final SecureRandom RANDOM = new SecureRandom();

    private final AppUserMapper appUserMapper;
    private final RoleMapper roleMapper;
    private final UserRoleMapper userRoleMapper;
    private final UserSessionMapper userSessionMapper;
    private final PasswordHasher passwordHasher;
    private final MailSender mailSender;
    private final MailSendLogMapper mailSendLogMapper;
    private final AdminAudit adminAudit;
    private final Clock clock;

    // ------------------------------------------------------------------ 列表

    /**
     * 管理员分页列表（{@code GET /api/v1/admin/admins}）。
     *
     * <p>契约只给了 {@code page/size} 两个参数，没有搜索与状态过滤，所以这里
     * 不自己发明 {@code keyword/status}——多出来的查询参数会让前端以为后台支持搜索。
     * {@code AppUserMapper.listPage} 的两个条件参数传 null 即「不过滤」。
     */
    public OffsetPage<AdminAuthViews.AdminAccountDto> list(PageQuery page) {
        PageQuery pq = page == null ? PageQuery.of(null, null) : page;
        long total = appUserMapper.countPage(null, null);
        if (total == 0) {
            return OffsetPage.empty(pq.page(), pq.size());
        }
        List<AppUser> admins = appUserMapper.listPage(null, null, pq.size(), pq.offset());
        Map<Long, List<String>> rolesByAdmin = roleCodesOf(admins.stream().map(AppUser::getId).toList());
        List<AdminAuthViews.AdminAccountDto> items = new ArrayList<>(admins.size());
        for (AppUser admin : admins) {
            items.add(AdminAuthViews.toAccountDto(admin, rolesByAdmin.getOrDefault(admin.getId(), List.of())));
        }
        return OffsetPage.of(items, total, pq.page(), pq.size());
    }

    // ------------------------------------------------------------------ 创建

    /**
     * 新建管理员（{@code POST /api/v1/admin/admins}）。
     *
     * <p>三处硬要求：
     * <ol>
     *   <li>{@code user_type='ADMIN'} 且 <b>{@code tenant_id 必须为 NULL}</b>——
     *       库上的 {@code ck_app_user_tenant} 会直接拒绝其它组合；</li>
     *   <li>{@code email} 必填——{@code ck_app_user_login} 要求邮箱或手机号至少有一个，
     *       而管理员没有手机号通道；</li>
     *   <li>{@code email_verified=TRUE}——后台账号不走进邮箱验证码流程，
     *       若留 FALSE，登录判定的「邮箱已验证」分支会把刚建好的账号挡在门外。</li>
     * </ol>
     */
    @Transactional
    public AdminAuthViews.AdminAccountDto create(AdminAuthViews.AdminCreateRequest request, Long actorId) {
        if (request == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        String username = normalizeUsername(request.username());
        String displayName = requireDisplayName(request.displayName());
        String email = requireEmail(request.email());
        List<Role> roles = resolveRoles(request.roleCodes());

        if (appUserMapper.findByUsername(username) != null) {
            throw new BizException(ErrorCode.CONFLICT, "用户名已被占用：" + username);
        }
        if (appUserMapper.findByEmailNormalized(Emails.normalize(email)) != null) {
            // 用 1006 而不是 1101「邮箱已注册」：1101 属于端用户注册的语义，
            // 在后台创建接口上暴露它会让运营以为「这个人已经是 App 用户」。
            throw new BizException(ErrorCode.CONFLICT, "邮箱已被占用，不能重复建管理员");
        }

        Instant now = clock.instant();

        // R-OPS-02：未接入 SMTP 时 sendInvite=true 会把账号建成功、口令却发不出去，
        // 结果是一个「谁都不知道密码」的账号——运营以为开通成功，新管理员永远登不进来。
        // 与其静默制造这种账号，不如明确拒绝，让运营改走 sendInvite=false + 重置口令那条受控路径。
        if (request.inviteByDefault() && !mailSender.isDeliverable()) {
            throw new BizException(ErrorCode.ADMIN_ONBOARDING_UNAVAILABLE,
                    "邮件通道未接入（未配置 diewei.mail.*），无法下发初始密码；"
                            + "请改用 sendInvite=false 建号后再调用「重置初始口令」接口");
        }

        String initialPassword = newInitialPassword();

        AppUser admin = new AppUser();
        admin.setTenantId(null);
        admin.setUserType(AppUser.USER_TYPE_ADMIN);
        admin.setUsername(username);
        admin.setEmail(email);
        admin.setEmailNormalized(Emails.normalize(email));
        admin.setDisplayName(displayName);
        admin.setPasswordHash(passwordHasher.encode(initialPassword));
        admin.setStatus(AppUser.STATUS_ACTIVE);
        admin.setEmailVerified(Boolean.TRUE);
        admin.setRegisteredChannel(CHANNEL_ADMIN_WEB);
        appUserMapper.insert(admin);
        Long adminId = admin.getId();
        if (adminId == null) {
            throw new IllegalStateException("管理员创建后未回填 id：检查 mybatis-plus 的 id-type 配置");
        }

        for (Role role : roles) {
            userRoleMapper.insertIgnoreDuplicate(adminId, role.getId(), actorId);
        }

        // 排序一次，审计明细与响应体共用同一份：两处若各排一次，
        // 未来改动很容易让「审计记录的角色」与「返回给前端的角色」顺序对不上
        List<String> sortedCodes = roles.stream().map(Role::getCode).sorted().toList();

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("username", username);
        detail.put("roleCodes", sortedCodes);
        detail.put("inviteRequested", request.inviteByDefault());
        adminAudit.record(null, actorId, actorNameOf(actorId), "ADMIN_CREATE", "admin", adminId,
                AuditLog.RESULT_SUCCESS, "新建管理员：角色 " + String.join(",", sortedCodes), detail);

        // 回读一次再出网：created_at 是库里 DEFAULT now() 生成的，
        // 实体的 createdAt 标了 insertStrategy=NEVER 所以内存里还是 null，
        // 直接拿它拼响应会让契约里「必填」的 createdAt 变成 null。
        AppUser saved = appUserMapper.findById(adminId);
        AppUser forInvite = saved == null ? admin : saved;

        // 邀请邮件等提交之后再发：在事务里发会出现「邮件已投递、事务却因唯一索引冲突回滚」
        // ——对方拿到一个不存在的账号和一条能撞库的密码。投递结果落在 mail_send_log，
        // 审计只记「已请求发送」，不去猜一个还没发生的投递结果。
        if (request.inviteByDefault()) {
            afterCommit(() -> sendInvite(forInvite, initialPassword, now));
        }

        return AdminAuthViews.toAccountDto(forInvite, sortedCodes);
    }

    // ------------------------------------------------------------------ 重置初始口令

    /**
     * 重置某个管理员的初始口令（{@code POST /api/v1/admin/admins/{id}/reset-password}，R-OPS-02）。
     *
     * <p><b>为什么需要这个端点</b>：新建接口按契约「初始密码通过邮件发送、不经接口返回」。
     * 但本环境 SMTP 未接入（{@code MailSender.isDeliverable()=false}）时那条路走不通，
     * 加上 {@link #create} 会拒绝 {@code sendInvite=true}，管理员就只剩「建号但拿不到口令」一条死路。
     * 本端点补上受控通道：超级管理员为下属生成一次性口令，<b>在响应里返回明文</b>，由超管当面/安全渠道转交。
     *
     * <p><b>为什么这里可以返回明文，而 create 不可以</b>：这是两个不同的动作。
     * create 是「系统自动开户」，口令若出现在响应体就会被写进各种日志与代理缓存；
     * 而本端点是「超管主动重置」，调用者本身就是能管理该账号的人，返回的是一次性凭证，
     * 用完即改——返回明文是这类运维动作的常规做法。两者都以 {@code admin:write} 权限 + 必填 reason + 审计兜底。
     *
     * <p><b>重置必须吊销该管理员全部会话</b>：旧口令被换掉后，旧会话里的令牌仍然有效，
     * 不吊销等于「改了密码但对方还能继续用」。这里传 {@code keepSessionId=null} 全吊销——
     * 重置是超管发起的，不该替被重置者保留任何一条他可能已经泄露的会话。
     */
    @Transactional
    public AdminAuthViews.AdminPasswordResetView resetPassword(Long adminId, String reason, Long actorId) {
        String why = requireReason(reason);
        if (adminId == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "管理员 id 不能为空");
        }
        AppUser target = appUserMapper.findById(adminId);
        if (target == null || !target.isAdmin()) {
            throw new BizException(ErrorCode.NOT_FOUND, "管理员不存在：id=" + adminId, Map.of("id", adminId));
        }

        Instant now = clock.instant();
        String initialPassword = newInitialPassword();
        // resetAdminPassword 在改哈希的同时清零失败计数、解除锁定：
        // 被锁定的管理员正是最需要重置口令的那批人，只改密码不解锁等于没救回来。
        appUserMapper.resetAdminPassword(target.getId(), passwordHasher.encode(initialPassword), now);
        int revoked = userSessionMapper.revokeAllOfUser(target.getId(), null, "ADMIN_PASSWORD_RESET", now);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("username", target.getUsername());
        detail.put("revokedSessions", revoked);
        detail.put("mailed", mailSender.isDeliverable());
        adminAudit.record(null, actorId, actorNameOf(actorId), "ADMIN_PASSWORD_RESET", "admin", target.getId(),
                AuditLog.RESULT_SUCCESS, "重置管理员初始口令", detail);

        // 有真实 SMTP 时顺手也发一封（口令落 mail_send_log，正文不落日志）；没有时明文只在响应里。
        if (mailSender.isDeliverable()) {
            afterCommit(() -> sendPasswordResetMail(target, initialPassword, now));
        }
        log.info("管理员初始口令已重置：adminId={} 吊销会话={} 原因长度={}", target.getId(), revoked, why.length());
        return new AdminAuthViews.AdminPasswordResetView(target.getUsername(), initialPassword);
    }



    /**
     * 修改管理员（{@code PATCH /api/v1/admin/admins/{id}}）。
     *
     * <p>三条守卫都必须在这里而不是在控制器里：它们依赖「当前库里这个账号的角色」，
     * 而角色只有在事务内读才是权威的（缓存最多落后 60 秒）。
     * <ul>
     *   <li>{@code ADMIN_CANNOT_MODIFY_SELF}——防止超管把自己降权/停用后
     *       把自己锁在门外，也防止「先把自己摘成普通管理员再点确认」这种误操作；</li>
     *   <li>{@code ADMIN_LAST_SUPER_ADMIN}——系统里至少留一个能登录的超管，
     *       否则后台从此无人可管，只能靠重启时读环境变量重新自举；</li>
     *   <li>{@code REASON_REQUIRED}——降权与停用属于敏感操作，必须留可读的原因。</li>
     * </ul>
     */
    @Transactional
    public AdminAuthViews.AdminAccountDto update(Long adminId, AdminAuthViews.AdminUpdateRequest request,
                                                 Long actorId) {
        if (request == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        if (adminId != null && adminId.equals(actorId)) {
            throw new BizException(ErrorCode.ADMIN_CANNOT_MODIFY_SELF,
                    "不能修改当前登录账号自身的资料或角色，请由另一位超级管理员操作");
        }
        String reason = requireReason(request.reason());

        AppUser target = appUserMapper.findById(adminId);
        if (target == null || !target.isAdmin()) {
            // 用 1004 而不是 2010：本接口的契约错误码表里写的是 NOT_FOUND；
            // 2010 属于「查某个端用户」的语义，混用会让前端的错误分支接错。
            throw new BizException(ErrorCode.NOT_FOUND, "管理员不存在：" + adminId);
        }

        List<String> currentRoles = userRoleMapper.listRoleCodesByUserId(adminId);
        boolean holdsSuperAdmin = currentRoles.contains(Role.CODE_SUPER_ADMIN);
        // 先存下改动前的状态：下面 updateStatus 之后 target 上的值就被就地改掉了，
        // 审计里的 statusBefore/statusAfter 会变成同一个值，那条记录就废了
        String statusBefore = target.getStatus();

        List<Role> nextRoles = request.roleCodes() == null ? null : resolveRoles(request.roleCodes());
        String nextStatus = normalizeStatus(request.status());
        String nextDisplayName = request.displayName() == null ? null : validateDisplayName(request.displayName());

        // 两种「让系统失去超管」的写法：摘掉超管角色，或把它停用。
        boolean losesSuperByRole = holdsSuperAdmin && nextRoles != null
                && nextRoles.stream().noneMatch(role -> Role.CODE_SUPER_ADMIN.equals(role.getCode()));
        boolean losesSuperByStatus = holdsSuperAdmin
                && AppUser.STATUS_DISABLED.equals(nextStatus)
                && !AppUser.STATUS_DISABLED.equals(statusBefore);
        if (losesSuperByRole || losesSuperByStatus) {
            long activeSuperAdmins = appUserMapper.countActiveByRoleCode(Role.CODE_SUPER_ADMIN);
            if (activeSuperAdmins <= 1) {
                throw new BizException(ErrorCode.ADMIN_LAST_SUPER_ADMIN,
                        "这是最后一个可用的超级管理员，不能降级或停用");
            }
        }

        Instant now = clock.instant();
        if (nextDisplayName != null) {
            // 只带 id + displayName 的「空壳实体」走 updateById：mybatis-plus 默认
            // update-strategy=NOT_NULL，未赋值的字段不参与 SET，因此这次 UPDATE 只会改
            // display_name 一列。不能把整行读出来的对象回写——那会把 password_hash、
            // username 等列按「读到的旧值」再写一遍，恰好与并发改密撞上时就会把新密码覆盖回去。
            AppUser patch = new AppUser();
            patch.setId(adminId);
            patch.setDisplayName(nextDisplayName);
            appUserMapper.updateById(patch);
            target.setDisplayName(nextDisplayName);
        }
        if (nextStatus != null && !nextStatus.equals(statusBefore)) {
            appUserMapper.updateStatus(adminId, nextStatus, now);
            target.setStatus(nextStatus);
        }
        if (nextRoles != null) {
            // 先软删再插入，两步必须在同一事务（UserRoleMapper 的 Javadoc 明确要求），
            // 否则「保留原角色 + 新增一个」会在唯一索引上整条失败。
            userRoleMapper.softDeleteByUserId(adminId);
            for (Role role : nextRoles) {
                userRoleMapper.insertIgnoreDuplicate(adminId, role.getId(), actorId);
            }
        }

        List<String> finalRoles = userRoleMapper.listRoleCodesByUserId(adminId);
        List<String> sortedRoles = finalRoles.stream().sorted().toList();

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("rolesBefore", currentRoles.stream().sorted().toList());
        detail.put("rolesAfter", sortedRoles);
        detail.put("statusBefore", statusBefore);
        detail.put("statusAfter", nextStatus == null ? statusBefore : nextStatus);
        if (nextDisplayName != null) {
            detail.put("displayNameChanged", true);
        }
        adminAudit.record(null, actorId, actorNameOf(actorId), "ADMIN_UPDATE", "admin", adminId,
                AuditLog.RESULT_SUCCESS, reason, detail);

        return AdminAuthViews.toAccountDto(target, sortedRoles);
    }

    // ------------------------------------------------------------------ 工具

    /** 批量取每个管理员身上的角色码（避免 N+1：一页 20 条就是 20 次查询）。 */
    private Map<Long, List<String>> roleCodesOf(List<Long> adminIds) {
        if (adminIds == null || adminIds.isEmpty()) {
            return Map.of();
        }
        List<UserRoleCodeRow> rows = userRoleMapper.listRoleCodesByUserIds(adminIds);
        Map<Long, List<String>> grouped = new HashMap<>();
        for (UserRoleCodeRow row : rows) {
            grouped.computeIfAbsent(row.getUserId(), key -> new ArrayList<>()).add(row.getCode());
        }
        return grouped;
    }

    /**
     * 解析角色码。
     *
     * <p>不认识的码直接 {@code INVALID_PARAM} 而不是忽略：静默忽略会让
     * 「我明明勾了 FINANCE」变成「他只有 VIEWER」，而调低权限的错误方向
     * 只要一次就可能让运营在关键时刻做不了操作。
     */
    private List<Role> resolveRoles(Collection<String> roleCodes) {
        if (roleCodes == null || roleCodes.isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "至少需要指定一个角色（roleCodes）");
        }
        LinkedHashSet<String> codes = new LinkedHashSet<>();
        for (String raw : roleCodes) {
            if (raw != null && !raw.isBlank()) {
                codes.add(raw.trim().toUpperCase(Locale.ROOT));
            }
        }
        if (codes.isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "至少需要指定一个角色（roleCodes）");
        }
        List<Role> roles = roleMapper.listByCodes(codes);
        Map<String, Role> byCode = new HashMap<>();
        for (Role role : roles) {
            byCode.put(role.getCode(), role);
        }
        List<String> unknown = codes.stream().filter(code -> !byCode.containsKey(code)).toList();
        if (!unknown.isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "不存在的角色码：" + String.join(", ", unknown));
        }
        List<Role> ordered = new ArrayList<>(codes.size());
        for (String code : codes) {
            ordered.add(byCode.get(code));
        }
        return ordered;
    }

    /** 用户名规范化：统一小写（写入侧保证小写，见 {@code AppUserMapper.findByUsername} 的说明）。 */
    private String normalizeUsername(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "用户名不能为空");
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (value.length() < USERNAME_MIN_LENGTH || value.length() > USERNAME_MAX_LENGTH) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "用户名长度必须是 " + USERNAME_MIN_LENGTH + "~" + USERNAME_MAX_LENGTH + " 个字符");
        }
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
                    || ch == '.' || ch == '_' || ch == '-';
            if (!ok) {
                throw new BizException(ErrorCode.INVALID_PARAM,
                        "用户名只能包含小写字母、数字与 . _ -");
            }
        }
        return value;
    }

    private String requireDisplayName(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "显示名不能为空");
        }
        String value = raw.trim();
        if (value.length() > 64) {
            throw new BizException(ErrorCode.INVALID_PARAM, "显示名不能超过 64 个字符");
        }
        return value;
    }

    private String validateDisplayName(String raw) {
        return requireDisplayName(raw);
    }

    private String requireEmail(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "邮箱不能为空，管理员账号需要邮箱作为登录凭据");
        }
        String value = raw.trim();
        if (!Emails.isAcceptable(value)) {
            throw new BizException(ErrorCode.INVALID_PARAM, "邮箱格式不正确：" + value);
        }
        return value;
    }

    /** 契约枚举 {@code ACTIVE|DISABLED}；{@code LOCKED} 是失败的产物，不能从接口直接写。 */
    private String normalizeStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (AppUser.STATUS_ACTIVE.equals(value) || AppUser.STATUS_DISABLED.equals(value)) {
            return value;
        }
        throw new BizException(ErrorCode.INVALID_PARAM, "status 只能是 ACTIVE 或 DISABLED");
    }

    private String requireReason(String raw) {
        if (raw == null || raw.trim().length() < MIN_REASON_LENGTH) {
            throw new BizException(ErrorCode.REASON_REQUIRED,
                    "必须填写操作原因（至少 " + MIN_REASON_LENGTH + " 个字符），它会进审计日志");
        }
        String value = raw.trim();
        if (value.length() > MAX_REASON_LENGTH) {
            throw new BizException(ErrorCode.INVALID_PARAM, "操作原因不能超过 " + MAX_REASON_LENGTH + " 个字符");
        }
        return value;
    }

    /**
     * 生成初始口令。
     *
     * <p>刻意保证四类字符各至少一个：{@code Passwords.checkAdminPassword} 要求四类取三类，
     * 若只靠随机，理论上会生成出不满足策略的口令，然后把「创建管理员」变成一个
     * 偶发失败的接口——这种故障极难复现，必须从生成端排除。
     */
    private static String newInitialPassword() {
        char[] chars = new char[INITIAL_PASSWORD_LENGTH];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = PASSWORD_ALPHABET[RANDOM.nextInt(PASSWORD_ALPHABET.length)];
        }
        chars[0] = pick("ABCDEFGHJKLMNPQRSTUVWXYZ");
        chars[1] = pick("abcdefghijkmnopqrstuvwxyz");
        chars[2] = pick("23456789");
        chars[3] = pick("-_");
        // 洗牌：不洗的话前四位永远是「大写+小写+数字+符号」，口令形状可被推断
        for (int i = chars.length - 1; i > 0; i--) {
            int j = RANDOM.nextInt(i + 1);
            char tmp = chars[i];
            chars[i] = chars[j];
            chars[j] = tmp;
        }
        return new String(chars);
    }

    private static char pick(String alphabet) {
        return alphabet.charAt(RANDOM.nextInt(alphabet.length()));
    }

    /**
     * 发送初始口令邮件，并落一条 {@code mail_send_log}。
     *
     * <p>必须在事务提交之后被调用（调用方用 {@link #afterCommit} 保证）：
     * 邮件是<b>不可撤回</b>的外部副作用，而事务随时可能因为唯一索引冲突回滚。
     * 提起一个还没落库的账号、发出一条会失效的密码，比不发送更糟。
     */
    private void sendInvite(AppUser admin, String initialPassword, Instant now) {
        String subject = "迭未管理后台 · 账号已创建";
        String body = "您好 " + admin.getDisplayName() + "：\n\n"
                + "管理后台已为您开通账号，登录名：" + admin.getUsername() + "\n"
                + "初始密码：" + initialPassword + "\n"
                + "首次登录后请立即在「我的 - 修改密码」中更换。\n\n"
                + "迭未 DIEWEI";
        MailSender.SendResult result;
        try {
            result = mailSender.send(new MailSender.MailMessage(admin.getEmail(), "OTHER", subject, body));
        } catch (RuntimeException ex) {
            // 邮件投递失败不能让接口报错：账号已经建好且有效，接口若失败运营会重复提交，
            // 反而撞唯一索引。这里留 log 与 mail_send_log 的 FAILED 行，由运维补发。
            log.error("管理员初始口令邮件发送失败：adminId={} 原因={}", admin.getId(), ex.toString());
            result = new MailSender.SendResult("UNKNOWN", "FAILED", null, ex.toString());
        }
        recordMailLog(admin, "OTHER", subject, result, now);
        if (result == null || !"SENT".equals(result.sendStatus())) {
            log.warn("管理员初始口令未投递成功（SMTP 未接入，TBD-06）：adminId={} username={}"
                            + "；该账号在邮件通道接入前无法登录，需由运维重置",
                    admin.getId(), admin.getUsername());
        }
    }

    /**
     * 重置口令邮件（有真实 SMTP 时才会被调用）。
     *
     * <p>{@code mailType} 用 {@code RESET_PASSWORD}——{@code ck_mail_type} 已允许该值，
     * 不必为管理员场景新造类型。正文同样含一次性口令，故只在通道可投递时才发。
     */
    private void sendPasswordResetMail(AppUser admin, String initialPassword, Instant now) {
        String subject = "迭未管理后台 · 初始口令已重置";
        String body = "您好 " + admin.getDisplayName() + "：\n\n"
                + "您的管理后台登录口令已被超级管理员重置。\n"
                + "登录名：" + admin.getUsername() + "\n"
                + "新的初始密码：" + initialPassword + "\n"
                + "首次登录后请立即在「我的 - 修改密码」中更换。\n\n"
                + "迭未 DIEWEI";
        MailSender.SendResult result;
        try {
            result = mailSender.send(new MailSender.MailMessage(
                    admin.getEmail(), MailSendLog.TYPE_RESET_PASSWORD, subject, body));
        } catch (RuntimeException ex) {
            log.error("管理员重置口令邮件发送失败：adminId={} 原因={}", admin.getId(), ex.toString());
            result = new MailSender.SendResult("SMTP", "FAILED", null, ex.toString());
        }
        recordMailLog(admin, MailSendLog.TYPE_RESET_PASSWORD, subject, result, now);
        if (result == null || !"SENT".equals(result.sendStatus())) {
            log.warn("管理员重置口令邮件未投递成功：adminId={}（明文已在响应中返回，由超管转交）", admin.getId());
        }
    }

    /** 落 {@code mail_send_log}；写日志失败只 warn，不能因此判定「创建失败」。 */
    private void recordMailLog(AppUser admin, String mailType, String subject,
                               MailSender.SendResult result, Instant now) {
        try {
            MailSendLog entry = new MailSendLog();
            entry.setTenantId(null);
            entry.setUserId(admin.getId());
            entry.setToEmail(admin.getEmail());
            // ck_mail_type 只允许 VERIFY_EMAIL/RESEND_VERIFICATION/RESET_PASSWORD/ACCOUNT_DELETION/OTHER。
            // 管理员邀请没有专属类型落 OTHER；重置口令落 RESET_PASSWORD。由调用方传入。
            entry.setMailType(mailType);
            entry.setSubject(subject);
            entry.setProvider(result == null ? MailSendLog.PROVIDER_LOG : result.provider());
            entry.setMessageId(result == null ? null : result.messageId());
            entry.setSendStatus(result == null ? "FAILED" : result.sendStatus());
            entry.setFailReason(result == null ? null : result.failReason());
            entry.setRequestId(RequestIdHolder.current());
            entry.setCreatedAt(now);
            mailSendLogMapper.insert(entry);
        } catch (RuntimeException ex) {
            log.warn("邮件发送记录写入失败（不影响账号创建）：adminId={} 原因={}",
                    admin.getId(), ex.toString());
        }
    }

    /**
     * 把动作推迟到事务提交之后执行。
     *
     * <p>用途只有一处：邀请邮件。它是不可撤回的外部副作用，如果跟着事务一起发出、
     * 事务随后因唯一索引冲突回滚，对方会收到一个不存在账号的密码。
     * 用 {@link TransactionSynchronizationManager} 而不是 {@code @TransactionalEventListener}：
     * 只有这一个动作要推迟，为此引入事件类与监听器是纯负担。
     *
     * <p>无事务时直接执行（服务被单测或非事务调用方直接调用的情况），
     * 回调内部自己 try/catch 兜底，避免打断同一批同步回调。
     */
    private void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    /** 审计里的操作者名字：优先显示名，其次用户名，最后 id。 */
    private String actorNameOf(Long actorId) {
        if (actorId == null) {
            return null;
        }
        AppUser actor = appUserMapper.findById(actorId);
        if (actor == null) {
            return null;
        }
        if (actor.getDisplayName() != null && !actor.getDisplayName().isBlank()) {
            return actor.getDisplayName().trim();
        }
        if (actor.getUsername() != null && !actor.getUsername().isBlank()) {
            return actor.getUsername();
        }
        return String.valueOf(actorId);
    }
}
