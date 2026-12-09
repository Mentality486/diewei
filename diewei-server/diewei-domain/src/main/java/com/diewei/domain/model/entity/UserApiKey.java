package com.diewei.domain.model.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 用户自带 API Key（{@code user_api_key}，V4__model_media_channel_billing.sql:162）。
 *
 * <p><b>本类只被「校验归属与状态」用</b>，不做增删改，也<b>绝不把
 * {@code encryptedKey} 带出本模块</b>。第 4 批的 BYOK 路径只需要回答两个问题：
 * 「这把 key 是不是这个租户这个用户的」（越权一律 1609）与
 * 「它还能不能用」（{@code ACTIVE} 才可用，{@code INVALID}/{@code DISABLED} 一律 1601）。
 *
 * <p>{@code GET /api/v1/api-keys}、{@code POST}、{@code DELETE}、{@code /test}
 * 四个端点属于第 5 批（需要 {@code AES_MASTER_KEY} 与 {@code platform_secret}），
 * 本类刻意不提供 {@code encryptedKey} 的读取入口之外的任何方法——少一个入口，
 * 就少一次把明文密钥泄进日志的机会。
 */
@Getter
@Setter
@TableName("user_api_key")
public class UserApiKey {

    public static final String STATUS_ACTIVE = "ACTIVE";

    public static final String STATUS_INVALID = "INVALID";

    public static final String STATUS_DISABLED = "DISABLED";

    @TableId
    private Long id;

    private Long tenantId;

    private Long userId;

    /** 平台供应商 id；自定义服务（{@code base_url} 非空）时可为空或指向 {@code custom-byok}。 */
    private Long providerId;

    private String keyAlias;

    /** 自定义服务的 OpenAI 兼容根地址（如 {@code https://api.example.com/v1}）；平台 Key 为 null。 */
    private String baseUrl;

    /** 自定义服务的协议（当前只支持 {@code OPENAI_COMPATIBLE}）；平台 Key 为 null（用供应商的）。 */
    private String protocol;

    /** 密文（含 iv/tag）。<b>本类不导出它</b>，见类注释。 */
    private String encryptedKey;

    private String keyLast4;

    private Integer keyVersion;

    private String status;

    private Instant lastVerifiedAt;

    private String verifyError;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否可用于调用。只有 {@code ACTIVE} 可用：{@code INVALID} 是上游明确拒绝过的。 */
    public boolean isUsable() {
        return STATUS_ACTIVE.equals(status);
    }
}
