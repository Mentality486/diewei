package com.diewei.domain.rbac.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.rbac.entity.RolePermission;
import com.diewei.domain.rbac.model.RolePermissionCodeRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 角色-权限关联 Mapper。
 *
 * <p><b>为什么这里提供「按 userId 一次查出全部权限码」的 join 查询</b>：
 * 权限切面在每个受保护请求上都要判定一次。若按「用户→角色→角色权限」
 * 分三步查，一个请求就是 3 次往返；一条 join 只需 1 次，再配上层缓存
 * （{@code AdminPermissionCache}）后实际开销可忽略。
 *
 * <p><b>为什么 join 要带 {@code rp.deleted_at IS NULL} 与 {@code r.deleted_at IS NULL}</b>：
 * 收回某个角色的权限走的是软删（{@code role_permission.deleted_at}），
 * 漏掉这个条件会让已收回的权限继续生效——这是权限系统里最危险的一类回归，
 * 因为它在「正常路径」上完全看不出来。
 */
@Mapper
public interface RolePermissionMapper extends BaseMapper<RolePermission> {

    /**
     * 一次查出某个管理员的全部权限码（去重）。
     *
     * <p>返回的是 {@code permission.code} 字符串列表，直接与
     * {@code RequirePermission.value()} 做包含判断，不再回表拼 {@code Permission} 实体。
     */
    @Select("""
            SELECT DISTINCT p.code
            FROM user_role ur
            JOIN role r ON r.id = ur.role_id
                       AND r.deleted_at IS NULL
            JOIN role_permission rp ON rp.role_id = r.id
                       AND rp.deleted_at IS NULL
            JOIN permission p ON p.id = rp.permission_id
                       AND p.deleted_at IS NULL
            WHERE ur.user_id = #{userId}
              AND ur.deleted_at IS NULL
            ORDER BY p.code
            """)
    List<String> listPermissionCodesByUserId(@Param("userId") Long userId);

    /**
     * 按 roleId 列出该角色的权限码。
     *
     * <p>后台「角色详情」与「角色列表里的 permissions 数组」都走这条。
     * 与 {@link #listPermissionCodesByUserId(Long)} 的区别只在过滤维度：
     * 一个是「人」，一个是「角色」。
     */
    @Select("""
            SELECT p.code
            FROM role_permission rp
            JOIN permission p ON p.id = rp.permission_id
                       AND p.deleted_at IS NULL
            WHERE rp.role_id = #{roleId}
              AND rp.deleted_at IS NULL
            ORDER BY p.code
            """)
    List<String> listPermissionCodesByRoleId(@Param("roleId") Long roleId);

    /**
     * 一次查出多个角色的权限码，带 role_id 以便在应用层分组。
     *
     * <p>为什么不复用 {@link #listPermissionCodesByRoleId(Long)} 循环调用：
     * {@code GET /admin/roles} 一屏 6 个角色，循环就是 6 次往返；
     * 这里是 1 次。调用方负责在空集合时短路（{@code IN ()} 是语法错误）。
     */
    @Select("""
            <script>
            SELECT rp.role_id AS role_id, p.code AS code
            FROM role_permission rp
            JOIN permission p ON p.id = rp.permission_id
                       AND p.deleted_at IS NULL
            WHERE rp.deleted_at IS NULL
              AND rp.role_id IN
              <foreach collection="roleIds" item="rid" open="(" separator="," close=")">#{rid}</foreach>
            ORDER BY rp.role_id, p.code
            </script>
            """)
    List<RolePermissionCodeRow> listPermissionCodesByRoleIds(@Param("roleIds") List<Long> roleIds);

    /**
     * 给角色追加一个权限（重复时静默跳过）。
     *
     * <p>{@code ON CONFLICT ... DO NOTHING} 依赖 {@code ux_role_permission}：
     * 注意它是<b>条件唯一索引</b>（{@code WHERE deleted_at IS NULL}），
     * 所以冲突判定也必须带上同样的条件谓词，否则 PG 找不到能落地的唯一索引
     * 直接报错而不是跳过。
     */
    @Insert("""
            INSERT INTO role_permission (role_id, permission_id, created_at, updated_at)
            VALUES (#{roleId}, #{permissionId}, now(), now())
            ON CONFLICT (role_id, permission_id) WHERE deleted_at IS NULL DO NOTHING
            """)
    int insertIgnoreDuplicate(@Param("roleId") Long roleId, @Param("permissionId") Long permissionId);

    /**
     * 软删角色下的全部权限关联（角色改权限集时先清空再重建）。
     *
     * <p>为什么软删而不是 DELETE：软删能保住「谁在什么时候收回了哪个权限」的痕迹，
     * 硬删会让这段历史彻底消失。{@code role_permission} 与 {@code permission}
     * 之间的外键虽然带 {@code ON DELETE CASCADE}，但那只在删物理行时触发，
     * 与软删无关；而 {@code ux_role_permission} 是条件唯一索引，
     * 软删后同一对 (role_id, permission_id) 可以重新插入。
     */
    @Update("""
            UPDATE role_permission
            SET deleted_at = now(), updated_at = now()
            WHERE role_id = #{roleId}
              AND deleted_at IS NULL
            """)
    int softDeleteByRoleId(@Param("roleId") Long roleId);
}
