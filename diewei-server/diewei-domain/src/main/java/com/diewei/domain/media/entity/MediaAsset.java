package com.diewei.domain.media.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 媒体资产（{@code media_asset}，V4__model_media_channel_billing.sql:272）。
 *
 * <p><b>只存 {@code bucket + object_key}，不存 URL</b>：预签名 URL 有过期时间，
 * 存下来必然变成一堆失效链接；而对象存储的对外地址可能换域名（换 CDN、换区域），
 * 存 URL 等于把部署细节写进数据。每次返回给前端时现签一个。
 *
 * <p><b>上传流程三步</b>（对应契约 §15）：{@code presign} 建一行 {@code UPLOADING}
 * 并返回预签名 PUT → 客户端直传对象存储（不经过后端）→ {@code complete} 回源
 * HEAD 校验大小与存在性，置 {@code READY}、算 {@code expires_at}。
 * 中间态 {@code PENDING} 留给「预签名已发但客户端还没开始传」的清理扫描。
 *
 * <p><b>{@code ref_count} 只由消息携带媒体时递增</b>（D-103）：它决定删除时
 * 是「真删」还是「拒 1809」。若不这样约定，用户上传一张图直接删，
 * 而它其实还挂在三天前的一条消息上，消息就会变成一张裂图。
 */
@Getter
@Setter
@TableName("media_asset")
public class MediaAsset {

    /** 图片。 */
    public static final String TYPE_IMAGE = "IMAGE";
    /** 音频。 */
    public static final String TYPE_AUDIO = "AUDIO";
    /** 视频（本批不产出，仅库上允许）。 */
    public static final String TYPE_VIDEO = "VIDEO";
    /** 其他文件。 */
    public static final String TYPE_FILE = "FILE";

    /** 预签名已签发，等待客户端上传。 */
    public static final String STATUS_PENDING = "PENDING";
    /** 客户端已开始上传（预留）。 */
    public static final String STATUS_UPLOADING = "UPLOADING";
    /** 可用。 */
    public static final String STATUS_READY = "READY";
    /** 上传失败或校验不通过。 */
    public static final String STATUS_FAILED = "FAILED";
    /** 已删除。 */
    public static final String STATUS_DELETED = "DELETED";

    /** 用户上传。 */
    public static final String SOURCE_UPLOAD = "UPLOAD";
    /** 系统生成（如 TTS 产物）。 */
    public static final String SOURCE_GENERATED = "GENERATED";

    @TableId
    private Long id;

    private Long tenantId;

    private Long userId;

    private String mediaType;

    private String bucket;

    private String objectKey;

    private String fileName;

    private String mimeType;

    private Long fileSize;

    private String checksum;

    private Integer width;

    private Integer height;

    private Integer durationMs;

    private String source;

    private String status;

    private Integer refCount;

    private Instant expiresAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否可读（READY 且未过期）。 */
    public boolean isUsable() {
        return STATUS_READY.equals(status)
                && deletedAt == null
                && (expiresAt == null || expiresAt.isAfter(Instant.now()));
    }

    /** 是否已被引用（决定删除时能否真删）。 */
    public boolean isReferenced() {
        return refCount != null && refCount > 0;
    }
}
