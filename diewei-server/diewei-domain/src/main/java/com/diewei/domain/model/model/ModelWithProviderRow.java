package com.diewei.domain.model.model;

import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/**
 * 「模型定义 + 供应商 code」的联表查询行（后台模型列表的投影）。
 *
 * <p><b>为什么要有这个行类而不是直接返回 {@code ModelDefinition}</b>：
 * 契约 {@code AdminModelDto.providerCode} 要供应商的 code，而
 * {@code model_definition} 只存 {@code provider_id}。后台列表一屏几十个模型，
 * 用「先查模型再批量反查供应商」也能拼出来，但那是两次往返 + 应用层 join；
 * 一条 {@code LEFT JOIN} 就够，代价是投影多一个字段。
 *
 * <p>用 {@code LEFT JOIN} 而不是 {@code JOIN}：{@code model_definition.provider_id}
 * 是指向 {@code model_provider} 的外键，理论上不会悬空；但供应商被软删后
 * 内连接会让它名下的模型整批从后台列表消失——运营看到的现象是
 * 「停用一个供应商，它的模型连带不见了，连恢复都点不到」。取不到时
 * {@code providerCode} 为 null，视图层兜一个空串。
 *
 * <p>{@code isPlatform} / {@code isDefault} 用 {@code Boolean} 而不是 {@code boolean}：
 * 库上这两列 {@code NOT NULL DEFAULT}，但 {@code LEFT JOIN} 场景下如果哪天
 * 真的取不到行，{@code boolean} 会被默认成 {@code false} 冒充「不是平台模型」，
 * 而 {@code Boolean} 的 null 至少能在视图里被识别出来。
 */
@Getter
@Setter
public class ModelWithProviderRow {

    private Long id;

    /** 供应商 code（{@code model_provider.code}）。 */
    private String providerCode;

    /** 平台内模型标识。 */
    private String code;

    private String displayName;

    private String upstreamName;

    private String modelType;

    private Integer contextWindow;

    private Integer maxOutputTokens;

    private BigDecimal inputPricePer1k;

    private BigDecimal outputPricePer1k;

    private String currency;

    private Boolean isPlatform;

    private Boolean isDefault;

    private String status;

    private Integer sortOrder;
}
