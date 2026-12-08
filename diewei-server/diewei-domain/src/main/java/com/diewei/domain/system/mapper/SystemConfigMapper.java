package com.diewei.domain.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.system.entity.SystemConfig;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Collection;
import java.util.List;

/**
 * 系统配置 Mapper。
 *
 * <p><b>为什么列表查询按 {@code group_name} 再按 {@code config_key} 排序</b>：
 * 后台的配置页是「按分组折叠」的，顺序由后端给定可以让前端只做分组、不做排序，
 * 避免「同一个分组在两次请求里顺序不同」这种只在刷新时才被发现的抖动。
 *
 * <p><b>为什么改值要手写 SQL 而不是 {@code updateById}</b>：本表有
 * {@code trg_system_config_updated_at} 维护 {@code updated_at}，但
 * {@code updateById} 会把实体里所有非空字段一起写回去——包括调用方从
 * 别处读来的 {@code config_value}。改一项配置却顺手把另一项改回旧值，
 * 是并发编辑时最典型的丢更新。所以这里只写「要改的那几列」。
 *
 * <p>本表 <b>不对租户隔离</b>：{@code system_config} 是平台级配置，没有
 * {@code tenant_id} 列。管理员改它影响全体租户，因此必须有 {@code config:write} 权限。
 */
@Mapper
public interface SystemConfigMapper extends BaseMapper<SystemConfig> {

    /** 列清单。 */
    String COLUMNS = """
            id, config_key, config_value, value_type, group_name, description,
            is_secret, editable, created_at, updated_at, deleted_at
            """;

    /** 按 key 查配置；不存在或已删返回 null。 */
    @Select("SELECT " + COLUMNS + " FROM system_config WHERE config_key = #{configKey} "
            + "AND deleted_at IS NULL")
    SystemConfig findByKey(@Param("configKey") String configKey);

    /**
     * 列出全部配置（可按分组过滤）。
     *
     * <p>参数为 null 表示不过滤。配置项总数是几十条量级，一次取全量即可，
     * 不需要分页——分页只会让「按分组折叠」的前端逻辑变复杂。
     */
    @Select("<script>"
            + "SELECT " + COLUMNS + " FROM system_config WHERE deleted_at IS NULL"
            + "<if test=\"groupName != null and groupName != ''\"> AND group_name = #{groupName}</if>"
            + " ORDER BY group_name ASC, config_key ASC"
            + "</script>")
    List<SystemConfig> listAll(@Param("groupName") String groupName);

    /** 按 key 批量取（一次读一组配置，避免逐条查）。调用方负责短路空集合。 */
    @Select("<script>"
            + "SELECT " + COLUMNS + " FROM system_config WHERE deleted_at IS NULL AND config_key IN "
            + "<foreach collection=\"keys\" item=\"k\" open=\"(\" separator=\",\" close=\")\">#{k}</foreach>"
            + " ORDER BY config_key ASC"
            + "</script>")
    List<SystemConfig> listByKeys(@Param("keys") Collection<String> keys);

    /**
     * 改某项配置的值（不动其他列）。
     *
     * @return 影响行数；0 表示该项不存在或已被软删，调用方据此返 404
     */
    @Update("""
            UPDATE system_config
            SET config_value = #{configValue}, updated_at = now()
            WHERE config_key = #{configKey}
              AND deleted_at IS NULL
            """)
    int updateValue(@Param("configKey") String configKey, @Param("configValue") String configValue);
}
