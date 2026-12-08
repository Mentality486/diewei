package com.diewei.security.rbac;

import com.diewei.domain.rbac.mapper.RolePermissionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 管理员权限码集合的进程内缓存（第 9 批）。
 *
 * <p><b>为什么放在 {@code diewei-security} 而不是 {@code application/admin}：</b>
 * 使用它的是 {@code PermissionAspect}，而切面必须放在本模块——只有
 * {@code diewei-security} 与 {@code diewei-api} 引入了 {@code spring-boot-starter-aop}，
 * {@code diewei-application} 与 {@code diewei-admin} 都没有 aop 依赖，
 * 切面放进那两个模块不会报错，但<b>永远织不进去</b>（没有
 * {@code @EnableAspectJAutoProxy}/{@code spring-boot-starter-aop} 就没有 AspectJ 代理），
 * 症状是「权限校验代码看起来全对，但谁都能调」。
 *
 * <p><b>为什么需要缓存：</b>{@code RolePermissionMapper.listPermissionCodesByUserId}
 * 是一条四表 join。它会在<b>每一个</b>带 {@code @RequirePermission} 的请求上执行，
 * 后台首页一次刷新就是十几个请求。管理员数量是几十级，权限变更频率是「几周一次」，
 * 这是典型的偏低命中率无关、纯粹重复读的场景。
 *
 * <p><b>为什么自己写 ConcurrentHashMap 而不上 Caffeine：</b>全仓 pom 里没有 Caffeine
 * （已 grep 确认），为一个「几十个 key、60 秒 TTL」的缓存引入新依赖不划算：
 * 真正要保证的只有两点——并发安全与「角色变更后能立刻失效」，两者用
 * {@link ConcurrentHashMap} 加一个绝对过期时间戳即可满足。
 *
 * <p><b>失效必须由角色变更方主动触发：</b>缓存条目自带 TTL 只是兜底，
 * 真正的正确性来自「改完角色立刻清」。改角色的路径在
 * {@code AdminAccountService}（分片 AUTH），它在
 * {@code replaceRoles} 事务提交后必须调用 {@link #evict(Long)}；
 * 漏调的后果是「刚给某管理员加了权限，他刷新页面仍然 403」，
 * 最长持续一个 TTL，且只在「改完立刻验证」时暴露。
 *
 * <p><b>为什么缓存空集合：</b>一个没有任何角色的管理员会查回空列表。
 * 若不缓存空集合，攻击者可以用一个无权限账号高频打任意后台接口，
 * 每次都穿透到数据库——缓存空集合把这种「合法但无权限」的请求
 * 也挡在数据库之外；代价是「刚赋权要等 TTL」，由上面的主动 {@code evict} 兜住。
 */
@Component
public class AdminPermissionCache {

    private static final Logger log = LoggerFactory.getLogger(AdminPermissionCache.class);

    /**
     * 条目存活时间（秒）。
     *
     * <p>取 60 秒是因为后台权限变更「改完就验」的场景下用户最多等一分钟，
     * 而把所有后台请求的权限查询都压到「每人每分钟最多一次 join」。
     * 再长会让漏调 {@code evict} 的后果变得不可接受，再短则缓存基本不命中。
     */
    private static final long TTL_SECONDS = 60L;

    private final RolePermissionMapper rolePermissionMapper;

    /** key = 管理员 id；value = 权限码集合 + 过期时刻。 */
    private final ConcurrentHashMap<Long, Entry> cache = new ConcurrentHashMap<>();

    public AdminPermissionCache(RolePermissionMapper rolePermissionMapper) {
        this.rolePermissionMapper = rolePermissionMapper;
    }

    /**
     * 取某管理员的权限码集合（命中缓存则直接返回）。
     *
     * <p>返回的集合是只读的（{@code Set.copyOf}），调用方不要试图修改——
     * 缓存里的集合若被外部改掉，会污染后续所有请求。
     *
     * <p>这里<b>不吞数据库异常</b>：查不到权限时抛出去让请求失败（500），
     * 而不是退化成「空权限集」。后者会把一次数据库抖动变成「所有人同时 403」，
     * 排查时看日志只有 403、没有数据库报错，极难定位。
     */
    public java.util.Set<String> permissionsOf(Long adminId) {
        if (adminId == null) {
            return java.util.Set.of();
        }
        long now = System.nanoTime();
        Entry cached = cache.get(adminId);
        if (cached != null && now < cached.expiresAtNanos) {
            return cached.permissions;
        }
        List<String> codes = rolePermissionMapper.listPermissionCodesByUserId(adminId);
        java.util.Set<String> permissions = java.util.Set.copyOf(codes);
        cache.put(adminId, new Entry(permissions, now + TTL_SECONDS * 1_000_000_000L));
        return permissions;
    }

    /**
     * 清掉某个管理员的缓存条目。
     *
     * <p><b>由 {@code AdminAccountService}（分片 AUTH）在改角色/停用账号后调用</b>，
     * 且必须在事务<b>提交之后</b>调：在事务内清缓存的话，并发请求会在提交前
     * 把旧权限集重新写回缓存，于是刚清完又变脏——这是缓存与事务叠加时最典型的顺序错误。
     */
    public void evict(Long adminId) {
        if (adminId == null) {
            return;
        }
        cache.remove(adminId);
        log.debug("已清除管理员权限缓存 adminId={}", adminId);
    }

    /** 清掉全部条目（角色表本身被改时用，例如给某个角色增减权限码）。 */
    public void evictAll() {
        int size = cache.size();
        cache.clear();
        log.debug("已清除全部管理员权限缓存，原有 {} 条", size);
    }

    /** 缓存条目：权限码集合 + 绝对过期时刻（{@code System.nanoTime()} 基准，避免受系统时钟调整影响）。 */
    private record Entry(java.util.Set<String> permissions, long expiresAtNanos) {
    }
}
