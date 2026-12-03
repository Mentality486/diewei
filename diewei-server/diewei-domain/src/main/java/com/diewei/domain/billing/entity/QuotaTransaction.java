package com.diewei.domain.billing.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 额度流水（{@code quota_transaction}，V4__model_media_channel_billing.sql:662）。
 *
 * <p><b>追加型、不可变</b>：表上挂了 {@code trg_quota_transaction_append_only}，
 * UPDATE/DELETE 会被库直接拒绝。要冲正只能追加一笔反向流水（REFUND/ADJUST）。
 *
 * <p><b>主键是 {@code (id, tenant_id)} 复合键</b>（按 tenant_id HASH 分区 16 片），
 * 故只用 {@code @TableId} 标注 {@code id}，且<b>不要用 {@code updateById}/{@code deleteById}</b>——
 * 它们按单主键拼 WHERE 会扫全部分区。
 *
 * <p>{@code idempotency_key} 上的唯一索引是 {@code (tenant_id, idempotency_key)}，
 * 这是「同一业务动作只扣一次」的最后一道闸。
 */
@Getter
@Setter
@TableName("quota_transaction")
public class QuotaTransaction {

    public static final String TX_GRANT = "GRANT";

    public static final String TX_RESERVE = "RESERVE";

    public static final String TX_SETTLE = "SETTLE";

    public static final String TX_RELEASE = "RELEASE";

    public static final String TX_CONSUME = "CONSUME";

    public static final String TX_REFUND = "REFUND";

    public static final String TX_ADJUST = "ADJUST";

    public static final String TX_EXPIRE = "EXPIRE";

    @TableId
    private Long id;

    private Long tenantId;

    private Long userId;

    private Long accountId;

    /** TOKEN / STORAGE / CALL。 */
    private String quotaType;

    private String txType;

    /** 变动量，正负表示增减。 */
    private Long amount;

    private Long balanceAfter;

    /** 同一业务动作的幂等键，租户内唯一。 */
    private String idempotencyKey;

    private String refType;

    private Long refId;

    private String remark;

    private Long operatorId;

    private Instant createdAt;
}
