package com.diewei.application.knowledge;

/**
 * 知识库域的「契约词表 ↔ 库词表」映射（D-099）。
 *
 * <p><b>为什么需要这个类</b>：种子（{@code database/migrations/V3}）与契约
 * （{@code tools/api/api_schemas.py}）对同一件事用了两套词。第 5 批的
 * {@code CONTENT_FORMAT} 已经踩过一次同样的坑（D-090），当时把映射写在
 * 出口处、库侧不动。本域有 <b>七个</b>枚举不一致，若各控制器各写一遍
 * switch，迟早出现「同一状态在两个接口叫两个名字」。
 *
 * <p><b>方向只允许一个</b>：库里存库的词，出口转成契约的词。绝不反向
 * 「把契约词写进库」——那会让库被前端需求牵着走，而且老数据立刻读不懂。
 *
 * <p><b>未知值原样透传</b>（与 D-068 同口径）：查表失败时返回原值而不是抛异常。
 * 理由是一个新增的库状态值不该让整个列表接口 500——那是把枚举当校验器用。
 * 前端拿到一个不认识的字符串，最坏是显示原文；500 是整页白屏。
 */
public final class KnowledgeMappings {

    private KnowledgeMappings() {
    }

    // ------------------------------------------------------------------ 文档状态

    /** 库侧：等待解析（{@code complete} 之后、worker 领取之前）。 */
    public static final String DB_STATUS_PENDING = "PENDING";
    /** 库侧：已有预签名但客户端还没传完（V11 加的取值）。 */
    public static final String DB_STATUS_UPLOADING = "UPLOADING";
    public static final String DB_STATUS_PARSING = "PARSING";
    public static final String DB_STATUS_INDEXING = "INDEXING";
    public static final String DB_STATUS_READY = "READY";
    public static final String DB_STATUS_FAILED = "FAILED";
    public static final String DB_STATUS_DELETED = "DELETED";

    /** 契约侧：文档状态 8 值。 */
    public static final String API_STATUS_UPLOADING = "UPLOADING";
    public static final String API_STATUS_PENDING_PARSE = "PENDING_PARSE";
    public static final String API_STATUS_PARSING = "PARSING";
    public static final String API_STATUS_INDEXING = "INDEXING";
    public static final String API_STATUS_READY = "READY";
    public static final String API_STATUS_PARSE_FAILED = "PARSE_FAILED";
    public static final String API_STATUS_INDEX_FAILED = "INDEX_FAILED";
    public static final String API_STATUS_DELETED = "DELETED";

    /**
     * {@code parse_error} 的前缀约定：区分「解析失败」与「向量化失败」。
     *
     * <p>库侧两者都是 {@code FAILED}（契约把它们分成两个值），又没有一列专门记
     * 「失败在哪一步」。用前缀是最小改动：{@code parse_error} 本来就是给人看的
     * 错误摘要，加一个机器可读前缀既不打乱人读，也让出口能分开。
     */
    public static final String ERROR_PREFIX_PARSE = "PARSE:";
    public static final String ERROR_PREFIX_INDEX = "INDEX:";

    /**
     * 库状态 → 契约状态。
     *
     * @param status     库侧 {@code knowledge_document.status}
     * @param parseError 库侧 {@code parse_error}，用于在 {@code FAILED} 上再分一步
     */
    public static String documentStatus(String status, String parseError) {
        if (status == null) {
            return null;
        }
        return switch (status) {
            case DB_STATUS_UPLOADING -> API_STATUS_UPLOADING;
            case DB_STATUS_PENDING -> API_STATUS_PENDING_PARSE;
            case DB_STATUS_PARSING -> API_STATUS_PARSING;
            case DB_STATUS_INDEXING -> API_STATUS_INDEXING;
            case DB_STATUS_READY -> API_STATUS_READY;
            case DB_STATUS_DELETED -> API_STATUS_DELETED;
            case DB_STATUS_FAILED -> {
                if (parseError != null && parseError.startsWith(ERROR_PREFIX_INDEX)) {
                    yield API_STATUS_INDEX_FAILED;
                }
                // 没有前缀的老数据按解析失败处理：它是更常见的那种，且
                // 「解析失败可重试」比「索引失败」对用户更宽松。
                yield API_STATUS_PARSE_FAILED;
            }
            default -> status;
        };
    }

    /** 契约状态 → 库状态（只在入参需要时用，例如 {@code GET .../documents?status=}）。 */
    public static String dbDocumentStatus(String apiStatus) {
        if (apiStatus == null) {
            return null;
        }
        return switch (apiStatus) {
            case API_STATUS_UPLOADING -> DB_STATUS_UPLOADING;
            case API_STATUS_PENDING_PARSE -> DB_STATUS_PENDING;
            case API_STATUS_PARSING -> DB_STATUS_PARSING;
            case API_STATUS_INDEXING -> DB_STATUS_INDEXING;
            case API_STATUS_READY -> DB_STATUS_READY;
            case API_STATUS_DELETED -> DB_STATUS_DELETED;
            // 两种失败在库侧同为一个值：按 FAILED 过滤会把两类都带出来，
            // 这是刻意的（过滤「失败的文档」时用户不关心失败在哪一步）。
            case API_STATUS_PARSE_FAILED, API_STATUS_INDEX_FAILED -> DB_STATUS_FAILED;
            default -> apiStatus;
        };
    }

    /** 对外展示的 {@code parseError}：去掉机器前缀，只留人话。 */
    public static String cleanError(String parseError) {
        if (parseError == null) {
            return null;
        }
        if (parseError.startsWith(ERROR_PREFIX_PARSE)) {
            return parseError.substring(ERROR_PREFIX_PARSE.length()).trim();
        }
        if (parseError.startsWith(ERROR_PREFIX_INDEX)) {
            return parseError.substring(ERROR_PREFIX_INDEX.length()).trim();
        }
        return parseError;
    }

    /**
     * 错误摘要脱敏：库里存的是原始异常消息，可能带上本地绝对路径或对象键。
     *
     * <p>契约明写 {@code parseError} 是「脱敏摘要」。做法是截断 + 去掉
     * {@code /} 开头的路径片段，而不是正则清洗——清洗规则越复杂，
     * 越容易在某次改动后漏掉一种格式，而截断是永远安全的。
     */
    public static String sanitize(String raw, int maxLength) {
        if (raw == null) {
            return null;
        }
        String text = raw.replaceAll("[A-Za-z]:\\\\[^\\s,;)]*", "<path>")
                .replaceAll("/[\\w./-]{8,}", "<path>")
                .replaceAll("\\s+", " ")
                .trim();
        return text.length() <= maxLength ? text : text.substring(0, maxLength) + "…";
    }

    // ------------------------------------------------------------------ 任务枚举

    /** 契约 {@code JobDto.jobType} → 库 {@code async_job.job_type}。 */
    public static String dbJobType(String apiType) {
        if (apiType == null) {
            return null;
        }
        return switch (apiType) {
            case "CONV_SUMMARY" -> "SUMMARY";
            case "DOC_PARSE" -> "DOCUMENT_PARSE";
            // 两个契约值共用一个库值，反向要靠 payload 才能分开（见 apiJobType）
            case "DOC_EMBED", "MEMORY_EMBED" -> "EMBEDDING";
            default -> apiType;
        };
    }

    /**
     * 库 {@code job_type} → 契约 {@code jobType}。
     *
     * @param dbType    库侧任务类型
     * @param payload   载荷原文，仅用于把 {@code EMBEDDING} 再分成两个契约值
     */
    public static String apiJobType(String dbType, String payload) {
        if (dbType == null) {
            return null;
        }
        return switch (dbType) {
            case "SUMMARY" -> "CONV_SUMMARY";
            case "DOCUMENT_PARSE" -> "DOC_PARSE";
            case "EMBEDDING" -> isKnowledgeEmbedding(payload) ? "DOC_EMBED" : "MEMORY_EMBED";
            // EXPORT / GROWTH_REFRESH 契约里没有：原样透传而不是硬塞一个
            // 相近的值——后台运营看到 "EXPORT" 能自己判断，看到被塞成
            // "DELETION" 会做出错误的处置。
            default -> dbType;
        };
    }

    private static boolean isKnowledgeEmbedding(String payload) {
        if (payload == null) {
            return false;
        }
        // payload 里 target=CHUNK 或带 chunkId 都算知识库切片。
        // 不用 JsonSupport 解析是为了让本类保持零依赖（纯函数，测试不需要对象）。
        return payload.contains("\"chunkId\"") || payload.contains("\"CHUNK\"");
    }

    /** 库 {@code async_job.status} → 契约 {@code JobDto.status}。 */
    public static String apiJobStatus(String dbStatus) {
        if (dbStatus == null) {
            return null;
        }
        return switch (dbStatus) {
            case "SUCCEEDED" -> "SUCCESS";
            case "DEAD_LETTER" -> "DEAD";
            default -> dbStatus;
        };
    }

    /**
     * 库 {@code media_cleanup_task.status} → 契约状态。
     *
     * <p>{@code SKIPPED} 在契约里没有对应值（契约只有
     * PENDING/RUNNING/SUCCESS/FAILED/DEAD/CANCELLED）。映射成 {@code FAILED}
     * 并把原因写进 {@code errorMessage}——「跳过」对运营的含义是
     * 「这次没清成」，与失败同属需要人看一眼的一类，而 {@code SUCCESS}
     * 会让它彻底消失在视野里。
     */
    /**
     * 库 {@code job_execution_log.status} → 契约 {@code JobExecutionDto.status}。
     *
     * <p>库有四值 {@code RUNNING/SUCCEEDED/FAILED/TIMEOUT}，契约只有三值
     * {@code RUNNING/SUCCESS/FAILED}（D-099）。{@code TIMEOUT} 归到 FAILED：
     * 从运维视角超时就是一次失败，单独一个值只会让看板多一个没人处理的分类。
     */
    public static String apiExecutionStatus(String dbStatus) {
        if (dbStatus == null) {
            return "FAILED";
        }
        return switch (dbStatus) {
            case "RUNNING" -> "RUNNING";
            case "SUCCEEDED" -> "SUCCESS";
            case "FAILED", "TIMEOUT" -> "FAILED";
            default -> dbStatus;
        };
    }

    public static String apiCleanupStatus(String dbStatus) {
        if (dbStatus == null) {
            return null;
        }
        return switch (dbStatus) {
            case "SUCCEEDED" -> "SUCCESS";
            case "SKIPPED" -> "FAILED";
            default -> dbStatus;
        };
    }
}
