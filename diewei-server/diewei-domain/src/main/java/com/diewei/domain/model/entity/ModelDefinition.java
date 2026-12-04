package com.diewei.domain.model.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 模型定义（{@code model_definition}，V4__model_media_channel_billing.sql:63）。
 *
 * <p><b>能力不在这张表</b>，在 {@code model_capability}——表注释原文
 * 「FR-MODEL-02 禁止按名称猜能力」。想判断「这个模型支不支持视觉」必须查能力矩阵，
 * 不能看 {@code code} 里有没有 {@code vision} 字样。
 *
 * <p>{@code is_default} 的语义是「<b>同一 {@code model_type} 内</b>的默认」，
 * 由 {@code ux_model_definition_default ON (model_type) WHERE is_default} 保证。
 * 所以 {@code is_default=true} 不等于「全局只有一个默认」——CHAT 一个、
 * EMBEDDING 一个，正确。
 */
@Getter
@Setter
@TableName("model_definition")
public class ModelDefinition {

    public static final String TYPE_CHAT = "CHAT";

    public static final String TYPE_EMBEDDING = "EMBEDDING";

    public static final String TYPE_ASR = "ASR";

    public static final String TYPE_TTS = "TTS";

    /** 库上 {@code ck_model_type} 允许 VISION；契约 {@code ModelType} 写的是 IMAGE（未消解，见 D-074）。 */
    public static final String TYPE_VISION = "VISION";

    public static final String STATUS_ENABLED = "ENABLED";

    @TableId
    private Long id;

    private Long providerId;

    /** 平台内的模型标识，如 {@code deepseek-chat}。客户端看到的是它。 */
    private String code;

    private String displayName;

    /** 上游真实模型名，可被平台改写而不影响 {@code code}。 */
    private String upstreamName;

    private String modelType;

    private Integer contextWindow;

    private Integer maxOutputTokens;

    private BigDecimal inputPricePer1k;

    private BigDecimal outputPricePer1k;

    private String currency;

    /** TRUE 平台内置（走平台 Key 扣额度）；FALSE 仅用户 BYOK 可用。 */
    private Boolean isPlatform;

    private Boolean isDefault;

    private String status;

    private Integer sortOrder;

    private String remark;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否可用于平台计费调用。 */
    public boolean isUsable() {
        return STATUS_ENABLED.equals(status) && Boolean.TRUE.equals(isPlatform);
    }
}
