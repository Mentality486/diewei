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
}
