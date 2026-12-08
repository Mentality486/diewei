package com.diewei.domain.billing.model;

import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 后台额度账户列表的投影行。
 *
 * <p><b>为什么不直接返 {@code QuotaAccount} 实体</b>：实体是「账户」本身，
 * 而后台列表要按 {@code userId}、{@code tenantId} 过滤并展示——这两个字段
 * 实体里有，但契约 {@code QuotaAccountDto} 故意不返回它们（后台按用户查看时
 * 用户身份来自路径参数，重复回传只会让前端误以为可以拿来判断）。
 * 用独立的行类把「列表要什么」与「实体是什么」分开，也让将来加字段时
 * 不会意外改变实体对外形状。
 *
 * <p>{@code anomaly} 相关字段留在这里而不是另建类：异常列表与账户列表
 * 是同一张表的两种视图，共用一个行类可以让「点进异常行后跳转到账户」
 * 不必再类型转换。
 */
@Getter
@Setter
public class QuotaAccountAdminRow {

    private Long accountId;

    private Long tenantId;

    private Long userId;

    private String quotaType;

    private Long totalGranted;

    private Long usedAmount;

    private Long reservedAmount;

    private Long availableAmount;

    private Instant periodStart;

    private Instant periodEnd;

    private Long storageUsedBytes;

    private Long storageQuotaBytes;

    private String status;

    private Instant updatedAt;
}
