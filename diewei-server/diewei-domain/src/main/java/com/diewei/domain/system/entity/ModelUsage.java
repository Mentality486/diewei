package com.diewei.domain.system.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 模型调用用量（{@code model_usage}，V4__model_media_channel_billing.sql:191）。
 *
 * <p><b>主键是 {@code (id, created_at)}</b>（按 created_at 月分区），实体只标 {@code id}。
 * 写入用 {@code insert}（不带条件），读取一律由后台报表按时间范围扫分区。
 *
 * <p><b>{@code credentialMode} 是本表的记账主体</b>（D-091）：{@code PLATFORM} 表示这一次
 * 上游调用花的是平台的钥匙（成本记平台），{@code BYOK} 表示花的是用户自己的钥匙
 * （成本记用户）。所以它绝不能被写成默认值了事——写错一格，成本账就错一格。
 *
 * <p>{@code amount} 是按 {@code model_definition} 单价折算的金额，本批<b>只记不扣</b>：
 * 额度扣减走 {@code quota_account}（token 计量），金额只用于对账与报表。
 */
@Getter
@Setter
@TableName("model_usage")
public class ModelUsage {

    /** 上游成功。 */
    public static final String STATUS_SUCCESS = "SUCCESS";
    /** 上游失败（仍在 response 里记为一次调用）。 */
    public static final String STATUS_FAILED = "FAILED";
    /** 用户取消。 */
    public static final String STATUS_CANCELLED = "CANCELLED";

    /** 平台钥匙付费。 */
    public static final String CREDENTIAL_PLATFORM = "PLATFORM";
    /** 用户自带钥匙付费。 */
    public static final String CREDENTIAL_BYOK = "BYOK";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private Long userId;

    private Long agentId;

    private Long conversationId;

    private Long messageId;

    private Long modelId;

    /** 用途，取值同 {@code ModelPurpose}（CHAT/EMBEDDING/SUMMARY/MEMORY_EXTRACT/ASR/TTS）。 */
    private String purpose;

    private String credentialMode;

    private Integer promptTokens;

    private Integer completionTokens;

    private Integer totalTokens;

    private Boolean usageEstimated;

    private Integer latencyMs;

    private String status;

    private String errorCode;

    private String requestId;

    private BigDecimal amount;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    /**
     * 软删时间。
     *
     * <p>本实体<b>不标</b> {@code @TableLogic}：分区表上的逻辑删会把
     * {@code deleted_at IS NULL} 加到每一条报表查询里，而这张表只追加不删。
     * 场里保留字段是为了让人知道「有这一列」。
     */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant deletedAt;
}
