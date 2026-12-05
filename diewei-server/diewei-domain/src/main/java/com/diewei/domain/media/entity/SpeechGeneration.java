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
 * 语音合成生成记录（{@code speech_generation}，V4:398）。
 *
 * <p><b>{@code text_content} 是 NOT NULL 且与消息解耦</b>：即使消息被删，
 * 这条记录仍保留合成时送进 TTS 的原文，用于审计「这台机器把什么念出来了」。
 * 这也是为什么 {@code message_id} 可空、且没有外键。
 *
 * <p><b>四个库状态 vs 契约四个出口值</b>（D-099）：库是
 * {@code PENDING / GENERATING / READY / FAILED}，契约是
 * {@code QUEUED / PROCESSING / READY / FAILED}。前两个值换名，后两个一致。
 */
@Getter
@Setter
@TableName("speech_generation")
public class SpeechGeneration {

    /** 排队中（契约出口 {@code QUEUED}）。 */
    public static final String STATUS_PENDING = "PENDING";
    /** 生成中（契约出口 {@code PROCESSING}）。 */
    public static final String STATUS_GENERATING = "GENERATING";
    /** 就绪。 */
    public static final String STATUS_READY = "READY";
    /** 失败。 */
    public static final String STATUS_FAILED = "FAILED";

    @TableId
    private Long id;

    private Long tenantId;

    private Long userId;

    private Long messageId;

    private Long modelId;

    private String voiceCode;

    /** 送进 TTS 的原文（保留以满足审计）。 */
    private String textContent;

    /** 合成产物在 {@code media_asset} 里的 id。 */
    private Long outputMediaId;

    private String status;

    private String errorMessage;

    private Integer latencyMs;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否已有可用产物（重复请求直接返回）。 */
    public boolean isReady() {
        return STATUS_READY.equals(status) && outputMediaId != null;
    }
}
