package com.diewei.domain.media.entity;

import com.diewei.domain.system.typehandler.JsonbStringTypeHandler;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 图片分析结果（{@code media_analysis}，V4:313）。
 *
 * <p><b>同媒体同类型只有一行</b>：库上有
 * {@code ux_media_analysis (media_id, analysis_type) WHERE deleted_at IS NULL}。
 * 所以重复 analyze 必须 upsert（D-103），而不是每次新插——
 * 后者会在第二次分析时撞唯一键报 500，而这个错误码在契约里没有。
 *
 * <p><b>{@code analysis_type} 四个库值 vs 契约三个出口值</b>（D-099）：
 * 库有 {@code IMAGE_DESCRIBE / OCR / IMAGE_SAFETY / VIDEO_FRAME}，
 * 契约只有 {@code DESCRIBE / OCR / QA}。{@code DESCRIBE ↔ IMAGE_DESCRIBE}；
 * {@code QA} 库里没有独立类型，落成 {@code IMAGE_DESCRIBE} 并把问题写进
 * {@link #resultJson} 的 {@code question} 字段——因为 QA 与描述走的是同一次
 * 视觉模型调用，只在 prompt 上不同。
 */
@Getter
@Setter
@TableName(value = "media_analysis", autoResultMap = true)
public class MediaAnalysis {

    /** 图片描述。 */
    public static final String TYPE_DESCRIBE = "IMAGE_DESCRIBE";
    /** OCR 文字识别。 */
    public static final String TYPE_OCR = "OCR";
    /** 内容安全（本批不产出）。 */
    public static final String TYPE_SAFETY = "IMAGE_SAFETY";
    /** 视频抽帧（本批不产出）。 */
    public static final String TYPE_VIDEO_FRAME = "VIDEO_FRAME";

    /** 进行中。 */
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

    private String analysisType;

    private Long modelId;

    private String resultText;

    /** jsonb 列：必须挂 typeHandler 且 {@code autoResultMap = true}。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String resultJson;

    private String status;

    private String errorMessage;

    private Integer latencyMs;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /**
     * 缺省的空 json 对象。
     *
     * <p>不复用 application 层的 {@code JsonSupport}：domain 不能依赖 application
     * （模块依赖方向 common ← domain ← security ← application），这里只需要一个
     * 空值判断，不值得为它把 {@code JsonSupport} 下沉到 common。
     */
    public String jsonOrDefault() {
        return resultJson == null || resultJson.isBlank() ? "{}" : resultJson;
    }
}
