package com.diewei.domain.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.billing.entity.QuotaTransaction;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Optional;

/**
 * 额度流水 Mapper（只插入）。
 *
 * <p><b>不提供 update / delete</b>：表上有 {@code trg_quota_transaction_append_only}
 * 触发器，任何 UPDATE/DELETE 都会被数据库拒绝。冲正只能追加反向流水。
 *
 * <p>也<b>不继承 {@code BaseMapper.deleteById}</b> 之外的危险方法——继承 BaseMapper 是为了
 * {@code insert} 的便利，其余方法在代码评审时不应出现。
 */
@Mapper
public interface QuotaTransactionMapper extends BaseMapper<QuotaTransaction> {

    /**
     * 按幂等键查是否已发生过同一业务动作。
     *
     * <p>这是「同一笔业务只扣一次」的第一道闸（第二道是唯一索引
     * {@code (tenant_id, idempotency_key)}，第三道是触发器保证的余额一致性）。
     */
    @Select("""
            SELECT * FROM quota_transaction
             WHERE tenant_id = #{tenantId}
               AND idempotency_key = #{idempotencyKey}
             LIMIT 1
            """)
    Optional<QuotaTransaction> findByIdempotencyKey(@Param("tenantId") Long tenantId,
                                                    @Param("idempotencyKey") String idempotencyKey);

    /**
     * 查某笔预扣是否已经有终态流水（{@code :settle} 或 {@code :release}）。
     *
     * <p><b>为什么要有这个方法</b>：一笔预扣在业务上有三个可能的终结者——
     * 流式收尾（settle）、失败回滚（release）、以及取消（也是 release）。
     * 它们分处不同的事务与线程，彼此不知道对方是否已经跑过。
     * 没有这道闸时，「取消先退、流再结算」会把 {@code reserved_amount} 多减一次，
     * 减掉的是<b>别的并发轮次的预扣</b>（实测：取消时 reserved 6144 → 4096 → 2048，
     * 用户凭空多出 2048 可用额度）。
     *
     * <p>两条 key 一次查完而不是查两次：本查询走
     * {@code ux_quota_tx_idem (tenant_id, idempotency_key)}，一次 IN 扫描比两次往返便宜，
     * 且两次查询之间不会出现「刚查到 settle 没有、release 被插入」的时间窗。
     */
    @Select("""
            SELECT * FROM quota_transaction
             WHERE tenant_id = #{tenantId}
               AND idempotency_key IN (#{settleKey}, #{releaseKey})
             LIMIT 1
            """)
    Optional<QuotaTransaction> findTerminal(@Param("tenantId") Long tenantId,
                                            @Param("settleKey") String settleKey,
                                            @Param("releaseKey") String releaseKey);

    /** 某账户最近一笔流水的余额，用于对账（不参与正常业务）。 */
    @Select("""
            SELECT balance_after FROM quota_transaction
             WHERE tenant_id = #{tenantId}
               AND account_id = #{accountId}
             ORDER BY id DESC
             LIMIT 1
            """)
    Optional<Long> latestBalanceAfter(@Param("tenantId") Long tenantId,
                                      @Param("accountId") Long accountId);

    /**
     * 用户自己的额度流水，游标 {@code (created_at DESC, id DESC)}。
     *
     * <p><b>为什么游标是两列而不是单列 id</b>：{@code id} 是全局序列，跨租户单调但不保证
     * 与 {@code created_at} 同序（并发插入时先拿到 id 的事务可能后提交）。
     * 只按 id 翻页会在高并发下漏掉「id 更小但更晚提交」的行。用 {@code (created_at,id)}
     * 复合游标与 {@code ix_quota_tx_user (tenant_id, user_id, created_at DESC)} 的排序同构。
     *
     * <p><b>必须带 {@code created_at} 范围下限</b>：这张表按 {@code tenant_id} HASH 分区，
     * 单个租户只落一个分区，所以这里不带时间范围也不会扫全表；但索引是
     * {@code (tenant_id,user_id,created_at DESC)}，不带时间条件仍能走索引前缀。
     * 之所以还要 {@code quotaType} 可选过滤，是因为筛选「只看存储额度」是用户真实诉求。
     *
     * <p><b>不返回 {@code operator_id} 与备注原文</b>：契约明确「不返回管理员备注原文」。
     * 这里仍然 SELECT 整行，脱敏在 application 层做——SQL 里做字符串替换没法写测试，
     * 而「哪些字段算敏感」是会变的业务规则。
     */
    @Select("""
            <script>
            SELECT * FROM quota_transaction
             WHERE tenant_id = #{tenantId} AND user_id = #{userId}
            <if test="quotaType != null"> AND quota_type = #{quotaType} </if>
            <if test="cursorCreatedAt != null and cursorId != null">
               AND (created_at, id) &lt; (#{cursorCreatedAt}, #{cursorId})
            </if>
             ORDER BY created_at DESC, id DESC
             LIMIT #{limit}
            </script>
            """)
    List<QuotaTransaction> pageOfUser(@Param("tenantId") Long tenantId,
                                      @Param("userId") Long userId,
                                      @Param("quotaType") String quotaType,
                                      @Param("cursorCreatedAt") java.time.Instant cursorCreatedAt,
                                      @Param("cursorId") Long cursorId,
                                      @Param("limit") int limit);
}
