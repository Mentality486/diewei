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
 * 音频处理任务（{@code audio_processing_job}，V4:371）。
 *
 * <p><b>为什么不直接用 {@code async_job}</b>：{@code async_job} 是通用队列记录，
 * 它的 {@code ck_async_job_type} 只有十个值且已被用满；而音频处理要区分
 * {@code ASR / CONVERT / TRIM} 三种，且要记录 {@code provider}（哪家 ASR）。
 * 两者是「调度记录」与「业务记录」的关系：{@code async_job} 管重试与死信，
 * 本表管业务语义与进度。契约 {@code TranscribeResponse} 同时给
 * {@code jobId}（async_job.id）与 {@code audioJobId}（本表 id），正是这个分工的体现。
 */
@Getter
@Setter
@TableName("audio_processing_job")
public class AudioProcessingJob {

    /** 语音识别。 */
    public static final String TYPE_ASR = "ASR";
    /** 格式转换。 */
    public static final String TYPE_CONVERT = "CONVERT";
    /** 裁剪。 */
    public static final String TYPE_TRIM = "TRIM";

    /** 排队中。 */
    public static final String STATUS_PENDING = "PENDING";
    /** 进行中。 */
    public static final String STATUS_RUNNING = "RUNNING";
    /** 成功。 */
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";
    /** 失败。 */
    public static final String STATUS_FAILED = "FAILED";
    /** 取消。 */
    public static final String STATUS_CANCELLED = "CANCELLED";

    @TableId
    private Long id;

    private Long tenantId;

    private Long mediaId;

    private String jobType;

    private String status;

    /** 实际使用的 ASR 供应商（本环境恒 null，因为 1806 未配置）。 */
    private String provider;

    private Integer attempts;

    private Instant startedAt;

    private Instant finishedAt;

    private String errorMessage;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否已终结。 */
    public boolean isSettled() {
        return STATUS_SUCCEEDED.equals(status) || STATUS_FAILED.equals(status)
                || STATUS_CANCELLED.equals(status);
    }
}
