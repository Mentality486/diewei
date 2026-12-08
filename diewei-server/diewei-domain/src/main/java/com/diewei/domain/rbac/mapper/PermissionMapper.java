package com.diewei.domain.rbac.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.rbac.entity.Permission;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 权限码表 Mapper。
 *
 * <p>权限码是<b>编译期常量而不是运营数据</b>：真正的来源是
 * {@code com.diewei.common.security.PermissionCode} 与迁移 V6 的种子，两边一一对应。
 * 表存在的意义是让 {@code role_permission} 有稳定的外键，而不是让人在后台新增权限码——
 * 新增一个码意味着要同步改 Java 常量、改契约、改前端路由守卫，不是一条 INSERT 的事。
 */
@Mapper
public interface PermissionMapper extends BaseMapper<Permission> {

    /** 列清单。 */
    String COLUMNS = """
            id, code, name, module, action, description, created_at, updated_at, deleted_at
            """;

    /**
     * 列出全部权限码，按模块再按动作排序。
     *
     * <p>后台权限矩阵是「模块 × 动作」的表格，按 module/action 排序可以直接按行渲染，
     * 不需要前端再排一次。
     */
    @Select("SELECT " + COLUMNS + " FROM permission WHERE deleted_at IS NULL "
            + "ORDER BY module ASC, action ASC")
    List<Permission> listAll();

    /** 按 code 查权限；不存在或已删返回 null。 */
    @Select("SELECT " + COLUMNS + " FROM permission WHERE code = #{code} AND deleted_at IS NULL")
    Permission findByCode(@Param("code") String code);
}
