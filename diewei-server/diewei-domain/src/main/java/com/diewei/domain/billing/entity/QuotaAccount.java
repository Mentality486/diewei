package com.diewei.domain.billing.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 额度账户（{@code quota_account}，V4__model_media_channel_billing.sql:627）。
 *
 * <p>不变式：{@code available_amount = total_granted - used_amount - reserved_amount}，
 * 由应用层在事务内维护（表注释原文）。三级冗余是为了让「预扣」不必扫描流水表。
 *
 * <p>{@code version_no} 加 {@link Version}：并发发送消息时两人抢同一份额度，
 * 靠乐观锁让后者失败重试，而不是把 {@code available_amount} 减成负数
 * （库里还有 {@code ck_quota_nonneg} 兜底，但那是最后一道，不是第一道）。
 */
@Getter
@Setter
@TableName("quota_account")
public class QuotaAccount {

    @TableId
    private Long id;

    private Long tenantId;

    private Long userId;

    /** TOKEN / STORAGE / CALL。 */
    private String quotaType;

    private Long totalGranted;

    private Long usedAmount;

    /** 预扣中金额；结算或释放后归还（FR-BILL-02）。 */
    private Long reservedAmount;

    private Long availableAmount;

    private Instant periodStart;

    private Instant periodEnd;

    private Long storageUsedBytes;

    private Long storageQuotaBytes;

    /** ACTIVE / EXHAUSTED / SUSPENDED。 */
    private String status;

    @Version
    private Long versionNo;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 剩余可用是否够本次预扣。 */
    public boolean canReserve(long amount) {
        return amount >= 0 && availableAmount != null && availableAmount >= amount;
    }
}
