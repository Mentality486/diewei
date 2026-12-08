package com.diewei.domain.rbac.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.rbac.entity.Role;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

/**
 * 角色表 Mapper。
 *
 * <p><b>为什么手写 SQL 里处处显式写 {@code deleted_at IS NULL}</b>：{@code @TableLogic}
 * 只对 MyBatis-Plus 自己的方法生效，手写 {@code @Select} 不会被自动追加条件。
 * 漏一次就会让已删角色重新出现在后台列表里，而这种漏法在编译期看不出来。
 *
 * <p><b>为什么这里不带 tenant_id 过滤</b>：{@code role} 是平台级资源，管理员没有租户
 * （{@code app_user.user_type='ADMIN'} 时 {@code tenant_id} 恒为 NULL）。后台的角色
 * 定义对全体管理员共用，租户维度只出现在 {@code user_role} 上。
 */
@Mapper
public interface RoleMapper extends BaseMapper<Role> {

    /** 列清单，避免各查询之间漏列不一致。 */
    String COLUMNS = """
            id, code, name, description, builtin, created_at, updated_at, deleted_at
            """;

    /** 按 code 查角色；不存在或已删返回 null。 */
    @Select("SELECT " + COLUMNS + " FROM role WHERE code = #{code} AND deleted_at IS NULL")
    Role findByCode(@Param("code") String code);

    /** 按 id 查角色；不存在或已删返回 null。 */
    @Select("SELECT " + COLUMNS + " FROM role WHERE id = #{id} AND deleted_at IS NULL")
    Role findById(@Param("id") Long id);

    /**
     * 列出全部可用角色，内置角色排在前面。
     *
     * <p>后台只有一屏角色（当前 6 个），一次取全量比分页更贴近用法：
     * 管理员的「角色下拉」与「角色列表」是同一份数据，分页只会把下拉拆坏。
     */
    @Select("SELECT " + COLUMNS + " FROM role WHERE deleted_at IS NULL "
            + "ORDER BY builtin DESC, code ASC")
    List<Role> listAll();

    /** 按 code 批量查角色（管理员创建时校验 roleCodes 用）。调用方负责短路空集合。 */
    @Select("<script>"
            + "SELECT " + COLUMNS + " FROM role WHERE deleted_at IS NULL AND code IN "
            + "<foreach collection=\"codes\" item=\"c\" open=\"(\" separator=\",\" close=\")\">#{c}</foreach>"
            + " ORDER BY code ASC"
            + "</script>")
    List<Role> listByCodes(@Param("codes") Collection<String> codes);
}
