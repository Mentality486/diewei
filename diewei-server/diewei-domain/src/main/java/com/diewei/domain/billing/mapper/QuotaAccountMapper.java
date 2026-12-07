package com.diewei.domain.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.billing.entity.QuotaAccount;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 额度账户 Mapper。
 *
 * <p><b>{@code available_amount} 不要在这里算</b>：库上有触发器
 * {@code trg_quota_account_guard}，每次 INSERT/UPDATE 都会把它重算为
 * {@code total_granted - used_amount - reserved_amount}。应用层再算一遍是多余的，
 * 而且两处口径一旦不同（比如应用层漏掉 reserved）就会互相覆盖。
 * 所以本类只改三个源头列，结果列交给触发器。
 *
 * <p>{@code version_no} 用「读-改-写 + WHERE version_no = ?」显式实现乐观锁，
 * 而不是靠 MyBatis-Plus 的 {@code @Version} 插件：插件只在{@code updateById} 路径生效，
 * 而本类的关键路径是自定义 {@code @Update}。
 */
@Mapper
public interface QuotaAccountMapper extends BaseMapper<QuotaAccount> {

    /** 按用户与类型查账户。 */
    @Select("""
            SELECT * FROM quota_account
             WHERE tenant_id = #{tenantId}
               AND user_id = #{userId}
               AND quota_type = #{quotaType}
               AND deleted_at IS NULL
            """)
    QuotaAccount findOne(@Param("tenantId") Long tenantId,
                         @Param("userId") Long userId,
                         @Param("quotaType") String quotaType);

    /**
     * 锁住某用户的额度账户行，直到当前事务结束。
     *
     * <p><b>为什么需要它</b>：{@code settle} 与 {@code release} 用的是
     * 「读流水判断是否已终结 → 改账户 → 写流水」这三步，而它们分处不同事务、
     * 不同线程（SSE 线程收尾 vs 用户点取消的 HTTP 线程）。{@code version_no}
     * 乐观锁只能保证「单次 UPDATE 不丢」，管不住「两边各自读到『还没终结』，
     * 然后一个 settle 一个 release 都成功」——那会让 {@code reserved_amount}
     * 被多减一次，减掉的是<b>别的并发轮次</b>的预扣（实测 2048 就这么丢的）。
     *
     * <p>所以判断与执行必须在同一把行锁下串行化。粒度是单个账户，
     * 也就是「同一用户的两次对话不并发结算」，这个代价可以接受：
     * 结算只是一条 UPDATE 的时长，不是上游调用的时长。
     *
     * <p>只 SELECT 主键列：{@code FOR UPDATE} 锁的是整行，没必要把 JSON 宽列捞回来。
     */
    @Select("""
            SELECT id FROM quota_account
             WHERE tenant_id = #{tenantId}
               AND user_id = #{userId}
               AND quota_type = #{quotaType}
               AND deleted_at IS NULL
             FOR UPDATE
            """)
    Long lockAccount(@Param("tenantId") Long tenantId,
                     @Param("userId") Long userId,
                     @Param("quotaType") String quotaType);

    /** 某用户全部额度账户（GET /me 的额度摘要用）。 */
    @Select("""
            SELECT * FROM quota_account
             WHERE tenant_id = #{tenantId}
               AND user_id = #{userId}
               AND deleted_at IS NULL
            """)
    List<QuotaAccount> listOfUser(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /**
     * 发放额度（注册赠送 / 后台调整）。
     *
     * <p>只加 {@code total_granted}，{@code available_amount} 由触发器重算。
     * 用 {@code version_no = version_no + 1} 同时兼任乐观锁的版本推进。
     *
     * @return 受影响行数；0 表示版本已变，调用方须重读重试
     */
    @Update("""
            UPDATE quota_account
               SET total_granted = total_granted + #{amount},
                   version_no    = version_no + 1,
                   status        = CASE WHEN status = 'EXHAUSTED' THEN 'ACTIVE' ELSE status END,
                   updated_at    = #{now}
             WHERE id = #{id}
               AND version_no = #{expectedVersion}
               AND deleted_at IS NULL
            """)
    int grant(@Param("id") Long id,
              @Param("amount") long amount,
              @Param("expectedVersion") long expectedVersion,
              @Param("now") Instant now);

    /**
     * 预扣：把金额从 available 挪到 reserved。
     *
     * <p>幂等性由调用方的 {@code quota_transaction} 唯一键保证；
     * 这里用 {@code available_amount >= amount} 作为 WHERE 条件，
     * 让「余额不足」表现为 0 行受影响而不是把余额减成负数（{@code ck_quota_nonneg} 会直接抛）。
     *
     * @return 受影响行数；0 表示余额不足或版本冲突
     */
    @Update("""
            UPDATE quota_account
               SET reserved_amount = reserved_amount + #{amount},
                   version_no      = version_no + 1,
                   updated_at      = #{now}
             WHERE id = #{id}
               AND version_no = #{expectedVersion}
               AND total_granted - used_amount - reserved_amount >= #{amount}
               AND deleted_at IS NULL
            """)
    int reserve(@Param("id") Long id,
                @Param("amount") long amount,
                @Param("expectedVersion") long expectedVersion,
                @Param("now") Instant now);

    /**
     * 结算：把预扣转成实际消耗（{@code used_amount} 增加、{@code reserved_amount} 归还）。
     *
     * <p>{@code actualAmount} 可以小于预扣额（实际用量少于预估），差额自动退回
     * {@code available_amount}——这正是 {@link #release} 不需要被单独调用的原因。
     *
     * @param reservedAmount 当初预扣了多少
     * @param actualAmount   实际消耗多少
     */
    @Update("""
            UPDATE quota_account
               SET used_amount     = used_amount + #{actualAmount},
                   reserved_amount = GREATEST(reserved_amount - #{reservedAmount}, 0),
                   version_no      = version_no + 1,
                   status          = CASE
                                       WHEN total_granted - (used_amount + #{actualAmount})
                                            - GREATEST(reserved_amount - #{reservedAmount}, 0) <= 0
                                       THEN 'EXHAUSTED' ELSE status END,
                   updated_at      = #{now}
             WHERE id = #{id}
               AND version_no = #{expectedVersion}
               AND deleted_at IS NULL
            """)
    int settle(@Param("id") Long id,
               @Param("reservedAmount") long reservedAmount,
               @Param("actualAmount") long actualAmount,
               @Param("expectedVersion") long expectedVersion,
               @Param("now") Instant now);

    /** 释放预扣（调用失败、模型报错时用）。 */
    @Update("""
            UPDATE quota_account
               SET reserved_amount = GREATEST(reserved_amount - #{amount}, 0),
                   version_no      = version_no + 1,
                   updated_at      = #{now}
             WHERE id = #{id}
               AND version_no = #{expectedVersion}
               AND deleted_at IS NULL
            """)
    int release(@Param("id") Long id,
                @Param("amount") long amount,
                @Param("expectedVersion") long expectedVersion,
                @Param("now") Instant now);
}
