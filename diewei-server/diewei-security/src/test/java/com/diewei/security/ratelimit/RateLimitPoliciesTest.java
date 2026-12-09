package com.diewei.security.ratelimit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 契约与实现的一致性断言。
 *
 * <p>这些断言的价值不在「今天是不是通过」，而在于**有人改错时会不会被拦住**：
 * 阈值表是生成文件，但生成器的输入（{@code tools/api/api_endpoints.py}）是人写的，
 * 一个键名拼错就能让某个端点悄悄从"限流"变成"不限流"——那种失效在运行时没有任何症状。
 */
class RateLimitPoliciesTest {

    @Test
    @DisplayName("19 项策略全部就位，键名唯一且非空")
    void allPoliciesPresent() {
        assertThat(RateLimitPolicies.size()).isEqualTo(19);

        assertThat(RateLimitPolicies.ALL)
                .allSatisfy(p -> {
                    assertThat(p.key()).isNotBlank();
                    assertThat(p.limit()).isPositive();
                    assertThat(p.scope()).isNotNull();
                    assertThat(p.label()).isNotBlank();
                });

        assertThat(RateLimitPolicies.ALL)
                .extracting(RateLimitPolicies.Policy::key)
                .doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("令牌桶策略必须有正的窗口；并发策略窗口必须为 0")
    void windowMatchesKind() {
        for (RateLimitPolicies.Policy p : RateLimitPolicies.ALL) {
            if (p.isBucket()) {
                assertThat(p.window())
                        .as("%s 是令牌桶，窗口必须为正", p.key())
                        .isPositive();
            } else {
                assertThat(p.window())
                        .as("%s 是并发闸门，窗口必须为 0", p.key())
                        .isZero();
            }
        }
    }

    @Test
    @DisplayName("契约里每个端点声明的 rate 键都能在策略表里找到")
    void everyRouteResolvesToAPolicy() {
        assertThat(RateLimitPolicies.routes()).isNotEmpty();

        for (Map.Entry<String, String> e : RateLimitPolicies.routes().entrySet()) {
            assertThat(RateLimitPolicies.of(e.getValue()))
                    .as("路由 %s 声明了 rate=%s，但策略表里没有这个键", e.getKey(), e.getValue())
                    .isNotNull();
        }
    }

    @Test
    @DisplayName("161 个端点全部有路由条目（漏一个就等于漏一个端点没限流）")
    void routeCountMatchesEndpointCount() {
        // 契约实测 161 个端点，method+pattern 冲突 0 个 -> 理论上应是 161。
        // 若这个数字变了，先确认是「新增端点」还是「路由表生成逻辑漏了方法/路径」。
        //
        // 2026-12-04：155 -> 157，新增 GET/PATCH /api/v1/agents/{id}/settings
        // （Agent 运行参数七项）。这是「新增端点」那一类，路由表两侧都跟上了。
        // 2026-12-08：157 -> 158，新增 POST /api/v1/admin/admins/{id}/reset-password
        // （R-OPS-02 重置管理员初始口令），同样是「新增端点」。
        // 2026-12-08：158 -> 160，新增 POST/GET /api/v1/account/export-request
        // （第 25 批 数据导出），同样是「新增端点」。
        // 2026-12-08：160 -> 161，新增 GET /api/v1/admin/models/{id}（C-3 模型详情），
        // 同样是「新增端点」。
        // 2026-12-09：168 -> 171，新增个人自定义服务 3 个端点：GET/POST /api/v1/me/models、DELETE /api/v1/me/models/{id}（D-168）；
        // 2026-12-08：161 -> 168，新增支付通道 7 个端点：POST/GET /api/v1/subscription/orders、
        // GET /api/v1/subscription/orders/{orderNo}、POST /api/v1/payments/notify/{wechat,alipay}、
        // GET /api/v1/admin/payments/orders、GET /api/v1/admin/payments/orders/{orderNo}。
        // 回调两条 auth=NONE 复用 user.write 的 rate key（无身份请求按 IP 限流）。
        assertThat(RateLimitPolicies.routes()).hasSize(171);
    }

    @Test
    @DisplayName("路由键形如 `METHOD /api/v1/...`，且占位符已转成 Ant 的 *")
    void routesAreMethodPrefixedAntPatterns() {
        assertThat(RateLimitPolicies.routes().keySet()).allSatisfy(route -> {
            int sp = route.indexOf(' ');
            assertThat(sp).as("路由 %s 缺少方法与路径之间的空格", route).isPositive();
            assertThat(route.substring(0, sp)).isIn("GET", "POST", "PUT", "PATCH", "DELETE");
            assertThat(route.substring(sp + 1)).startsWith("/api/v1/");
            assertThat(route).as("契约里的 {id} 必须已转成 Ant 的 *").doesNotContain("{");
        });
    }

    @Test
    @DisplayName("未知键返回 null 而不是抛异常（配置错误不该让应用起不来）")
    void unknownKeyReturnsNull() {
        assertThat(RateLimitPolicies.of("no.such.policy")).isNull();
    }

    @Test
    @DisplayName("关键策略的阈值与契约文档逐字一致")
    void criticalThresholds() {
        assertThat(RateLimitPolicies.of("auth.login"))
                .isNotNull()
                .satisfies(p -> {
                    assertThat(p.limit()).isEqualTo(10);
                    assertThat(p.window()).isEqualTo(60);
                    assertThat(p.scope()).isEqualTo(RateLimitPolicies.Scope.IP);
                });

        assertThat(RateLimitPolicies.of("auth.register"))
                .satisfies(p -> {
                    assertThat(p.limit()).isEqualTo(10);
                    assertThat(p.window()).isEqualTo(3600);   // 每小时
                    assertThat(p.scope()).isEqualTo(RateLimitPolicies.Scope.IP);
                });

        assertThat(RateLimitPolicies.of("auth.forgot"))
                .satisfies(p -> {
                    assertThat(p.limit()).isEqualTo(5);
                    assertThat(p.window()).isEqualTo(3600);
                });

        assertThat(RateLimitPolicies.of("auth.refresh"))
                .satisfies(p -> {
                    assertThat(p.limit()).isEqualTo(60);
                    assertThat(p.window()).isEqualTo(60);
                    assertThat(p.scope()).isEqualTo(RateLimitPolicies.Scope.USER);
                });

        // 并发型策略不能在过滤器里被当成令牌桶消费
        assertThat(RateLimitPolicies.of("chat.stream"))
                .satisfies(p -> {
                    assertThat(p.isBucket()).isFalse();
                    assertThat(p.limit()).isEqualTo(3);
                });

        // 管理员维度三种，两个计数档位
        assertThat(RateLimitPolicies.of("admin.read").scope()).isEqualTo(RateLimitPolicies.Scope.ADMIN);
        assertThat(RateLimitPolicies.of("admin.quota_adjust").window()).isEqualTo(3600);
    }
}
