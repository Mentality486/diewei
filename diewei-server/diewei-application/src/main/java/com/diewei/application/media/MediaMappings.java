package com.diewei.application.media;

import com.diewei.domain.media.entity.AudioTranscript;
import com.diewei.domain.media.entity.MediaAnalysis;
import com.diewei.domain.media.entity.MediaAsset;
import com.diewei.domain.media.entity.MediaCleanupTask;
import com.diewei.domain.media.entity.SpeechGeneration;
import com.diewei.domain.system.entity.AsyncJob;

/**
 * 媒体域「库词表 ↔ 契约词表」的映射（D-099）。
 *
 * <p>与 {@link com.diewei.application.knowledge.KnowledgeMappings} 同一职责：
 * 库上的枚举取值是数据契约（改它要动 Flyway 迁移），契约上的枚举是接口契约
 * （改它要动 OpenAPI 与前端）。两者字面不一致的地方全部集中在这个类里转换，
 * 别的类一律不许直接 {@code equals} 契约字符串。
 *
 * <p><b>未知值原样透传</b>（D-068 同口径）：枚举不该当校验器。库里多出一个
 * 新状态时，正确行为是让客户端看到它并继续渲染，而不是让整个列表 500。
 */
public final class MediaMappings {

    private MediaMappings() {
    }

    // ---------------------------------------------------------------- 媒体类型

    /** 契约 {@code IMAGE}。 */
    public static final String API_TYPE_IMAGE = "IMAGE";
    /** 契约 {@code AUDIO}。 */
    public static final String API_TYPE_AUDIO = "AUDIO";
    /** 契约 {@code FILE}。 */
    public static final String API_TYPE_FILE = "FILE";

    /**
     * 库 {@code media_type} → 契约 {@code mediaType}。
     *
     * <p>库上允许 {@code VIDEO}（{@code ck_media_type} 四值），契约只有三值。
     * 本批不产出视频，真出现时按 {@code FILE} 出口——比返回一个契约里
     * 不存在的值更安全：客户端至少能按「未知文件」渲染下载链接，
     * 而拿到 {@code VIDEO} 只会在 switch 的 default 分支里变成空白。
     */
    public static String apiMediaType(String dbType) {
        if (dbType == null) {
            return API_TYPE_FILE;
        }
        return switch (dbType) {
            case MediaAsset.TYPE_IMAGE -> API_TYPE_IMAGE;
            case MediaAsset.TYPE_AUDIO -> API_TYPE_AUDIO;
            case MediaAsset.TYPE_VIDEO -> API_TYPE_FILE;
            case MediaAsset.TYPE_FILE -> API_TYPE_FILE;
            default -> dbType;
        };
    }

    /** 库 {@code media_asset.status} → 契约 {@code status}（五值同名，保留方法以便集中修改）。 */
    public static String apiMediaStatus(String dbStatus) {
        return dbStatus;
    }

    // -------------------------------------------------------------- 分析类型与状态

    /** 契约 {@code DESCRIBE}。 */
    public static final String API_ANALYSIS_DESCRIBE = "DESCRIBE";
    /** 契约 {@code OCR}。 */
    public static final String API_ANALYSIS_OCR = "OCR";
    /** 契约 {@code QA}。 */
    public static final String API_ANALYSIS_QA = "QA";

    /**
     * 契约 {@code analysisType} → 库 {@code analysis_type}。
     *
     * <p>{@code QA} 在库上没有对应值（{@code ck_media_analysis_type} 四值：
     * {@code IMAGE_DESCRIBE}/{@code OCR}/{@code IMAGE_SAFETY}/{@code VIDEO_FRAME}），
     * 按 D-099 存 {@code IMAGE_DESCRIBE}，把用户问题写进
     * {@code result_json.question}。这样做的代价是「同一张图既问过问题又描述过」
     * 会落到同一行（{@code ux_media_analysis} 约束）——这正是想要的：
     * 最后一次调用的结果覆盖前一次，用户看到的是最新答案。
     */
    public static String dbAnalysisType(String apiType) {
        if (apiType == null || apiType.isBlank()) {
            return MediaAnalysis.TYPE_DESCRIBE;
        }
        return switch (apiType.toUpperCase(java.util.Locale.ROOT)) {
            case API_ANALYSIS_DESCRIBE, API_ANALYSIS_QA -> MediaAnalysis.TYPE_DESCRIBE;
            case API_ANALYSIS_OCR -> MediaAnalysis.TYPE_OCR;
            default -> apiType;
        };
    }

    /**
     * 库 {@code analysis_type} + {@code result_json} → 契约 {@code analysisType}。
     *
     * <p>反向无法无损：{@code IMAGE_DESCRIBE} 可能是 DESCRIBE 也可能是 QA。
     * 判据是 {@code result_json} 里有没有 {@code question}——有就当 QA 还回去，
     * 否则是 DESCRIBE。这是 D-099 里唯一的「有损映射」，写在这里而不是散在
     * 视图层，是为了只有一处需要解释。
     */
    public static String apiAnalysisType(String dbType, String resultJson) {
        if (dbType == null) {
            return API_ANALYSIS_DESCRIBE;
        }
        return switch (dbType) {
            case MediaAnalysis.TYPE_DESCRIBE -> resultJson != null && resultJson.contains("\"question\"")
                    ? API_ANALYSIS_QA
                    : API_ANALYSIS_DESCRIBE;
            case MediaAnalysis.TYPE_OCR -> API_ANALYSIS_OCR;
            case MediaAnalysis.TYPE_SAFETY -> API_ANALYSIS_DESCRIBE;
            case MediaAnalysis.TYPE_VIDEO_FRAME -> API_ANALYSIS_DESCRIBE;
            default -> dbType;
        };
    }

    /** 库 {@code media_analysis.status} → 契约 {@code SUCCESS|FAILED}。 */
    public static String apiAnalysisStatus(String dbStatus) {
        if (dbStatus == null) {
            return MediaAnalysis.STATUS_FAILED;
        }
        return switch (dbStatus) {
            case MediaAnalysis.STATUS_SUCCEEDED -> "SUCCESS";
            case MediaAnalysis.STATUS_FAILED -> "FAILED";
            // 契约只有两值。PENDING/RUNNING 说明调用还没回来，
            // 但对客户端而言「还没有结果」与「失败」在 UI 上是同一个空态，
            // 报 FAILED 会比造一个契约里没有的值更好处理。
            case MediaAnalysis.STATUS_PENDING, MediaAnalysis.STATUS_RUNNING -> "FAILED";
            default -> dbStatus;
        };
    }

    // ---------------------------------------------------------------- 转写状态

    /** 库 {@code audio_transcript.status} → 契约 {@code SUCCESS|FAILED}。 */
    public static String apiTranscriptStatus(String dbStatus) {
        if (dbStatus == null) {
            return AudioTranscript.STATUS_FAILED;
        }
        return switch (dbStatus) {
            case AudioTranscript.STATUS_SUCCEEDED -> "SUCCESS";
            case AudioTranscript.STATUS_FAILED -> "FAILED";
            case AudioTranscript.STATUS_PENDING, AudioTranscript.STATUS_RUNNING -> "FAILED";
            default -> dbStatus;
        };
    }

    // ---------------------------------------------------------------- 语音状态

    /** 契约 {@code QUEUED}。 */
    public static final String API_SPEECH_QUEUED = "QUEUED";
    /** 契约 {@code PROCESSING}。 */
    public static final String API_SPEECH_PROCESSING = "PROCESSING";
    /** 契约 {@code READY}。 */
    public static final String API_SPEECH_READY = "READY";
    /** 契约 {@code FAILED}。 */
    public static final String API_SPEECH_FAILED = "FAILED";

    /**
     * 库 {@code speech_generation.status} → 契约 {@code SpeechDto.status}。
     *
     * <p>库 {@code ck_speech_status} 是 {@code PENDING/GENERATING/READY/FAILED}，
     * 契约是 {@code QUEUED/PROCESSING/READY/FAILED}（D-099）。
     */
    public static String apiSpeechStatus(String dbStatus) {
        if (dbStatus == null) {
            return API_SPEECH_FAILED;
        }
        return switch (dbStatus) {
            case SpeechGeneration.STATUS_PENDING -> API_SPEECH_QUEUED;
            case SpeechGeneration.STATUS_GENERATING -> API_SPEECH_PROCESSING;
            case SpeechGeneration.STATUS_READY -> API_SPEECH_READY;
            case SpeechGeneration.STATUS_FAILED -> API_SPEECH_FAILED;
            default -> dbStatus;
        };
    }

    // ---------------------------------------------------------------- 清理任务

    /** 库 {@code media_cleanup_task.status} → 契约 {@code JobStatus} 词表。 */
    public static String apiCleanupStatus(String dbStatus) {
        if (dbStatus == null) {
            return "FAILED";
        }
        return switch (dbStatus) {
            case MediaCleanupTask.STATUS_PENDING -> "PENDING";
            case MediaCleanupTask.STATUS_RUNNING -> "RUNNING";
            case MediaCleanupTask.STATUS_SUCCEEDED -> "SUCCESS";
            // SKIPPED 对运营的含义是「这次没清成」，映射成 SUCCESS 会让它
            // 从看板上彻底消失，与实际「还有东西没清掉」相反。
            case MediaCleanupTask.STATUS_SKIPPED, MediaCleanupTask.STATUS_FAILED -> "FAILED";
            default -> dbStatus;
        };
    }

    // ---------------------------------------------------------------- 任务类型

    /**
     * {@code async_job.job_type} ＋ 载荷 → 契约 {@code JobDto.jobType}。
     *
     * <p>与 {@link com.diewei.application.knowledge.KnowledgeMappings#apiJobType} 同口径，
     * 但多了 ASR/TTS 两条分支——媒体域是它们的产出方，放在这里更内聚。
     */
    public static String apiJobType(String dbType, String payload) {
        return com.diewei.application.knowledge.KnowledgeMappings.apiJobType(dbType, payload);
    }

    /** {@code async_job.status} → 契约 {@code JobStatus}（{@code SUCCEEDED→SUCCESS}、{@code DEAD_LETTER→DEAD}）。 */
    public static String apiJobStatus(String dbStatus) {
        return com.diewei.application.knowledge.KnowledgeMappings.apiJobStatus(dbStatus);
    }

    /** 判定一条任务是否是 ASR（用于后台按类型筛）。 */
    public static boolean isAsrJob(AsyncJob job) {
        return job != null && "ASR".equals(job.getJobType());
    }

    // ---------------------------------------------------------------- 脱敏

    /** 复用知识库的路径脱敏，避免两套正则各自漂移。 */
    public static String sanitize(String raw, int maxLength) {
        return com.diewei.application.knowledge.KnowledgeMappings.sanitize(raw, maxLength);
    }

    /**
     * 从对象存储的预签名 URL 里剥掉查询串，用于日志与错误信息。
     *
     * <p>预签名 URL 的 {@code X-Amz-Signature} 就是凭证本身，写进日志等于泄露
     * 一个 10 分钟有效的下载链接。所有要打日志的地方都必须过这个方法。
     */
    public static String stripSignature(String url) {
        if (url == null) {
            return null;
        }
        int q = url.indexOf('?');
        return q < 0 ? url : url.substring(0, q) + "?...";
    }
}
