package com.diewei.common.enums;

/**
 * 异步任务类型。取值与 {@code async_job.job_type} 的 {@code ck_async_job_type} 约束严格一致。
 *
 * <p>每个类型对应一个 Redis Stream（MODULE_DESIGN §9.1）：
 * {@code MEMORY_EXTRACT → stream:memory:extract}，依此类推。
 */
public enum JobType {

    /** 从消息中提取候选记忆。 */
    MEMORY_EXTRACT("stream:memory:extract", 4),

    /** 生成会话摘要。 */
    SUMMARY("stream:conv:summary", 2),

    /** 解析知识库文档（PDF/DOCX 等）。 */
    DOCUMENT_PARSE("stream:kb:parse", 2),

    /** 生成文档切片向量。 */
    EMBEDDING("stream:kb:embed", 4),

    /** 语音转文字。 */
    ASR("stream:media:asr", 2),

    /** 文字转语音。 */
    TTS("stream:media:tts", 2),

    /** 清理过期媒体。 */
    MEDIA_CLEANUP("stream:media:cleanup", 1),

    /** 导出用户数据。 */
    EXPORT("stream:user:export", 1),

    /** 账号/数据删除。 */
    DELETION("stream:user:delete", 1),

    /** 刷新 Agent 成长档案。 */
    GROWTH_REFRESH("stream:agent:growth", 1);

    private final String streamName;

    /** 消费者组内并发度，来自 MODULE_DESIGN §9.1。 */
    private final int concurrency;

    JobType(String streamName, int concurrency) {
        this.streamName = streamName;
        this.concurrency = concurrency;
    }

    /** Redis Stream 名。 */
    public String streamName() {
        return streamName;
    }

    /** 并发度。 */
    public int concurrency() {
        return concurrency;
    }
}
