package com.diewei.domain.media.entity;

import com.diewei.domain.system.typehandler.JsonbStringTypeHandler;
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
 * 音频转写结果（{@code audio_transcript}，V4:343）。
 *
 * <p><b>一个媒体只有一条转写</b>：{@code ux_audio_transcript_media (media_id) WHERE deleted_at IS NULL}。
 * 重新转写是 upsert 覆盖，不是新增——用户重复点「转写」不应该得到两份互相矛盾的文本。
 *
 * <p>{@code segments} 是 jsonb 数组（每段带起止毫秒与文本），用于前端做
 * 「点文字跳播放位置」。它是需要经 {@code ::text} 才能在手写 SQL 里读出来的列。
 */
@Getter
@Setter
@TableName(value = "audio_transcript", autoResultMap = true)
public class AudioTranscript {

    /** 排队中。 */
    public static final String STATUS_PENDING = "PENDING";
    /** 进行中。 */
    public static final String STATUS_RUNNING = "RUNNING";
    /** 成功（契约出口写 {@code SUCCESS}）。 */
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";
    /** 失败。 */
    public static final String STATUS_FAILED = "FAILED";

    @TableId
    private Long id;

    private Long tenantId;

    private Long mediaId;

    private Long modelId;

    private String language;

    /** 全文。列名是 {@code transcript}，不是 {@code text}（避开 AR-07 的保留字面量）。 */
    private String transcript;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String segments;

    private Integer durationMs;

    private BigDecimal confidence;

    private String status;

    private String errorMessage;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
