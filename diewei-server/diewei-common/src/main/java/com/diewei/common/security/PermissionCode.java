package com.diewei.common.security;

/**
 * 权限码常量。与 {@code database/migrations/V6__initial_data.sql} 的 21 条 {@code permission}
 * 逐条对应，命名规范 {@code domain:action}。
 *
 * <p><b>为什么写成常量而不是散字符串</b>：权限码写错是「静默失效」——编译器不报错、
 * 运行时也不报错，只是这个按钮谁都能点。集中成常量后可用一条测试比对数据库种子（见
 * {@code PermissionCodeTest}），把人为笔误变成红。
 *
 * <p>新增权限码时必须同时改：①V6 种子；②本类；③{@code ADMIN_PAGE_LIST.md}。
 */
public final class PermissionCode {

    // ---- 数据总览 ----
    /** 数据总览指标与图表（A-10）。 */
    public static final String DASHBOARD_READ = "dashboard:read";

    // ---- 用户 ----
    /** 用户列表与详情，不含聊天正文（A-20/A-21/A-22）。 */
    public static final String USER_READ = "user:read";
    /** 封禁/解封，必填原因并写审计（A-20）。 */
    public static final String USER_WRITE = "user:write";

    // ---- Agent ----
    /** Agent 列表与配置状态（A-30/A-31）。 */
    public static final String AGENT_READ = "agent:read";

    // ---- 模型 ----
    /** 模型列表、失败记录、用量统计（A-41/A-44/A-45）。 */
    public static final String MODEL_READ = "model:read";
    /** Provider 与模型增改、连接测试（A-40/A-42/A-43）。 */
    public static final String MODEL_WRITE = "model:write";

    // ---- 额度 ----
    /** 额度账户与流水（A-23/A-51/A-52/A-53）。 */
    public static final String QUOTA_READ = "quota:read";
    /** 额度规则与人工增减，必填原因（A-50/A-51）。 */
    public static final String QUOTA_WRITE = "quota:write";

    // ---- 订阅 ----
    /** 订阅、续费退款、到期管理（A-61/A-62/A-63）。 */
    public static final String SUBSCRIPTION_READ = "subscription:read";
    /** 套餐维护与订阅变更（A-60/A-61）。 */
    public static final String SUBSCRIPTION_WRITE = "subscription:write";

    // ---- 内容与存储 ----
    /** 文档任务、存储统计、清理任务，不含正文（A-70/A-71/A-72）。 */
    public static final String CONTENT_READ = "content:read";

    // ---- 异步任务 ----
    /** 异步任务与执行日志（A-90/A-91/A-92）。 */
    public static final String JOB_READ = "job:read";
    /** 失败任务重试与取消（A-91）。 */
    public static final String JOB_WRITE = "job:write";

    // ---- 系统配置 ----
    /** 配置变更历史、安全策略查看（A-81）。 */
    public static final String CONFIG_READ = "config:read";
    /** 系统配置与安全策略发布，带版本（A-80/A-82）。 */
    public static final String CONFIG_WRITE = "config:write";

    // ---- 系统状态 ----
    /** 系统运行状态与依赖健康（A-11）。 */
    public static final String SYSTEM_READ = "system:read";

    // ---- 审计 ----
    /** 审计日志与详情（A-110/A-111）。 */
    public static final String AUDIT_READ = "audit:read";

    // ---- 管理员 ----
    /** 管理员与角色列表（A-100/A-101）。 */
    public static final String ADMIN_READ = "admin:read";
    /** 创建管理员、分配角色（A-100/A-101）。 */
    public static final String ADMIN_WRITE = "admin:write";

    // ---- 数据删除 ----
    /** 删除申请列表，不含正文（A-24）。 */
    public static final String DELETION_READ = "deletion:read";
    /** 执行/拒绝删除申请，写审计（A-24）。 */
    public static final String DELETION_WRITE = "deletion:write";

    private PermissionCode() {
    }

    /** 全部权限码，供测试比对种子数据。 */
    public static final java.util.List<String> ALL = java.util.List.of(
            DASHBOARD_READ,
            USER_READ, USER_WRITE,
            AGENT_READ,
            MODEL_READ, MODEL_WRITE,
            QUOTA_READ, QUOTA_WRITE,
            SUBSCRIPTION_READ, SUBSCRIPTION_WRITE,
            CONTENT_READ,
            JOB_READ, JOB_WRITE,
            CONFIG_READ, CONFIG_WRITE,
            SYSTEM_READ,
            AUDIT_READ,
            ADMIN_READ, ADMIN_WRITE,
            DELETION_READ, DELETION_WRITE
    );
}
