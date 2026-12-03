package com.diewei.domain.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.billing.entity.QuotaTransaction;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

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
}
