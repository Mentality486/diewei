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
}
