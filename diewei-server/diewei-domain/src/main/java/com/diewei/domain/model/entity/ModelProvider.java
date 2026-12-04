package com.diewei.domain.model.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.diewei.domain.system.typehandler.JsonbStringTypeHandler;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 模型供应商（{@code model_provider}，V4__model_media_channel_billing.sql:27）。
 *
 * <p>{@code GET /api/v1/models} 要返回 {@code providerCode}，而
 * {@code model_definition} 只存 {@code provider_id}，所以需要这张表做一次 join
 * 或一次批量反查。选了批量反查（一次 {@code SELECT ... WHERE id IN (...)}），
 * 因为模型只有几十行，join 会把「平台配置表」与「模型目录」耦合成一条难读的 SQL，
 * 而反查的代价是一次主键索引扫描。
 *
 * <p><b>本表不含任何密钥</b>：平台 Key 在 {@code platform_secret}（第 6 批随网关落地），
 * 用户 Key 在 {@code user_api_key}（加密存储）。这张表只有「怎么连」的元数据。
 */
@Getter
@Setter
@TableName(value = "model_provider", autoResultMap = true)
public class ModelProvider {

    public static final String STATUS_ENABLED = "ENABLED";

    @TableId
    private Long id;

    /** 供应商 code，如 {@code deepseek} / {@code openai} / {@code anthropic}。 */
    private String code;

    private String name;

    /** OPENAI_COMPATIBLE / ANTHROPIC / GEMINI / CUSTOM。 */
    private String protocol;

    private String baseUrl;

    private String apiPath;

    private String authType;

    /** 附加请求头 JSON（部分供应商要 {@code anthropic-version}）。本批只读不写。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String extraHeaders;

    private Integer timeoutMs;

    private Integer maxRetries;

    private Boolean supportsStream;

    private String status;

    private Integer sortOrder;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
