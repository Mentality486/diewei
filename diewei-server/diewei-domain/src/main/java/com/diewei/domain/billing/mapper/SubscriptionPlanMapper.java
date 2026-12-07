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
}
