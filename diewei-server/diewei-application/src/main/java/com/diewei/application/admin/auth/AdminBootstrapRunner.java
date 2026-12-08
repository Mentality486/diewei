package com.diewei.application.admin.auth;

import com.diewei.common.api.BizException;
import com.diewei.common.port.PasswordHasher;
import com.diewei.common.util.Emails;
import com.diewei.common.util.Passwords;
import com.diewei.domain.rbac.entity.Role;
import com.diewei.domain.rbac.mapper.RoleMapper;
import com.diewei.domain.rbac.mapper.UserRoleMapper;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.mapper.AppUserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 超管自举：首次启动时按环境变量创建第一个超级管理员（第 9 批）。
 *
 * <p><b>为什么必须有这一步</b>：后台所有写接口都要求 {@code admin:write}，而权限只能由
 * 已有的管理员分配。系统里没有任何管理员时，RBAC 会把自己锁死——
 * 没有人能登录，也就没有人能创建第一个管理员。V13 迁移刻意<b>不在 SQL 里写死账号密码</b>
 * （迁移文件会进版本库，密码会跟着泄露），所以账号必须由运行期读环境变量产生。
 *
 * <p><b>失败策略是「跳过而不是中止」</b>：这里是 {@code ApplicationRunner}，
 * 抛异常会让整个应用启动失败。考虑三种实际会发生的坏情况：
 * <ul>
 *   <li>密码不满足强度：只 warn 并跳过——启动失败会让<b>所有</b>接口（包括端用户侧）
 *       一起不可用，代价远大于「暂时没有超管」；</li>
 *   <li>两个环境变量都没配：正常情况（生产首次部署前、开发机），静默跳过；</li>
 *   <li>账号已存在：跳过，绝不覆盖密码——否则每次重启都会把超管密码重置成环境变量里的值，
 *       线上被人改了密码这件事就永远查不出来。</li>
 * </ul>
 */
@Slf4j
@Component
public class AdminBootstrapRunner implements ApplicationRunner {

    /** 超管邮箱（同时是登录凭据之一，{@code ck_app_user_login} 要求邮箱或手机号必填）。 */
    private static final String ENV_EMAIL = "DIEWEI_ADMIN_EMAIL";

    /** 超管初始密码，只在创建那一刻使用，不会写进任何日志。 */
    private static final String ENV_PASSWORD = "DIEWEI_ADMIN_PASSWORD";

    /** 超管登录名，可选；缺省用 {@value #DEFAULT_USERNAME}。 */
    private static final String ENV_USERNAME = "DIEWEI_ADMIN_USERNAME";

    private static final String DEFAULT_USERNAME = "superadmin";

    private static final String ADMIN_DISPLAY_NAME = "超级管理员";

    /** 后台自举账号的来源标记，便于在列表里区分「自举」与「网页创建」。 */
    private static final String CHANNEL_BOOTSTRAP = "ADMIN_BOOTSTRAP";

    private final AppUserMapper appUserMapper;
    private final RoleMapper roleMapper;
    private final UserRoleMapper userRoleMapper;
    private final PasswordHasher passwordHasher;
    private final TransactionTemplate transactionTemplate;

    public AdminBootstrapRunner(AppUserMapper appUserMapper,
                                RoleMapper roleMapper,
                                UserRoleMapper userRoleMapper,
                                PasswordHasher passwordHasher,
                                PlatformTransactionManager transactionManager) {
        this.appUserMapper = appUserMapper;
        this.roleMapper = roleMapper;
        this.userRoleMapper = userRoleMapper;
        this.passwordHasher = passwordHasher;
        // 手动持有 TransactionTemplate 而不是在本类上加 @Transactional：
        // run() 是 Spring Boot 直接调用的入口，靠代理生效依赖「Bean 恰好被 CGLIB 代理」这一隐含前提，
        // 显式用模板就不需要赌这个前提。
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public void run(ApplicationArguments args) {
        String rawEmail = env(ENV_EMAIL);
        String rawPassword = env(ENV_PASSWORD);
        if (rawEmail == null && rawPassword == null) {
            log.info("未配置超管引导（{} / {} 均为空），跳过。需要后台账号请配置这两个环境变量后重启。",
                    ENV_EMAIL, ENV_PASSWORD);
            return;
        }
        if (rawEmail == null || rawPassword == null) {
            log.warn("超管引导只配置了一半（{} 与 {} 必须同时提供），跳过。当前后台仍无可用账号。",
                    ENV_EMAIL, ENV_PASSWORD);
            return;
        }

        String email = rawEmail.trim();
        if (!Emails.isAcceptable(email)) {
            log.warn("超管引导的邮箱格式不合法：{}，跳过。", email);
            return;
        }

        // 用户名统一小写：V13 的 ux_app_user_username 是大小写敏感的普通唯一索引，
        // 若允许 SuperAdmin / superadmin 并存，登录时按小写查就会漏掉另一个账号
        String configuredUsername = env(ENV_USERNAME);
        String username = configuredUsername == null ? DEFAULT_USERNAME : configuredUsername.toLowerCase();
        if (appUserMapper.findByUsername(username) != null) {
            log.info("超管引导跳过：用户名 {} 已存在（不覆盖既有账号的密码）。", username);
            return;
        }
        if (appUserMapper.findByEmailNormalized(Emails.normalize(email)) != null) {
            log.info("超管引导跳过：邮箱 {} 已存在（不覆盖既有账号的密码）。", email);
            return;
        }

        // 强度不足只 warn：启动期抛异常会让整个应用起不来，那比「暂时没超管」更糟。
        try {
            Passwords.checkAdminPassword(rawPassword);
        } catch (BizException ex) {
            log.warn("超管引导跳过：{} 强度不足（{}）。请改用 ≥12 位且含大小写/数字/符号中三类的密码。",
                    ENV_PASSWORD, ex.displayMessage());
            return;
        }

        Role superAdmin = roleMapper.findByCode(Role.CODE_SUPER_ADMIN);
        if (superAdmin == null) {
            log.error("超管引导失败：角色 SUPER_ADMIN 不存在。V6 初始数据没有执行？后台将无可用账号。");
            return;
        }

        String passwordHash = passwordHasher.encode(rawPassword);
        Long adminId;
        try {
            adminId = transactionTemplate.execute(status -> {
                AppUser admin = new AppUser();
                // 管理员没有租户：ck_app_user_tenant 要求 ADMIN 的 tenant_id 必须为 NULL
                admin.setTenantId(null);
                admin.setUserType(AppUser.USER_TYPE_ADMIN);
                admin.setUsername(username);
                admin.setEmail(email);
                admin.setEmailNormalized(Emails.normalize(email));
                admin.setDisplayName(ADMIN_DISPLAY_NAME);
                admin.setPasswordHash(passwordHash);
                admin.setStatus(AppUser.STATUS_ACTIVE);
                // 后台账号不走邮箱验证码流程，必须直接置 TRUE，
                // 否则登录判定的「邮箱已验证」分支会把刚自举出来的超管挡在门外
                admin.setEmailVerified(Boolean.TRUE);
                admin.setRegisteredChannel(CHANNEL_BOOTSTRAP);
                appUserMapper.insert(admin);
                Long id = admin.getId();
                if (id == null) {
                    throw new IllegalStateException("超管自举后主键未回填：检查 mybatis-plus 的 id-type 配置");
                }
                // granted_by 传 null：这个人不是谁授予的，是环境变量授予的
                userRoleMapper.insertIgnoreDuplicate(id, superAdmin.getId(), null);
                return id;
            });
        } catch (RuntimeException ex) {
            // 多实例同时启动时两个进程都会走到这里，后一个会撞唯一索引。
            // 记 warn 后返回：账号已经被另一个实例建好了，启动不该因此失败。
            log.warn("超管自举未完成（可能已由另一实例创建）：username={} 原因={}", username, ex.toString());
            return;
        }

        log.warn("已自举超级管理员：id={} username={} email={}（角色 SUPER_ADMIN）。"
                        + "请登录后立即修改密码，并从环境变量中移除 {}。",
                adminId, username, Emails.mask(email), ENV_PASSWORD);
    }

    /** 读环境变量并规范化：空串视同未配置（不少部署脚本会把未设置的变量展开成空串）。 */
    private static String env(String name) {
        String value = System.getenv(name);
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
