package com.diewei.domain.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.billing.entity.Subscription;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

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

    /**
     * 关掉自动续费（契约 {@code POST /subscription/cancel}）。
     *
     * <p><b>为什么不改 {@code status}</b>：取消自动续费不等于立即失效——契约写明
     * 「当前周期结束前仍可用，到期后 status=EXPIRED」。这里只置 {@code auto_renew=false}
     * 并记 {@code cancelled_at}，到期由周期扫描任务改成 EXPIRED（第 8 批只做前者）。
     *
     * <p>用显式 SQL 而不是 {@code updateById}：{@code updateById} 会忽略 null 字段，
     * 而 {@code cancelled_at} 恰好可能为 null（将来支持「恢复自动续费」时要清空它）。
     */
    @Update("""
            UPDATE subscription
               SET auto_renew = #{autoRenew},
                   cancelled_at = #{cancelledAt},
                   cancel_reason = #{cancelReason},
                   updated_at = now()
             WHERE id = #{id}
               AND tenant_id = #{tenantId}
               AND deleted_at IS NULL
            """)
    int updateAutoRenew(@Param("tenantId") Long tenantId,
                        @Param("id") Long id,
                        @Param("autoRenew") boolean autoRenew,
                        @Param("cancelledAt") Instant cancelledAt,
                        @Param("cancelReason") String cancelReason);
}
