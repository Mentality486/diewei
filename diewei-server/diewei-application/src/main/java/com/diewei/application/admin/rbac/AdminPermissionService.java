package com.diewei.application.admin.rbac;

import com.diewei.domain.rbac.mapper.RolePermissionMapper;
import com.diewei.domain.rbac.mapper.UserRoleMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 管理员权限查询（第 9 批）。
 *
 * <p><b>职责边界：只读。</b>这一类查询有两个消费方：
 * {@code GET /admin/me}（分片 AUTH，回显当前管理员的角色与权限码）与
 * {@code PermissionAspect}（判权限）。本类<b>不缓存</b>：缓存放在
 * {@code diewei-security} 的 {@code AdminPermissionCache} 里，因为只有切面
 * 处在「每请求一次」的热路径上，而 {@code /admin/me} 是一次性的。
 * 若把缓存也放这里，application 层就要背上「什么时候该失效」的认知负担，
 * 而它与改角色的那次写入不在同一个模块，很容易漏。
 *
 * <p><b>为什么不复用 {@code AdminPermissionCache}：</b>{@code diewei-application}
 * 不依赖 {@code diewei-security}（pom 实测：application 只有 common/domain/gateway
 * + spring-tx），反过来 security 依赖 domain 与 common。把缓存搬进 application
 * 会让 security 反向依赖 application，直接踩架构门禁。
 *
 * <p><b>取管理员身份一律用 {@code TenantContext.require().userId()}</b>，
 * 绝不调 {@code TenantContext.tenantId()}：管理员没有租户，
 * 后者在管理员上下文里会抛 {@code FORBIDDEN}（"当前身份不属于任何租户"），
 * 把一次正常的后台查询变成 403。
 */
@Service
@RequiredArgsConstructor
public class AdminPermissionService {

    private final RolePermissionMapper rolePermissionMapper;

    private final UserRoleMapper userRoleMapper;

    /**
     * 当前管理员的权限码集合（去重、按码升序）。
     *
     * <p>返回 {@link java.util.Set} 而不是 {@code List}：调用方要做的只有
     * 「包含判断」，而契约 {@code AdminMeDto.permissions} 是数组，
     * 序列化顺序由 Jackson 按 Set 迭代顺序给出——这里底层是
     * {@code ORDER BY p.code} 查回来的 {@code LinkedHashSet} 语义，
     * 所以输出是稳定的，前端做快照比对不会因为顺序抖动误判「权限变了」。
     *
     * <p>管理员不存在或没有任何角色时返回空集合而不是 null：
     * 「没有任何权限」与「查不到这个人」在这里是同一个业务结果——
     * 都是「什么都干不了」，调用方不该被迫区分。
     */
    public java.util.Set<String> permissionCodesOf(Long adminId) {
        if (adminId == null) {
            return java.util.Set.of();
        }
        List<String> codes = rolePermissionMapper.listPermissionCodesByUserId(adminId);
        return java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(codes));
    }

    /** 当前管理员的角色码列表（契约 {@code AdminMeDto.roles}）。 */
    public List<String> roleCodesOf(Long adminId) {
        if (adminId == null) {
            return List.of();
        }
        return userRoleMapper.listRoleCodesByUserId(adminId);
    }

    /**
     * 判断某管理员是否拥有某个权限码。
     *
     * <p>给「需要按权限决定<b>返回内容</b>而不是拦截请求」的场景用：
     * 例如 {@code GET /admin/me} 要把权限码列出来，而某些字段只对有
     * {@code admin:write} 的人返回。这类判断不能用切面（切面只会抛 403）。
     */
    public boolean hasPermission(Long adminId, String permissionCode) {
        if (adminId == null || permissionCode == null || permissionCode.isBlank()) {
            return false;
        }
        return permissionCodesOf(adminId).contains(permissionCode);
    }
}
