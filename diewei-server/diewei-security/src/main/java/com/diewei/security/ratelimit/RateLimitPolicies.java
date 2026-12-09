package com.diewei.security.ratelimit;

/**
 * 限流策略表。
 *
 * <p>本文件由 {@code tools/codegen/gen_rate_policies.py} 从阶段 4 的单一事实源
 * {@code tools/api/api_endpoints.py} 的 {@code RATE_LIMITS} 生成，<b>请勿手工编辑</b>。
 * 需要改阈值时，改源文件后重新执行：
 * <pre>python3 tools/codegen/gen_rate_policies.py</pre>
 * 并用 {@code --check} 断言产物与源数据一致（CI 门禁）。
 *
 * <p>为什么不手写：阈值同时出现在契约文档（{@code docs/04-api/API_SPEC.md} 的「0.1 限流策略」）
 * 与运行时代码里。手抄两份，改一边必漏另一边；而漏改的表现不是报错，
 * 而是「文档说 10 次/分钟、实际放行 100 次」这种静默的安全退化。
 */
public final class RateLimitPolicies {

    private RateLimitPolicies() {
    }

    /** 限流策略。
     *
     * @param key    契约里的策略键（与 {@code RATE_POLICIES} 同名）
     * @param kind   {@link Kind#BUCKET} 或 {@link Kind#CONCURRENCY}
     * @param limit  令牌桶为窗口内允许次数；并发闸门为并发数
     * @param window 窗口秒数；并发闸门为 0
     * @param scope  计数维度
     * @param label  面向用户与日志的中文展示串，与契约文档逐字一致
     */
    public record Policy(String key, Kind kind, int limit, long window, Scope scope, String label) {

        /** 窗口毫秒数；并发闸门为 0。 */
        public long windowMillis() {
            return window * 1000L;
        }

        /** 是否为按窗口计数的令牌桶（并发闸门不走这个分支）。 */
        public boolean isBucket() {
            return kind == Kind.BUCKET;
        }
    }

    /** 限流类型。
     */
    public enum Kind {
        /** 窗口内允许 N 次，超出返回 1005。 */
        BUCKET,
        /** 同时存活 N 个，超出返回对应业务码（如 chat.stream 的 1310）。 */
        CONCURRENCY
    }

    /** 计数维度。决定限流键里放什么，进而决定「谁在被限制」。
     */
    public enum Scope {
        /** 按客户端 IP。用于登录、注册、找回密码等未登录场景。 */
        IP,
        /** 按登录用户。用于已登录场景，避免 NAT 后的用户互相拖累。 */
        USER,
        /** 按管理员账号。 */
        ADMIN
    }

    /** 全部策略，顺序与契约文档表格一致。 */
    public static final java.util.List<Policy> ALL = java.util.List.of(
            new Policy(
                    "auth.register",
                    Kind.BUCKET,
                    10,
                    3600L,
                    Scope.IP,
                    "10 次/小时/IP"),
            new Policy(
                    "auth.verify",
                    Kind.BUCKET,
                    20,
                    3600L,
                    Scope.IP,
                    "20 次/小时/IP"),
            new Policy(
                    "auth.login",
                    Kind.BUCKET,
                    10,
                    60L,
                    Scope.IP,
                    "10 次/分钟/IP；同账号连续失败 5 次锁定 15 分钟"),
            new Policy(
                    "auth.refresh",
                    Kind.BUCKET,
                    60,
                    60L,
                    Scope.USER,
                    "60 次/分钟/用户"),
            new Policy(
                    "auth.forgot",
                    Kind.BUCKET,
                    5,
                    3600L,
                    Scope.IP,
                    "5 次/小时/IP"),
            new Policy(
                    "auth.password",
                    Kind.BUCKET,
                    5,
                    3600L,
                    Scope.USER,
                    "5 次/小时/用户"),
            new Policy(
                    "user.read",
                    Kind.BUCKET,
                    600,
                    60L,
                    Scope.USER,
                    "600 次/分钟/用户"),
            new Policy(
                    "user.write",
                    Kind.BUCKET,
                    120,
                    60L,
                    Scope.USER,
                    "120 次/分钟/用户"),
            new Policy(
                    "chat.send",
                    Kind.BUCKET,
                    60,
                    60L,
                    Scope.USER,
                    "60 次/分钟/用户"),
            new Policy(
                    "chat.stream",
                    Kind.CONCURRENCY,
                    3,
                    0L,
                    Scope.USER,
                    "3 并发/用户；实例信号量 150"),
            new Policy(
                    "media.upload",
                    Kind.BUCKET,
                    30,
                    3600L,
                    Scope.USER,
                    "30 次/小时/用户"),
            new Policy(
                    "knowledge.upload",
                    Kind.BUCKET,
                    30,
                    3600L,
                    Scope.USER,
                    "30 次/小时/用户"),
            new Policy(
                    "memory.search",
                    Kind.BUCKET,
                    60,
                    60L,
                    Scope.USER,
                    "60 次/分钟/用户"),
            new Policy(
                    "usage.read",
                    Kind.BUCKET,
                    60,
                    60L,
                    Scope.USER,
                    "60 次/分钟/用户"),
            new Policy(
                    "admin.read",
                    Kind.BUCKET,
                    300,
                    60L,
                    Scope.ADMIN,
                    "300 次/分钟/管理员"),
            new Policy(
                    "admin.write",
                    Kind.BUCKET,
                    60,
                    60L,
                    Scope.ADMIN,
                    "60 次/分钟/管理员"),
            new Policy(
                    "admin.login",
                    Kind.BUCKET,
                    5,
                    60L,
                    Scope.IP,
                    "5 次/分钟/IP；连续失败 5 次锁定 15 分钟"),
            new Policy(
                    "admin.quota_adjust",
                    Kind.BUCKET,
                    30,
                    3600L,
                    Scope.ADMIN,
                    "30 次/小时/管理员"),
            new Policy(
                    "admin.model_test",
                    Kind.BUCKET,
                    20,
                    3600L,
                    Scope.ADMIN,
                    "20 次/小时/管理员")
    );

    /** 方法 + Ant 模式 -> 策略键。按「占位符少者优先」排序，
     * 保证 `/a/me` 不会被 `/a/{id}` 抢先匹配。 */
    private static final java.util.Map<String, String> ROUTES;

    static {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("POST /api/v1/account/deletion-request", "auth.password");
        m.put("GET /api/v1/account/deletion-request", "user.read");
        m.put("POST /api/v1/account/deletion-request/cancel", "user.write");
        m.put("POST /api/v1/account/export-request", "user.write");
        m.put("GET /api/v1/account/export-request", "user.read");
        m.put("GET /api/v1/admin/admins", "admin.read");
        m.put("POST /api/v1/admin/admins", "admin.write");
        m.put("GET /api/v1/admin/audit-logs", "admin.read");
        m.put("POST /api/v1/admin/auth/login", "admin.login");
        m.put("POST /api/v1/admin/auth/logout", "admin.write");
        m.put("POST /api/v1/admin/auth/refresh", "auth.refresh");
        m.put("GET /api/v1/admin/cleanup-tasks", "admin.read");
        m.put("GET /api/v1/admin/dashboard/health", "admin.read");
        m.put("GET /api/v1/admin/dashboard/overview", "admin.read");
        m.put("GET /api/v1/admin/deletion-requests", "admin.read");
        m.put("GET /api/v1/admin/jobs", "admin.read");
        m.put("GET /api/v1/admin/knowledge/jobs", "admin.read");
        m.put("GET /api/v1/admin/knowledge/storage", "admin.read");
        m.put("GET /api/v1/admin/me", "admin.read");
        m.put("PUT /api/v1/admin/me/password", "admin.write");
        m.put("GET /api/v1/admin/model-failures", "admin.read");
        m.put("GET /api/v1/admin/model-providers", "admin.read");
        m.put("POST /api/v1/admin/model-providers", "admin.write");
        m.put("GET /api/v1/admin/model-usage", "admin.read");
        m.put("GET /api/v1/admin/models", "admin.read");
        m.put("POST /api/v1/admin/models", "admin.write");
        m.put("GET /api/v1/admin/payments/orders", "admin.read");
        m.put("GET /api/v1/admin/permissions", "admin.read");
        m.put("GET /api/v1/admin/quota/accounts", "admin.read");
        m.put("GET /api/v1/admin/quota/anomalies", "admin.read");
        m.put("GET /api/v1/admin/quota/rules", "admin.read");
        m.put("PUT /api/v1/admin/quota/rules", "admin.write");
        m.put("GET /api/v1/admin/quota/transactions", "admin.read");
        m.put("GET /api/v1/admin/roles", "admin.read");
        m.put("GET /api/v1/admin/security-policy", "admin.read");
        m.put("PUT /api/v1/admin/security-policy", "admin.write");
        m.put("GET /api/v1/admin/subscription-plans", "admin.read");
        m.put("POST /api/v1/admin/subscription-plans", "admin.write");
        m.put("GET /api/v1/admin/subscriptions", "admin.read");
        m.put("GET /api/v1/admin/subscriptions/expiring", "admin.read");
        m.put("GET /api/v1/admin/system-config", "admin.read");
        m.put("PUT /api/v1/admin/system-config", "admin.write");
        m.put("GET /api/v1/admin/system-config/history", "admin.read");
        m.put("GET /api/v1/admin/users", "admin.read");
        m.put("GET /api/v1/agents", "user.read");
        m.put("POST /api/v1/agents", "user.write");
        m.put("GET /api/v1/api-keys", "user.read");
        m.put("POST /api/v1/api-keys", "user.write");
        m.put("POST /api/v1/auth/forgot-password", "auth.forgot");
        m.put("POST /api/v1/auth/login", "auth.login");
        m.put("POST /api/v1/auth/logout", "user.write");
        m.put("PUT /api/v1/auth/password", "auth.password");
        m.put("POST /api/v1/auth/refresh", "auth.refresh");
        m.put("POST /api/v1/auth/register", "auth.register");
        m.put("POST /api/v1/auth/resend-verification", "auth.forgot");
        m.put("POST /api/v1/auth/reset-password", "auth.forgot");
        m.put("GET /api/v1/auth/sessions", "user.read");
        m.put("DELETE /api/v1/auth/sessions", "user.write");
        m.put("POST /api/v1/auth/verify-email", "auth.verify");
        m.put("GET /api/v1/conversations", "user.read");
        m.put("POST /api/v1/conversations", "user.write");
        m.put("POST /api/v1/devices", "user.write");
        m.put("GET /api/v1/devices", "user.read");
        m.put("POST /api/v1/knowledge/documents/presign", "knowledge.upload");
        m.put("POST /api/v1/knowledge/search", "memory.search");
        m.put("GET /api/v1/knowledge/spaces", "user.read");
        m.put("POST /api/v1/knowledge/spaces", "user.write");
        m.put("GET /api/v1/me", "user.read");
        m.put("GET /api/v1/me/models", "user.read");
        m.put("POST /api/v1/me/models", "user.write");
        m.put("PATCH /api/v1/me/profile", "user.write");
        m.put("GET /api/v1/me/settings", "user.read");
        m.put("PATCH /api/v1/me/settings", "user.write");
        m.put("POST /api/v1/media/presign", "media.upload");
        m.put("POST /api/v1/memory-deletion-tasks", "user.write");
        m.put("GET /api/v1/memory-deletion-tasks", "user.read");
        m.put("GET /api/v1/models", "user.read");
        m.put("POST /api/v1/payments/notify/alipay", "user.write");
        m.put("POST /api/v1/payments/notify/wechat", "user.write");
        m.put("POST /api/v1/personas/generate", "chat.stream");
        m.put("GET /api/v1/plans", "user.read");
        m.put("GET /api/v1/quota", "user.read");
        m.put("GET /api/v1/quota/transactions", "user.read");
        m.put("GET /api/v1/subscription", "user.read");
        m.put("POST /api/v1/subscription/cancel", "user.write");
        m.put("POST /api/v1/subscription/change", "user.write");
        m.put("POST /api/v1/subscription/orders", "user.write");
        m.put("GET /api/v1/subscription/orders", "user.read");
        m.put("GET /api/v1/usage/by-model", "usage.read");
        m.put("GET /api/v1/usage/summary", "usage.read");
        m.put("PATCH /api/v1/admin/admins/*", "admin.write");
        m.put("POST /api/v1/admin/admins/*/reset-password", "admin.write");
        m.put("GET /api/v1/admin/audit-logs/*", "admin.read");
        m.put("POST /api/v1/admin/deletion-requests/*/execute", "admin.write");
        m.put("GET /api/v1/admin/jobs/*", "admin.read");
        m.put("POST /api/v1/admin/jobs/*/retry", "admin.write");
        m.put("PATCH /api/v1/admin/model-providers/*", "admin.write");
        m.put("GET /api/v1/admin/models/*", "admin.read");
        m.put("PATCH /api/v1/admin/models/*", "admin.write");
        m.put("POST /api/v1/admin/models/*/test", "admin.model_test");
        m.put("GET /api/v1/admin/payments/orders/*", "admin.read");
        m.put("PATCH /api/v1/admin/subscription-plans/*", "admin.write");
        m.put("GET /api/v1/admin/users/*", "admin.read");
        m.put("GET /api/v1/admin/users/*/devices", "admin.read");
        m.put("GET /api/v1/admin/users/*/quota", "admin.read");
        m.put("POST /api/v1/admin/users/*/quota/adjust", "admin.quota_adjust");
        m.put("PATCH /api/v1/admin/users/*/status", "admin.write");
        m.put("GET /api/v1/admin/users/*/usage", "admin.read");
        m.put("GET /api/v1/agents/*", "user.read");
        m.put("PATCH /api/v1/agents/*", "user.write");
        m.put("DELETE /api/v1/agents/*", "user.write");
        m.put("POST /api/v1/agents/*/archive", "user.write");
        m.put("GET /api/v1/agents/*/growth", "user.read");
        m.put("GET /api/v1/agents/*/memories", "user.read");
        m.put("POST /api/v1/agents/*/memories", "user.write");
        m.put("GET /api/v1/agents/*/memories/conflicts", "user.read");
        m.put("POST /api/v1/agents/*/memories/lock", "user.write");
        m.put("GET /api/v1/agents/*/memories/pending", "user.read");
        m.put("POST /api/v1/agents/*/memories/search", "memory.search");
        m.put("PATCH /api/v1/agents/*/model", "user.write");
        m.put("GET /api/v1/agents/*/model-configs", "user.read");
        m.put("GET /api/v1/agents/*/persona", "user.read");
        m.put("PUT /api/v1/agents/*/persona", "user.write");
        m.put("GET /api/v1/agents/*/persona/versions", "user.read");
        m.put("POST /api/v1/agents/*/restore", "user.write");
        m.put("GET /api/v1/agents/*/settings", "user.read");
        m.put("PATCH /api/v1/agents/*/settings", "user.write");
        m.put("DELETE /api/v1/api-keys/*", "user.write");
        m.put("POST /api/v1/api-keys/*/test", "admin.model_test");
        m.put("DELETE /api/v1/auth/sessions/*", "user.write");
        m.put("GET /api/v1/conversations/*", "user.read");
        m.put("PATCH /api/v1/conversations/*", "user.write");
        m.put("DELETE /api/v1/conversations/*", "user.write");
        m.put("POST /api/v1/conversations/*/archive", "user.write");
        m.put("GET /api/v1/conversations/*/messages", "user.read");
        m.put("POST /api/v1/conversations/*/messages", "chat.send");
        m.put("GET /api/v1/conversations/*/messages/stream", "chat.stream");
        m.put("POST /api/v1/conversations/*/unarchive", "user.write");
        m.put("DELETE /api/v1/devices/*", "user.write");
        m.put("GET /api/v1/knowledge/documents/*", "user.read");
        m.put("DELETE /api/v1/knowledge/documents/*", "user.write");
        m.put("POST /api/v1/knowledge/documents/*/complete", "user.write");
        m.put("POST /api/v1/knowledge/documents/*/reindex", "user.write");
        m.put("GET /api/v1/knowledge/spaces/*", "user.read");
        m.put("DELETE /api/v1/knowledge/spaces/*", "user.write");
        m.put("GET /api/v1/knowledge/spaces/*/documents", "user.read");
        m.put("DELETE /api/v1/me/models/*", "user.write");
        m.put("GET /api/v1/media/*", "user.read");
        m.put("DELETE /api/v1/media/*", "user.write");
        m.put("GET /api/v1/media/*/analysis", "user.read");
        m.put("POST /api/v1/media/*/analyze", "chat.send");
        m.put("POST /api/v1/media/*/complete", "user.write");
        m.put("POST /api/v1/media/*/transcribe", "user.write");
        m.put("GET /api/v1/media/*/transcription", "user.read");
        m.put("GET /api/v1/memories/*", "user.read");
        m.put("PATCH /api/v1/memories/*", "user.write");
        m.put("DELETE /api/v1/memories/*", "user.write");
        m.put("POST /api/v1/memories/*/confirm", "user.write");
        m.put("POST /api/v1/memories/*/reject", "user.write");
        m.put("POST /api/v1/memories/conflicts/*/resolve", "user.write");
        m.put("GET /api/v1/memory-deletion-tasks/*", "user.read");
        m.put("GET /api/v1/messages/*", "user.read");
        m.put("DELETE /api/v1/messages/*", "user.write");
        m.put("POST /api/v1/messages/*/cancel", "user.write");
        m.put("POST /api/v1/messages/*/regenerate", "chat.send");
        m.put("POST /api/v1/messages/*/speech", "user.write");
        m.put("GET /api/v1/messages/*/speech", "user.read");
        m.put("GET /api/v1/subscription/orders/*", "user.read");
        m.put("DELETE /api/v1/admin/users/*/devices/*", "admin.write");
        m.put("PATCH /api/v1/agents/*/model-configs/*", "user.write");
        m.put("POST /api/v1/agents/*/persona/versions/*/rollback", "user.write");
        ROUTES = java.util.Collections.unmodifiableMap(m);
    }

    /** 全部路由（键为 `"GET /api/v1/..."`），供测试与自检。 */
    public static java.util.Map<String, String> routes() {
        return ROUTES;
    }

    /** 按策略键查；未知键返回 {@code null}。
     *
     * <p>返回 null 而不是抛异常：契约里每个端点都声明了 rate 键，
     * 但若有人新增端点却把键名写错，这里抛异常会让整个应用启动失败——
     * 调用方（{@code RateLimitFilter}）应当据此记一条 error 日志并**放行**：
     * 限流配置错误不该把业务打死，但它必须留下痕迹。
     */
    public static Policy of(String key) {
        for (Policy p : ALL) {
            if (p.key().equals(key)) {
                return p;
            }
        }
        return null;
    }

    /** 策略总数，供测试与启动自检使用。 */
    public static int size() {
        return ALL.size();
    }
}
