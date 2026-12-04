package com.diewei.application.memory;

import com.diewei.domain.memory.entity.AgentMemory;
import com.diewei.domain.memory.entity.MemoryConflict;
import com.diewei.domain.memory.entity.MemoryConfirmation;
import com.diewei.domain.memory.entity.MemoryDeletionTask;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 记忆域对外视图（契约 {@code MemoryDto} / {@code PendingMemoryDto} / {@code ConflictDto} /
 * {@code DeletionTaskDto}）。
 *
 * <p><b>为什么集中放一个文件</b>：这四个 record 都是同一份契约（{@code docs/04-api}
 * 的「记忆与用户认知」章节）的镜像，字段随契约一起改。拆成四个文件后，
 * 「契约改了哪几个字段」这件事要看四处 diff；放一起则一处改完。
 *
 * <p><b>为什么是 record 而不是直接返回实体</b>：实体带 {@code tenantId}/{@code deletedAt}
 * 这些**绝不能出接口**的字段，也带 {@code embeddingModel} 这种内部实现细节。
 * 实体不出 controller 层（AGENTS §6），视图是唯一出口。
 */
public final class MemoryViews {

    /**
     * 敏感记忆的正文占位符。
     *
     * <p>契约原文：「is_sensitive=true 的记忆 memoryContent 返回占位符，
     * 需单独请求详情」。列表页一次吐 20 条原文，等于把「标记为敏感」这件事变成摆设——
     * 标记的意义就是「默认不显示」。
     */
    public static final String SENSITIVE_MASK = "[敏感内容已隐藏]";

    private MemoryViews() {
    }

    /**
     * 记忆视图（契约 {@code MemoryDto}，17 字段）。
     *
     * <p>注意契约里<b>没有</b> {@code sourceMessageId} 与 {@code memorySource}：
     * {@code GET /memories/{id}} 的描述写了「含来源片段与版本数」，但
     * {@code MemoryDto} 里并无这两个字段，{@code MemoryDetailDto} 也不存在。
     * 实现按 schema 原样返回，不额外塞字段——多塞会让生成的 OpenAPI 与实现不符。
     */
    public record MemoryView(
            Long id,
            Long agentId,
            String memoryType,
            String memoryKey,
            String memoryContent,
            BigDecimal confidence,
            String layerType,
            String factStatus,
            String confirmationStatus,
            String sourceType,
            Boolean isLocked,
            Boolean isSensitive,
            Integer reinforceCount,
            Instant lastReinforcedAt,
            Integer versionNo,
            Instant createdAt,
            Instant updatedAt
    ) {

        /**
         * 实体转视图。
         *
         * @param memory 实体（不可为 null）
         * @param maskContent 是否用占位符替换正文（列表里敏感记忆为 true）
         */
        public static MemoryView of(AgentMemory memory, boolean maskContent) {
            // maskContent 的语义是「这次调用允许遮」，**不是**「全部遮」：
            // 是否真的遮由这条记忆自己的 is_sensitive 决定。
            // 早先写成 maskContent ? SENSITIVE_MASK : content，结果是列表页
            // 每一条正文都变成占位符——这不会报错、不会让别的测试变红，
            // 只会让「记忆列表」这个功能彻底没用（用户看不到自己记了什么）。
            boolean sensitive = Boolean.TRUE.equals(memory.getIsSensitive());
            String content = maskContent && sensitive ? SENSITIVE_MASK : memory.getMemoryContent();
            return new MemoryView(
                    memory.getId(),
                    memory.getAgentId(),
                    memory.getMemoryType(),
                    memory.getMemoryKey(),
                    content,
                    memory.getConfidence(),
                    memory.getLayerType(),
                    memory.getFactStatus(),
                    memory.getConfirmationStatus(),
                    memory.getSourceType(),
                    Boolean.TRUE.equals(memory.getIsLocked()),
                    Boolean.TRUE.equals(memory.getIsSensitive()),
                    memory.getReinforceCount() == null ? 0 : memory.getReinforceCount(),
                    memory.getLastReinforcedAt(),
                    memory.getVersionNo() == null ? 1 : memory.getVersionNo(),
                    memory.getCreatedAt(),
                    memory.getUpdatedAt());
        }
    }

    /**
     * 待确认记忆（契约 {@code PendingMemoryDto}）。
     *
     * <p>{@code questionText} 来自 {@code memory_confirmation.question_text}——
     * 这是「系统准备记住，要问你一句」的那句话本身。它是记忆确认流程的核心：
     * 只有配上「因为你说过这句话」（{@code sourceExcerpt}），用户才能判断该不该记住。
     *
     * <p>{@code sourceExcerpt} 可能为 null：手工/导入来源没有对话证据。
     * 前端要能处理这个空值，不能假设它总有。
     */
    public record PendingMemoryView(
            MemoryView memory,
            Long confirmationId,
            String questionText,
            String sourceExcerpt,
            Long sourceMessageId,
            Instant expiresAt
    ) {

        public static PendingMemoryView of(AgentMemory memory, MemoryConfirmation confirmation,
                                           String sourceExcerpt) {
            // 待确认列表也要遮敏感正文：用户还没确认，此时泄原文等于绕过确认流程
            MemoryView view = MemoryView.of(memory, Boolean.TRUE.equals(memory.getIsSensitive()));
            return new PendingMemoryView(
                    view,
                    confirmation == null ? null : confirmation.getId(),
                    confirmation == null ? null : confirmation.getQuestionText(),
                    sourceExcerpt,
                    memory.getSourceMessageId(),
                    confirmation == null ? null : confirmation.getExpiresAt());
        }
    }

    /**
     * 冲突一侧（契约 {@code ConflictSide}）。
     *
     * <p>{@code memoryId} 可空：采用的新值可能还没入库（异步抽取发现冲突时，
     * 新值只在 {@code incoming_content} 里）。契约 {@code ResolveConflictRequest}
     * 的 {@code winnerMemoryId} 用 0 表达这种情形。
     */
    public record ConflictSideView(Long memoryId, String content, BigDecimal confidence,
                                   String sourceExcerpt) {
    }

    /** 冲突（契约 {@code ConflictDto}）。 */
    public record ConflictView(
            Long id,
            String conflictType,
            ConflictSideView existing,
            ConflictSideView incoming,
            String resolution,
            Instant createdAt
    ) {

        /**
         * 实体转视图。
         *
         * <p>{@code existing}/{@code incoming} 的正文直接取冲突表的两列快照，
         * 不去 join {@code agent_memory}：既有记忆可能已在裁决后被软删，
         * 但冲突记录里的内容仍是「当时看到的那句话」，这正是审计需要的。
         */
        public static ConflictView of(MemoryConflict conflict,
                                      ConflictSideView existing, ConflictSideView incoming) {
            return new ConflictView(
                    conflict.getId(),
                    conflict.getConflictType(),
                    existing,
                    incoming,
                    conflict.getResolution(),
                    conflict.getCreatedAt());
        }
    }

    /**
     * 删除任务（契约 {@code DeletionTaskDto}）。
     *
     * <p>三个计数字段是「删了多少」的唯一证据：{@code deletedVectorCount} 为 0
     * 而 {@code deletedMemoryCount} 大于 0，说明<b>向量没清</b>——
     * V3:295 的列注释明确要求验收时核对这一点。
     */
    public record DeletionTaskView(
            Long id,
            String scopeType,
            String status,
            Integer deletedMemoryCount,
            Integer deletedMessageCount,
            Integer deletedVectorCount,
            Instant executeAt,
            Instant startedAt,
            Instant finishedAt,
            String errorMessage
    ) {

        public static DeletionTaskView of(MemoryDeletionTask task) {
            return new DeletionTaskView(
                    task.getId(),
                    task.getScopeType(),
                    task.getStatus(),
                    zeroIfNull(task.getDeletedMemoryCount()),
                    zeroIfNull(task.getDeletedMessageCount()),
                    zeroIfNull(task.getDeletedVectorCount()),
                    task.getExecuteAt(),
                    task.getStartedAt(),
                    task.getFinishedAt(),
                    task.getErrorMessage());
        }

        private static int zeroIfNull(Integer value) {
            return value == null ? 0 : value;
        }
    }

    /** 检索命中（契约 {@code MemorySearchHit}）。 */
    public record MemorySearchHitView(MemoryView memory, double score) {
    }

    /**
     * 待确认列表（契约 {@code PendingMemoryList}）。
     *
     * <p>契约里这个 schema <b>只有 {@code items}</b>，没有 {@code nextCursor} /
     * {@code hasMore}——待确认是「等我动手的一小撮」，天然有界（服务层取 100 条封顶），
     * 分页反而会让用户以为还有下一页没处理。
     */
    public record PendingMemoryList(List<PendingMemoryView> items) {
    }

    /** 冲突列表（契约 {@code ConflictList}）。 */
    public record ConflictList(List<ConflictView> items) {
    }
}
