package com.diewei.domain.user.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 端用户账号（{@code app_user}，V1__extensions_and_identity.sql:92）。
 *
 * <p>物理名是 {@code app_user} 而非 {@code user}——{@code user} 是 SQL 保留字（D-035）。
 *
 * <p><b>本类不出现在 controller 层</b>：AGENTS.md §6「Entity 不出 controller 层」，
 * 对外一律走 {@code UserBrief} 之类的 DTO。
 */
@Getter
@Setter
@TableName("app_user")
public class AppUser {

    /** 端用户（有租户）。 */
    public static final String USER_TYPE_END_USER = "END_USER";

    /** 管理员（无租户，{@code ck_app_user_tenant} 强制 {@code tenant_id IS NULL}）。 */
    public static final String USER_TYPE_ADMIN = "ADMIN";

    public static final String STATUS_ACTIVE = "ACTIVE";

    public static final String STATUS_LOCKED = "LOCKED";

    public static final String STATUS_DISABLED = "DISABLED";

    public static final String STATUS_PENDING_DELETION = "PENDING_DELETION";

    @TableId
    private Long id;

    /** 端用户必填，管理员恒为 NULL。 */
    private Long tenantId;

    /** END_USER / ADMIN。 */
    private String userType;

    private String email;

    /** email 小写规范化，全局唯一登录名。 */
    private String emailNormalized;

    private String phone;

    /** BCrypt / Argon2 哈希，明文永不落库。 */
    private String passwordHash;

    private String displayName;

    /** ACTIVE / LOCKED / DISABLED / PENDING_DELETION。 */
    private String status;

    /**
     * 邮箱是否已验证（{@code V7__auth_slice_support.sql}，D-056）。
     *
     * <p>独立于 {@code status}：验证是「事实」，状态是「策略」。两者合一会出现
     * 「PENDING 到底是在等验证还是在等审核」的歧义，而 LOCKED/DISABLED/PENDING_DELETION
     * 三者都表示不能登录，语义会被污染。
     */
    private Boolean emailVerified;

    /** 连续登录失败次数，达 5 次锁定 15 分钟（FR-AUTH-12）。 */
    private Integer failedLoginCount;

    private Instant lockedUntil;

    private Instant lastLoginAt;

    private String registeredChannel;

    /**
     * 管理员登录名（第 9 批随 V13 新增）。
     *
     * <p><b>只对 {@code user_type='ADMIN'} 有值，端用户恒为 NULL</b>：端用户用邮箱/手机号
     * 登录，后台用用户名登录，两套标识互不覆盖。列可空 + 部分唯一索引
     * （{@code ux_app_user_username ... WHERE username IS NOT NULL}）让几十万端用户
     * 的 NULL 不参与唯一判定，也避免「所有端用户都叫 null 导致唯一冲突」这种荒谬情形。
     */
    private String username;

    /**
     * TOTP 密钥（Base32，第 9 批随 V13 新增）。
     *
     * <p><b>永不返回给任何接口</b>：它是二次验证的第二因子，泄露等于 2FA 失效。
     * 实体里留着它只为让登录流程读取校验，出口视图一律不带这一列。
     *
     * <p>与 {@link #totpEnabled} 分开存：只绑定未验证时 {@code totp_secret} 有值而
     * {@code totp_enabled=false}，用户扫了码却没输过一次正确验证码——这时不能放行登录，
     * 但也不能丢掉密钥让用户重扫。
     */
    private String totpSecret;

    /**
     * 是否已启用二次验证（第 9 批随 V13 新增）。
     *
     * <p>库上有 {@code NOT NULL DEFAULT FALSE}，所以老行天然是「未启用」，不需要回填。
     *
     * <p><b>没有手写 {@code isTotpEnabled()}</b>：Lombok 会生成
     * {@code Boolean getTotpEnabled()}，再叠一个返回 {@code boolean} 的同名 {@code is*} 方法
     * 会让 MyBatis 报 {@code Illegal overloaded getter method}，整个实体的映射全部失效。
     * 需要一个布尔语义时用 {@link #hasTotpEnabled()}。
     */
    private Boolean totpEnabled;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 账号是否可用于登录（不抛异常，供登录流程判定后选错误码）。 */
    public boolean isLoginable() {
        return "ACTIVE".equals(status);
    }

    /**
     * 邮箱是否已通过验证。
     *
     * <p>注意它<b>不再</b>等价于 {@code status == ACTIVE}：V7 之前用 status 表达验证状态，
     * 导致「注册即 ACTIVE 但邮箱没验证」时 1105 永不触发（阶段 5 发现的三方冲突）。
     * 现在两者独立：{@code status} 管能不能登录，{@code emailVerified} 管要不要先验证。
     *
     * <p><b>方法名刻意不叫 {@code isEmailVerified()}</b>：Lombok 已为字段生成
     * {@code Boolean getEmailVerified()}，再叠一个返回 {@code boolean} 的
     * {@code isEmailVerified()} 会让 MyBatis 报
     * 「Illegal overloaded getter method with ambiguous type for property 'emailVerified'」
     * 并直接拒绝对该实体的所有映射——不是警告，是每次插入都 500。
     */
    public boolean hasVerifiedEmail() {
        return Boolean.TRUE.equals(emailVerified);
    }

    /** 是否已启用 TOTP（供登录流程判定是否需要第二因子）。 */
    public boolean hasTotpEnabled() {
        return Boolean.TRUE.equals(totpEnabled);
    }

    /** 是否管理员账号（{@code tenant_id} 恒为 NULL，走后台登录链路）。 */
    public boolean isAdmin() {
        return USER_TYPE_ADMIN.equals(userType);
    }
}
