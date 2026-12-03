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

    /** 邮箱是否已通过验证——V1 用 status 表达：注册即 PENDING，验证后 ACTIVE（见 VerifyEmail 用例）。 */
    public boolean isEmailVerified() {
        return "ACTIVE".equals(status);
    }
}
