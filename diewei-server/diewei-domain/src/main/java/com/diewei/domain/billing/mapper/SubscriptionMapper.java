package com.diewei.domain.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.billing.entity.Subscription;
import com.diewei.domain.billing.model.SubscriptionAdminRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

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

    // ------------------------------------------------------------------
    // 第 9 批（后台接口）新增。上面已有的方法一律不改。
    // ------------------------------------------------------------------

    /**
     * 后台订阅列表的联合投影列。{@code plan_name} 来自 join，不见于 subscription 表。
     *
     * <p><b>末尾那个空格是必需的</b>：这一串会被直接拼在 {@code SELECT} 与 {@code FROM}
     * 之间。拼进 SQL 的下一段是文本块，而文本块会剥离每行尾随空格，
     * 少这一个空格就会拼出 {@code ... s.created_at AS created_atFROM subscription s}，
     * 编译期完全看不出来，运行到这个接口才报语法错。
     */
    String ADMIN_COLUMNS = "s.id AS id, "
            + "s.tenant_id AS tenant_id, "
            + "s.user_id AS user_id, "
            + "s.plan_code AS plan_code, "
            + "p.name AS plan_name, "
            + "s.status AS status, "
            + "s.billing_cycle AS billing_cycle, "
            + "s.current_period_start AS current_period_start, "
            + "s.current_period_end AS current_period_end, "
            + "s.auto_renew AS auto_renew, "
            + "s.cancelled_at AS cancelled_at, "
            + "p.price_monthly AS price_monthly, "
            + "s.created_at AS created_at ";

    /**
     * 后台订阅分页列表（{@code GET /api/v1/admin/subscriptions}）。
     *
     * <p>{@code LEFT JOIN subscription_plan} 而不是内连接：套餐行被软删后
     * 历史订阅行仍然存在（订阅是合同，不该随套餐消失），用内连接会让这些行
     * 从后台列表里凭空消失——运营恰好在「查某个已下架套餐的存量订阅」时
     * 会找不到任何数据。左连接下 {@code planName} 为 null，前端展示成
     * 「（套餐已删除）」即可。
     *
     * <p>{@code planCode} 过滤落在 {@code s.plan_code}（订阅行自带的快照）上，
     * 不是 {@code p.code}：运营要查的是"买过 XX 套餐的人"，即便该套餐后来改过 code。
     */
    @Select("<script>SELECT " + ADMIN_COLUMNS + """
            FROM subscription s
            LEFT JOIN subscription_plan p ON p.code = s.plan_code AND p.deleted_at IS NULL
            WHERE s.deleted_at IS NULL
            <if test="planCode != null and planCode != ''">
              AND s.plan_code = #{planCode}
            </if>
            <if test="status != null and status != ''">
              AND s.status = #{status}
            </if>
            ORDER BY s.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<SubscriptionAdminRow> listPage(@Param("planCode") String planCode,
                                       @Param("status") String status,
                                       @Param("limit") int limit,
                                       @Param("offset") long offset);

    /** 与 {@link #listPage} 同条件的总数。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM subscription s
            WHERE s.deleted_at IS NULL
            <if test="planCode != null and planCode != ''">
              AND s.plan_code = #{planCode}
            </if>
            <if test="status != null and status != ''">
              AND s.status = #{status}
            </if>
            </script>
            """)
    long countPage(@Param("planCode") String planCode, @Param("status") String status);

    /**
     * 即将到期的订阅（{@code GET /api/v1/admin/subscriptions/expiring?days=N}）。
     *
     * <p>口径：{@code status='ACTIVE'} 且 {@code current_period_end} 落在
     * {@code [now, now + days]} 之间。只取 ACTIVE 是因为 CANCELLED/EXPIRED
     * 已经不再产生续费动作，把它们混进来只会淹没有效名单。
     *
     * <p>按 {@code current_period_end} 升序：最紧急的排最前，运营从上往下看
     * 就能按顺序处理，不需要自己在脑子里排序。
     *
     * <p>走 {@code ix_subscription_due}（{@code current_period_end WHERE status='ACTIVE' AND deleted_at IS NULL}），
     * 所以这里的条件顺序与索引谓词保持一致，避免全表扫。
     */
    @Select("SELECT " + ADMIN_COLUMNS + """
            FROM subscription s
            LEFT JOIN subscription_plan p ON p.code = s.plan_code AND p.deleted_at IS NULL
            WHERE s.deleted_at IS NULL
              AND s.status = 'ACTIVE'
              AND s.current_period_end IS NOT NULL
              AND s.current_period_end >= #{from}
              AND s.current_period_end <= #{to}
            ORDER BY s.current_period_end ASC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<SubscriptionAdminRow> listExpiring(@Param("from") Instant from,
                                           @Param("to") Instant to,
                                           @Param("limit") int limit,
                                           @Param("offset") long offset);

    /** 与 {@link #listExpiring} 同口径的总数。 */
    @Select("""
            SELECT COUNT(*)
            FROM subscription s
            WHERE s.deleted_at IS NULL
              AND s.status = 'ACTIVE'
              AND s.current_period_end IS NOT NULL
              AND s.current_period_end >= #{from}
              AND s.current_period_end <= #{to}
            """)
    long countExpiring(@Param("from") Instant from, @Param("to") Instant to);

    // ------------------------------------------------------------------
    // 支付通道（V14）新增：支付成功后需先结束旧的 ACTIVE 再插新订阅。
    // ------------------------------------------------------------------

    /**
     * 把某条 ACTIVE 订阅置为 EXPIRED（支付成功后切换套餐时用）。
     *
     * <p>必须在插入新 ACTIVE 订阅之前调用：{@code ux_subscription_active} 只允许
     * 同一用户同时存在一条 ACTIVE，不先结束旧的会撞唯一索引（D-128 同类问题）。
     * 带 {@code status='ACTIVE'} 条件，避免误伤已取消/过期的行。
     */
    @Update("""
            UPDATE subscription
               SET status = 'EXPIRED',
                   updated_at = now()
             WHERE id = #{id}
               AND tenant_id = #{tenantId}
               AND status = 'ACTIVE'
               AND deleted_at IS NULL
            """)
    int expire(@Param("tenantId") Long tenantId, @Param("id") Long id);
}
