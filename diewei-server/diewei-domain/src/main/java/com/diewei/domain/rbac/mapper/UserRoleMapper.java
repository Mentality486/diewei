package com.diewei.domain.rbac.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.rbac.entity.UserRole;
import com.diewei.domain.rbac.model.UserRoleCodeRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 管理员-角色关联 Mapper。
 *
 * <p><b>{@code tenant_id} 对管理员恒为 NULL</b>：{@code app_user} 有
 * {@code ck_app_user_tenant} 约束——{@code user_type='ADMIN'} 要求
 * {@code tenant_id IS NULL}，{@code user_type='END_USER'} 要求非空。
 * {@code user_role.tenant_id} 只是历史遗留的可空列，本批所有写入一律传 null，
 * 不要从上下文里取租户（管理员根本没有租户）。
 *
 * <p><b>为什么「全量替换」是先软删后插</b>：{@code ux_user_role (user_id, role_id)}
 * 是条件唯一索引，同一个 (user, role) 只要没删过就插不进去。改角色时若只插不删，
 * 「保留原角色 + 加一个新角色」会整条失败；先软删再插则无论交集多大都能收敛到目标状态。
 */
@Mapper
public interface UserRoleMapper extends BaseMapper<UserRole> {

    /** 列出某个管理员的角色码（后台 {@code AdminMeDto.roles} 的数据源）。 */
    @Select("""
            SELECT r.code
            FROM user_role ur
            JOIN role r ON r.id = ur.role_id AND r.deleted_at IS NULL
            WHERE ur.user_id = #{userId}
              AND ur.deleted_at IS NULL
            ORDER BY r.code
            """)
    List<String> listRoleCodesByUserId(@Param("userId") Long userId);

    /**
     * 批量查多个管理员的角色码，供列表页一次性拼装（避免 N+1）。
     *
     * <p>调用方负责在空集合时短路：{@code IN ()} 在 PG 里是语法错误，不是空结果。
     */
    @Select("""
            <script>
            SELECT ur.user_id AS user_id, r.code AS code
            FROM user_role ur
            JOIN role r ON r.id = ur.role_id AND r.deleted_at IS NULL
            WHERE ur.deleted_at IS NULL
              AND ur.user_id IN
              <foreach collection="userIds" item="uid" open="(" separator="," close=")">#{uid}</foreach>
            ORDER BY ur.user_id, r.code
            </script>
            """)
    List<UserRoleCodeRow> listRoleCodesByUserIds(@Param("userIds") List<Long> userIds);

    /**
     * 全量替换某个管理员的角色：先软删现有全部关联，再逐条插入目标角色。
     *
     * <p>调用方必须在<b>同一事务</b>里调用 {@link #softDeleteByUserId(Long)} 与
     * {@link #insertIgnoreDuplicate(Long, Long, Long)}，否则中间态会让该管理员
     * 短暂失去全部权限，一个正在进行的请求会被判 2002。
     */
    @Update("""
            UPDATE user_role
            SET deleted_at = now(), updated_at = now()
            WHERE user_id = #{userId}
              AND deleted_at IS NULL
            """)
    int softDeleteByUserId(@Param("userId") Long userId);

    /**
     * 给管理员挂一个角色（重复时跳过）。
     *
     * <p>{@code ON CONFLICT} 必须带与 {@code ux_user_role} 相同的条件谓词
     * {@code WHERE deleted_at IS NULL}，否则 PG 找不到可用于冲突判定的唯一索引。
     *
     * @param grantedBy 授权人（管理员 id）；系统自举时可为 null
     */
    @Insert("""
            INSERT INTO user_role (tenant_id, user_id, role_id, granted_by, created_at, updated_at)
            VALUES (NULL, #{userId}, #{roleId}, #{grantedBy}, now(), now())
            ON CONFLICT (user_id, role_id) WHERE deleted_at IS NULL DO NOTHING
            """)
    int insertIgnoreDuplicate(@Param("userId") Long userId,
                              @Param("roleId") Long roleId,
                              @Param("grantedBy") Long grantedBy);
}
