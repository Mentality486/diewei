package com.diewei.domain.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.billing.entity.PaymentOrder;
import com.diewei.domain.billing.model.PaymentOrderAdminRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 支付订单 Mapper。
 *
 * <p>只在 {@code diewei-domain} 里出现（ARCHITECTURE AR-04）。
 *
 * <p>所有状态迁移都用带 {@code WHERE status='CREATED'} 的条件更新，靠受影响行数
 * 判定是否本次调用真正完成了迁移——这是重复回调幂等的唯一依据。绝不先 SELECT
 * 判断再无条件 UPDATE（并发两个回调会同时通过判断）。
 */
@Mapper
public interface PaymentOrderMapper extends BaseMapper<PaymentOrder> {

    @Select("""
            SELECT * FROM payment_order
             WHERE order_no = #{orderNo}
             LIMIT 1
            """)
    PaymentOrder findByOrderNo(@Param("orderNo") String orderNo);

    @Select("""
            SELECT * FROM payment_order
             WHERE order_no = #{orderNo}
               AND tenant_id = #{tenantId}
               AND user_id = #{userId}
             LIMIT 1
            """)
    PaymentOrder findMine(@Param("tenantId") Long tenantId,
                          @Param("userId") Long userId,
                          @Param("orderNo") String orderNo);

    @Select("""
            SELECT * FROM payment_order
             WHERE tenant_id = #{tenantId}
               AND user_id = #{userId}
               AND idempotency_key = #{idempotencyKey}
             LIMIT 1
            """)
    PaymentOrder findByIdem(@Param("tenantId") Long tenantId,
                            @Param("userId") Long userId,
                            @Param("idempotencyKey") String idempotencyKey);

    /**
     * 标记已支付。<b>只有 {@code status='CREATED'} 能被改</b>，返回 0 表示已被处理或已关闭。
     *
     * <p>{@code raw_notify} 以字符串传入并显式 {@code ::jsonb} 转型——调用方保证是合法 JSON。
     */
    @Update("""
            UPDATE payment_order
               SET status = 'PAID',
                   external_trade_no = #{externalTradeNo},
                   paid_at = #{now},
                   notified_at = #{now},
                   raw_notify = #{rawNotify}::jsonb,
                   updated_at = now()
             WHERE order_no = #{orderNo}
               AND status = 'CREATED'
            """)
    int markPaid(@Param("orderNo") String orderNo,
                 @Param("externalTradeNo") String externalTradeNo,
                 @Param("rawNotify") String rawNotify,
                 @Param("now") Instant now);

    /** 关闭/失败：同样只允许自 CREATED 迁移。 */
    @Update("""
            UPDATE payment_order
               SET status = #{status},
                   fail_reason = #{failReason},
                   updated_at = now()
             WHERE order_no = #{orderNo}
               AND status = 'CREATED'
            """)
    int close(@Param("orderNo") String orderNo,
              @Param("status") String status,
              @Param("failReason") String failReason);

    /** 回填下单响应（pay_payload / channel_response），仅对未支付订单有效。 */
    @Update("""
            UPDATE payment_order
               SET pay_payload = #{payPayload},
                   channel_response = #{channelResponse},
                   updated_at = now()
             WHERE order_no = #{orderNo}
               AND status = 'CREATED'
            """)
    int updatePayload(@Param("orderNo") String orderNo,
                      @Param("payPayload") String payPayload,
                      @Param("channelResponse") String channelResponse);

    /** 用户自己的订单分页。 */
    @Select("""
            SELECT * FROM payment_order
             WHERE tenant_id = #{tenantId}
               AND user_id = #{userId}
             ORDER BY created_at DESC, id DESC
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<PaymentOrder> listMine(@Param("tenantId") Long tenantId,
                                @Param("userId") Long userId,
                                @Param("limit") int limit,
                                @Param("offset") int offset);

    @Select("""
            SELECT COUNT(*) FROM payment_order
             WHERE tenant_id = #{tenantId}
               AND user_id = #{userId}
            """)
    long countMine(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    // ------------------------------------------------------------------
    // 后台列表。ADMIN_COLUMNS 末尾的空格是必需的：它被直接拼在 SELECT 与
    // FROM 之间，文本块会剥离行尾空格，少一个就成了 "o.paid_at AS paid_atFROM"。
    // ------------------------------------------------------------------

    String ADMIN_COLUMNS = "o.id AS id, "
            + "o.order_no AS order_no, "
            + "o.channel AS channel, "
            + "o.status AS status, "
            + "o.amount_cents AS amount_cents, "
            + "o.currency AS currency, "
            + "o.plan_code AS plan_code, "
            + "o.billing_cycle AS billing_cycle, "
            + "o.user_id AS user_id, "
            + "u.username AS username, "
            + "o.external_trade_no AS external_trade_no, "
            + "o.fail_reason AS fail_reason, "
            + "o.created_at AS created_at, "
            + "o.paid_at AS paid_at, "
            + "COUNT(*) OVER() AS total ";

    String ADMIN_SQL = "<script>"
            + "SELECT " + ADMIN_COLUMNS
            + "FROM payment_order o "
            + "LEFT JOIN app_user u ON u.id = o.user_id "
            + "WHERE 1 = 1 "
            + "<if test=\"channel != null and channel != ''\"> AND o.channel = #{channel} </if>"
            + "<if test=\"status != null and status != ''\"> AND o.status = #{status} </if>"
            + "<if test=\"orderNo != null and orderNo != ''\"> AND o.order_no = #{orderNo} </if>"
            + "ORDER BY o.created_at DESC, o.id DESC "
            + "LIMIT #{limit} OFFSET #{offset}"
            + "</script>";

    @Select(ADMIN_SQL)
    List<PaymentOrderAdminRow> adminList(@Param("channel") String channel,
                                         @Param("status") String status,
                                         @Param("orderNo") String orderNo,
                                         @Param("limit") int limit,
                                         @Param("offset") int offset);
}
