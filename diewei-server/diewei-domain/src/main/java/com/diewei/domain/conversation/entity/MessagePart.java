package com.diewei.domain.conversation.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.diewei.domain.system.typehandler.JsonbStringTypeHandler;

import java.time.Instant;

/**
 * 消息分段。
 *
 * <p><b>词表差异（D-086）</b>：库的 {@code ck_message_part_type} 是
 * {@code TEXT/IMAGE/AUDIO/FILE/CODE}，契约的 {@code MessagePartDto.partType} 是
 * {@code TEXT/IMAGE/AUDIO/FILE/CITATION}。两边都只差一个值，且互不覆盖：
 * 库的 {@code CODE} 是「代码块」这种**分段形态**，契约的 {@code CITATION} 是
 * 「引用来源」这种**语义角色**。本批只产出 {@code TEXT}/{@code IMAGE}，
 * 出口按同名透传；将来要写 {@code CITATION} 必须新增迁移放宽 CHECK，
 * 不能靠「先写进去再说」——CHECK 会直接拒。
 */
@TableName(value = "message_part", autoResultMap = true)
public class MessagePart {

    public static final String TYPE_TEXT = "TEXT";
    public static final String TYPE_IMAGE = "IMAGE";
    public static final String TYPE_AUDIO = "AUDIO";
    public static final String TYPE_FILE = "FILE";
    public static final String TYPE_CODE = "CODE";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private Long messageId;

    private Integer partIndex;

    private String partType;

    private String textContent;

    private Long mediaId;

    /** jsonb 列，必须挂 TypeHandler（V2:248 {@code metadata JSONB NOT NULL DEFAULT '{}'}）。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String metadata;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getMessageId() {
        return messageId;
    }

    public void setMessageId(Long messageId) {
        this.messageId = messageId;
    }

    public Integer getPartIndex() {
        return partIndex;
    }

    public void setPartIndex(Integer partIndex) {
        this.partIndex = partIndex;
    }

    public String getPartType() {
        return partType;
    }

    public void setPartType(String partType) {
        this.partType = partType;
    }

    public String getTextContent() {
        return textContent;
    }

    public void setTextContent(String textContent) {
        this.textContent = textContent;
    }

    public Long getMediaId() {
        return mediaId;
    }

    public void setMediaId(Long mediaId) {
        this.mediaId = mediaId;
    }

    public String getMetadata() {
        return metadata;
    }

    public void setMetadata(String metadata) {
        this.metadata = metadata;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(Instant deletedAt) {
        this.deletedAt = deletedAt;
    }
}
