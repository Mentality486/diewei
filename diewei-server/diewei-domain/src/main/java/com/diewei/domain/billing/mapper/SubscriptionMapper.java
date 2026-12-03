package com.diewei.domain.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.billing.entity.Subscription;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 订阅 Mapper。
 *
 * <p>只在 {@code diewei-domain} 里出现（ARCHITECTURE AR-04）。
 */
@Mapper
public interface SubscriptionMapper extends BaseMapper<Subscription> {

    /**
     * 查某用户当前生效的订阅。
     *
     * <p>{@code status='ACTIVE'} 由唯一索引 {@code ux_subscription_active} 保证至多一条，
     * 所以不需要 {@code LIMIT 1} 也能确定结果唯一；仍然写上是为了让意图显式。
     */
    @Select("""
            SELECT * FROM subscription
             WHERE tenant_id = #{tenantId}
               AND user_id = #{userId}
               AND status = 'ACTIVE'
               AND deleted_at IS NULL
             LIMIT 1
            """)
    Subscription findActive(@Param("tenantId") Long tenantId, @Param("userId") Long userId);
}
