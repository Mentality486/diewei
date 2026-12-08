package com.diewei.domain.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.billing.entity.SubscriptionPlan;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 订阅套餐 Mapper。
 *
 * <p>本批只需要「按 code 取套餐」——创建 Agent 时读 {@code agent_limit}。
 * 套餐是平台级配置表，查询不带 {@code tenant_id}。
 */
@Mapper
public interface SubscriptionPlanMapper extends BaseMapper<SubscriptionPlan> {

    @Select("""
            SELECT * FROM subscription_plan
            WHERE code = #{code}
              AND status = 'ACTIVE'
              AND deleted_at IS NULL
            ORDER BY id
            LIMIT 1
            """)
    SubscriptionPlan findByCode(@Param("code") String code);

    /**
     * 全部在售套餐（{@code GET /plans} 的数据源）。
     *
     * <p>按 {@code sort_order} 升序、{@code id} 兜底：套餐是给用户看的价目表，
     * 顺序必须是运营定的（FREE 在前、PRO 在后），而不是数据库的物理顺序。
     *
     * <p>过滤 {@code status='ACTIVE'}：下架的套餐不能出现在价目表里，
     * 否则用户点进去会拿到 1704。已购用户不受影响（订阅行里存的是 {@code plan_code} 快照）。
     */
    @Select("""
            SELECT * FROM subscription_plan
            WHERE status = 'ACTIVE'
              AND deleted_at IS NULL
            ORDER BY sort_order, id
            """)
    java.util.List<SubscriptionPlan> listActive();

    // ------------------------------------------------------------------
    // 第 9 批（后台接口）新增。上面已有的方法一律不改。
    // ------------------------------------------------------------------

    /**
     * 后台套餐分页列表（{@code GET /api/v1/admin/subscription-plans}）。
     *
     * <p><b>与 {@link #listActive()} 的关键差别是不过滤 {@code status}</b>：
     * 后台必须看得到 {@code ARCHIVED} 的套餐，理由很实际——运营把某个套餐下架
     * 之后，还要能在后台列表里找到它、改回去或者确认其历史订阅还在引用。
     * 若这里也按 {@code ACTIVE} 过滤，"下架"就变成了一个单向不可逆操作。
     *
     * @param status 可空的精确状态过滤（ACTIVE / ARCHIVED / 其它库内值）
     */
    @Select("""
            <script>
            SELECT * FROM subscription_plan
            WHERE deleted_at IS NULL
            <if test="status != null and status != ''">
              AND status = #{status}
            </if>
            ORDER BY sort_order, id
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    java.util.List<SubscriptionPlan> listPage(@Param("status") String status,
                                              @Param("limit") int limit,
                                              @Param("offset") long offset);

    /** 与 {@link #listPage} 同条件的总数。 */
    @Select("""
            <script>
            SELECT COUNT(*) FROM subscription_plan
            WHERE deleted_at IS NULL
            <if test="status != null and status != ''">
              AND status = #{status}
            </if>
            </script>
            """)
    long countPage(@Param("status") String status);
}
