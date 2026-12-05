package com.diewei.application.media;

import com.diewei.domain.media.entity.AudioTranscript;
import com.diewei.domain.media.entity.MediaAnalysis;
import com.diewei.domain.media.entity.MediaAsset;
import com.diewei.domain.media.entity.MediaCleanupTask;
import com.diewei.domain.media.entity.SpeechGeneration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 媒体域对外视图（契约 {@code MediaDto} / {@code AnalysisDto} / {@code TranscriptDto} /
 * {@code SpeechDto} / {@code CleanupTaskDto} 等）。
 *
 * <p>与 {@link com.diewei.application.knowledge.KnowledgeViews} 同一范式：
 * 同契约族的 record 集中一个文件，每个带 {@code of(...)} 静态工厂。
 *
 * <p><b>为什么每个视图都带 {@code of} 而不是让控制器拼</b>：拼视图是
 * 「契约字段 ↔ 库字段」的唯一翻译点，散到控制器里就会出现三个接口三种
 * {@code null} 处理方式。视图层还负责两件控制器不该知道的事：
 * 枚举映射（{@link MediaMappings}）与签名 URL（对象键是内部细节，不能直出）。
 */
public final class MediaViews {

    private MediaViews() {
    }

    // ------------------------------------------------------------------ 媒体资产

    /**
     * 媒体视图（契约 {@code MediaDto}，12 字段）。
     *
     * <p>{@code url} 是现签的 GET 预签名链接。私有用例（未 READY、已过期）
     * 一律给 {@code null}——把「资源不可用」表达成缺字段，比 500 或返回一个
     * 必然 403 的链接都要好排障。
     */
    public record MediaView(
            Long id,
            String mediaType,
            String url,
            String fileName,
            String mimeType,
            Long fileSize,
            Integer width,
            Integer height,
            Integer durationMs,
            String status,
            Instant expiresAt,
            Instant createdAt
    ) {

        public static MediaView of(MediaAsset asset, String url) {
            return new MediaView(
                    asset.getId(),
                    MediaMappings.apiMediaType(asset.getMediaType()),
                    url,
                    asset.getFileName(),
                    asset.getMimeType(),
                    asset.getFileSize(),
                    asset.getWidth(),
                    asset.getHeight(),
                    asset.getDurationMs(),
                    MediaMappings.apiMediaStatus(asset.getStatus()),
                    asset.getExpiresAt(),
                    asset.getCreatedAt());
        }
    }

    /** 预签名响应（契约 {@code MediaPresignResponse}）。 */
    public record MediaPresignView(
            Long assetId,
            String uploadUrl,
            long expiresIn,
            String method,
            java.util.Map<String, String> headers
    ) {
    }

    // ------------------------------------------------------------------ 图片分析

    /** 分析视图（契约 {@code AnalysisDto}，7 字段）。 */
    public record AnalysisView(
            Long id,
            Long mediaId,
            String analysisType,
            String resultText,
            String modelCode,
            Integer latencyMs,
            String status
    ) {

        public static AnalysisView of(MediaAnalysis analysis, String modelCode) {
            return new AnalysisView(
                    analysis.getId(),
                    analysis.getMediaId(),
                    MediaMappings.apiAnalysisType(analysis.getAnalysisType(), analysis.getResultJson()),
                    analysis.getResultText(),
                    modelCode,
                    analysis.getLatencyMs(),
                    MediaMappings.apiAnalysisStatus(analysis.getStatus()));
        }
    }

    /** 分析列表（契约 {@code CursorPageOfAnalysisDto}）。 */
    public record AnalysisPage(List<AnalysisView> items, String nextCursor, boolean hasMore) {
    }

    // -------------------------------------------------------------------- 转写

    /**
     * 转写视图（契约 {@code TranscriptDto}，8 字段）。
     *
     * <p>字段名沿用契约的 {@code text}：是接口契约的一部分，改名会让前端
     * 静默拿不到内容。库上的列叫 {@code transcript} 正是为了避开
     * AGENTS §6 的「后台不得渲染正文」这一类命名混淆，映射在这一层完成。
     */
    public record TranscriptView(
            Long mediaId,
            String text,
            String language,
            String segments,
            Integer durationMs,
            BigDecimal confidence,
            String status,
            String errorMessage
    ) {

        public static TranscriptView of(AudioTranscript transcript) {
            return new TranscriptView(
                    transcript.getMediaId(),
                    transcript.getTranscript(),
                    transcript.getLanguage(),
                    transcript.getSegments(),
                    transcript.getDurationMs(),
                    transcript.getConfidence(),
                    MediaMappings.apiTranscriptStatus(transcript.getStatus()),
                    transcript.getErrorMessage());
        }
    }

    /** 转写受理响应（契约 {@code TranscribeResponse}，3 字段）。 */
    public record TranscribeView(Long jobId, Long audioJobId, String status) {
    }

    // -------------------------------------------------------------------- 语音

    /**
     * 语音视图（契约 {@code SpeechDto}，7 字段）。
     *
     * <p>{@code retryAfter} 只在 PROCESSING 时非空：契约原文「PROCESSING → 202 +
     * retryAfter」。给 0 或省略会让客户端立刻重试，把队列打爆。
     */
    public record SpeechView(
            Long messageId,
            String status,
            String audioUrl,
            Integer durationMs,
            Instant expiresAt,
            Integer retryAfter,
            String reason
    ) {

        /**
         * @param generation 合成记录
         * @param audioUrl   READY 时的签名链接，其余状态传 null
         * @param audio      产物媒体（用于取时长与过期时间），可为 null
         */
        public static SpeechView of(SpeechGeneration generation, String audioUrl, MediaAsset audio) {
            String apiStatus = MediaMappings.apiSpeechStatus(generation.getStatus());
            Integer retryAfter = MediaMappings.API_SPEECH_PROCESSING.equals(apiStatus) ? 3 : null;
            return new SpeechView(
                    generation.getMessageId(),
                    apiStatus,
                    audioUrl,
                    audio == null ? null : audio.getDurationMs(),
                    audio == null ? null : audio.getExpiresAt(),
                    retryAfter,
                    MediaMappings.API_SPEECH_FAILED.equals(apiStatus) ? generation.getErrorMessage() : null);
        }
    }

    // ---------------------------------------------------------------- 清理任务

    /** 清理任务视图（契约 {@code CleanupTaskDto}，9 字段）。 */
    public record CleanupTaskView(
            Long id,
            Long mediaId,
            String reason,
            String status,
            Integer beforeCount,
            Integer afterCount,
            Instant executeAt,
            Instant finishedAt,
            String errorMessage
    ) {

        public static CleanupTaskView of(MediaCleanupTask task) {
            return new CleanupTaskView(
                    task.getId(),
                    task.getMediaId(),
                    task.getReason(),
                    MediaMappings.apiCleanupStatus(task.getStatus()),
                    task.getBeforeCount(),
                    task.getAfterCount(),
                    task.getExecuteAt(),
                    task.getFinishedAt(),
                    task.getErrorMessage());
        }
    }
}
