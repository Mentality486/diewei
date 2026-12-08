package com.diewei.domain.model.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.model.entity.ModelProvider;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 模型供应商 Mapper。
 *
 * <p>只读：供应商由运营维护（第 9 批后台）。端用户侧唯一用途是把
 * {@code model_definition.provider_id} 翻成 {@code providerCode}。
 */
@Mapper
public interface ModelProviderMapper extends BaseMapper<ModelProvider> {

    /**
     * 批量按 id 取供应商。
     *
     * <p>入参为空时返回空列表（调用方应短路，别让 {@code IN ()} 这种非法 SQL 发出去——
     * MyBatis 的 {@code foreach} 在空集合上会拼出 {@code IN ()}，PG 直接语法错。
     * 所以调用方必须先判空，本方法的 javadoc 就是提醒这一点。
     */
    @Select("""
            <script>
            SELECT * FROM model_provider
            WHERE deleted_at IS NULL
              AND id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<ModelProvider> listByIds(@Param("ids") List<Long> ids);

    /** 按 code 取供应商（BYOK 创建时把请求里的 {@code provider} 翻成 id）。 */
    @Select("""
            SELECT * FROM model_provider
            WHERE code = #{code}
              AND deleted_at IS NULL
            """)
    ModelProvider findByCode(@Param("code") String code);

    /** 按 id 取供应商。 */
    @Select("""
            SELECT * FROM model_provider
            WHERE id = #{id}
              AND deleted_at IS NULL
            """)
    ModelProvider findById(@Param("id") Long id);

    /**
     * 全部启用的供应商，按 {@code sort_order} 排。
     *
     * <p>{@code extra_headers} 与 {@code base_url} 一并取出：组装
     * {@link com.diewei.gateway.route.ModelRoute} 时要透传额外请求头
     * （某些兼容层用自定义头传组织 id 或版本号）。
     */
    @Select("""
            SELECT * FROM model_provider
            WHERE status = 'ENABLED'
              AND deleted_at IS NULL
            ORDER BY sort_order ASC, id ASC
            """)
    List<ModelProvider> listEnabled();

    // ------------------------------------------------------------------
    // 第 9 批（后台接口）新增。上面已有的方法一律不改。
    // ------------------------------------------------------------------

    /**
     * 列出全部供应商（含已停用），{@code GET /api/v1/admin/model-providers} 的数据源。
     *
     * <p>与 {@link #listEnabled()} 的区别只有一个：后台必须看得到
     * {@code status='DISABLED'} 的供应商，否则停用之后就再也改不回来了
     * ——「看不见所以改不了」是后台最常见的自锁形态。
     */
    @Select("""
            SELECT * FROM model_provider
            WHERE deleted_at IS NULL
            ORDER BY sort_order ASC, id ASC
            """)
    List<ModelProvider> listAll();

    /**
     * 供应商分页列表。
     *
     * <p>{@code status} 为空表示不过滤。这里的 {@code ILIKE} 与端用户检索同一取舍：
     * 供应商只有几条，扫表代价可忽略，为它建 {@code pg_trgm} 索引不划算。
     */
    @Select("""
            <script>
            SELECT * FROM model_provider
            WHERE deleted_at IS NULL
            <if test="status != null and status != ''">
              AND status = #{status}
            </if>
            <if test="keyword != null and keyword != ''">
              AND (code ILIKE '%' || #{keyword} || '%' OR name ILIKE '%' || #{keyword} || '%')
            </if>
            ORDER BY sort_order ASC, id ASC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<ModelProvider> listPage(@Param("status") String status,
                                 @Param("keyword") String keyword,
                                 @Param("limit") int limit,
                                 @Param("offset") long offset);

    /** 与 {@link #listPage} 同条件的总数。 */
    @Select("""
            <script>
            SELECT COUNT(*) FROM model_provider
            WHERE deleted_at IS NULL
            <if test="status != null and status != ''">
              AND status = #{status}
            </if>
            <if test="keyword != null and keyword != ''">
              AND (code ILIKE '%' || #{keyword} || '%' OR name ILIKE '%' || #{keyword} || '%')
            </if>
            </script>
            """)
    long countPage(@Param("status") String status, @Param("keyword") String keyword);
}
