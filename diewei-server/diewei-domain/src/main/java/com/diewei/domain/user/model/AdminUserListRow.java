package com.diewei.domain.user.model;

import lombok.Data;

import java.time.Instant;

/**
 * 后台用户列表的一行（{@code GET /api/v1/admin/users}）。
 *
 * <p><b>为什么不直接返回 {@code AppUser}</b>：列表页要显示用户当前套餐，
 * 而套餐落在 {@code subscription} 表，{@code app_user} 上根本没有这一列。
 * 用 join 一次取回来，比「先查一页用户、再逐个查套餐」好——后者是 N+1，
 * 一页 100 个用户就是 101 次往返，运营点一下筛选要等好几秒。
 *
 * <p>用可变 POJO 而不是 record：MyBatis 对 record 的映射依赖构造器参数名与列名对齐
 * （需要 {@code -parameters} 编译参数），而改 {@code diewei-domain} 的 pom 会影响全部模块。
 * 与 {@code AgentGrowthProbeMapper.TopicWeight} 同一取舍。
 */
@Data
public class AdminUserListRow {

    private Long id;

    private Long tenantId;

    /** 库里的原始邮箱（含明文）。脱敏在 application 层做，见 {@code AdminUserViews#maskEmail}。 */
    private String email;

    private String displayName;

    private String status;

    /** 当前生效订阅的套餐 code；没有订阅时为 {@code FREE}（由 SQL 的 COALESCE 兜底）。 */
    private String planCode;

    private Instant createdAt;

    private Instant lastLoginAt;
}
