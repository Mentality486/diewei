package com.diewei.domain.billing.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 积分规则（{@code credit_rule}，V4__model_media_channel_billing.sql:596）。
 *
 * <p><b>注册赠送额度必须读本表，不能在代码里写 500。</b>
 * 种子数据 {@code cr:signup} 的 {@code amount} 目前是「待确认」值
 * （{@code V6__initial_data.sql:281} 的 remark 写着 PENDING_CONFIRM），
 * 产品一旦调整赠送量，改的应该是数据而不是重新发版；
 * 而且 V1 里积分与 Token 同单位（表注释原文），硬编码会把两套口径焊死在一起。
 */
@Getter
@Setter
@TableName("credit_rule")
public class CreditRule {

    /** 注册赠送事件。 */
    public static final String EVENT_SIGNUP = "SIGNUP";

    public static final String STATUS_ACTIVE = "ACTIVE";

    public static final String PERIOD_LIFETIME = "LIFETIME";

    @TableId
    private Long id;

    private String code;

    private String name;

    private String triggerEvent;

    /** 每次触发发放的 Token 数。 */
    private Long amount;

    /** 周期内上限；{@code null} 表示不限。 */
    private Long maxPerPeriod;

    private String period;

    private String status;

    private Instant effectiveFrom;

    private Instant effectiveTo;

    private String remark;

    /** 库上有 DEFAULT + 触发器维护，应用层不写。 */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 当前是否生效（启用状态 + 在 {effective_from, effective_to} 区间内）。 */
    public boolean isEffective(Instant now) {
        if (!STATUS_ACTIVE.equals(status)) {
            return false;
        }
        if (effectiveFrom != null && effectiveFrom.isAfter(now)) {
            return false;
        }
        return effectiveTo == null || effectiveTo.isAfter(now);
    }

    /** 发放量；{@code null} 视为 0，调用方不必判空。 */
    public long amountAsLong() {
        return amount == null ? 0L : amount;
    }
}
