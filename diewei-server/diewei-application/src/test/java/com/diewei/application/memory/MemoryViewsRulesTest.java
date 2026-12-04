package com.diewei.application.memory;

import com.diewei.domain.memory.entity.AgentMemory;
import com.diewei.domain.memory.entity.MemoryConfirmation;
import com.diewei.domain.memory.entity.MemoryDeletionTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 记忆视图的脱敏与空值兜底规则。
 *
 * <p><b>为什么这组是安全红线</b>：敏感记忆的正文只允许出现在详情接口，列表与
 * 待确认列表必须替换成占位符（契约原文「is_sensitive=true 的记忆 memoryContent
 * 返回占位符，需单独请求详情」）。这段逻辑写错不会报错、不会让任何测试变红——
 * 它只会把用户的病史、财务状况直接铺在列表页上。所以它值得单独钉一遍。
 *
 * <p>另一半是空值兜底：{@code reinforce_count} / {@code version_no} 在库里都有
 * NOT NULL DEFAULT，但实体刚从内存构造出来时是 null，直接透出去就会变成
 * {@code "reinforceCount":null}，前端做算术的地方会炸。
 */
class MemoryViewsRulesTest {

    private static AgentMemory memory(String content, boolean sensitive) {
        AgentMemory m = new AgentMemory();
        m.setId(7L);
        m.setTenantId(9L);
        m.setAgentId(11L);
        // 实体上刻意没有 TYPE_* 常量：记忆类型的真相源是库上的 ck_memory_type
        // 与契约枚举，实体再抄一份就会出现两处「八种类型」各自漂移。
        m.setMemoryType("PREFERENCE");
        m.setMemoryKey("diet_preference");
        m.setMemoryContent(content);
        m.setConfidence(new BigDecimal("0.900"));
        m.setLayerType(AgentMemory.LAYER_LONG_TERM);
        m.setFactStatus(AgentMemory.FACT_ACTIVE);
        m.setConfirmationStatus(AgentMemory.CONFIRM_CONFIRMED);
        m.setSourceType(AgentMemory.SOURCE_MESSAGE);
        m.setIsLocked(Boolean.FALSE);
        m.setIsSensitive(sensitive);
        m.setReinforceCount(3);
        m.setVersionNo(2);
        return m;
    }

    @Test
    @DisplayName("敏感记忆在列表里被遮成占位符")
    void sensitiveContentMasked() {
        MemoryViews.MemoryView view = MemoryViews.MemoryView.of(memory("用户有高血压", true), true);
        assertEquals(MemoryViews.SENSITIVE_MASK, view.memoryContent());
    }

    @Test
    @DisplayName("详情接口（maskContent=false）返回原文")
    void detailShowsOriginal() {
        MemoryViews.MemoryView view = MemoryViews.MemoryView.of(memory("用户有高血压", true), false);
        assertEquals("用户有高血压", view.memoryContent());
    }

    @Test
    @DisplayName("非敏感记忆即使走列表也不遮")
    void normalContentUntouched() {
        MemoryViews.MemoryView view = MemoryViews.MemoryView.of(memory("用户喜欢美式", false), true);
        assertEquals("用户喜欢美式", view.memoryContent());
    }

    @Test
    @DisplayName("待确认列表同样遮敏感正文（待确认内容更容易被随手展示）")
    void pendingAlsoMasked() {
        MemoryConfirmation confirmation = new MemoryConfirmation();
        confirmation.setId(31L);
        confirmation.setQuestionText("我记住了：用户有高血压，对吗？");
        MemoryViews.PendingMemoryView view =
                MemoryViews.PendingMemoryView.of(memory("用户有高血压", true), confirmation, "我有高血压");
        assertEquals(MemoryViews.SENSITIVE_MASK, view.memory().memoryContent());
        assertEquals(31L, view.confirmationId());
        // 来源片段是「用户原话」，它本身就会暴露敏感信息，抽取侧已按 isSensitive 拦过；
        // 这里只保证它不被无脑塞进正文位置
        assertEquals("我有高血压", view.sourceExcerpt());
    }

    @Test
    @DisplayName("实体字段为 null 时归一为 0/1，透出去不能是 null")
    void nullNumbersFallBack() {
        AgentMemory m = memory("x", false);
        m.setReinforceCount(null);
        m.setVersionNo(null);
        m.setIsLocked(null);
        m.setIsSensitive(null);
        MemoryViews.MemoryView view = MemoryViews.MemoryView.of(m, false);
        assertEquals(0, view.reinforceCount());
        assertEquals(1, view.versionNo());
        assertEquals(Boolean.FALSE, view.isLocked());
        assertEquals(Boolean.FALSE, view.isSensitive());
    }

    @Test
    @DisplayName("删除任务三个计数为 null 时给 0（契约里它们是 required int32）")
    void deletionCountsFallBack() {
        MemoryDeletionTask task = new MemoryDeletionTask();
        task.setId(5L);
        task.setScopeType(MemoryDeletionTask.SCOPE_SINGLE_MEMORY);
        task.setStatus(MemoryDeletionTask.STATUS_RUNNING);
        task.setExecuteAt(Instant.parse("2026-12-04T00:00:00Z"));
        MemoryViews.DeletionTaskView view = MemoryViews.DeletionTaskView.of(task);
        assertEquals(0, view.deletedMemoryCount());
        assertEquals(0, view.deletedMessageCount());
        assertEquals(0, view.deletedVectorCount());
        assertNull(view.startedAt());
        assertNull(view.errorMessage());
        assertEquals("RUNNING", view.status());
    }

    @Test
    @DisplayName("VectorView 命中为空时 memory 仍能构造（回表缺失由调用方过滤）")
    void searchHitHoldsView() {
        MemoryViews.MemoryView m = MemoryViews.MemoryView.of(memory("用户喜欢美式", false), false);
        MemoryViews.MemorySearchHitView hit = new MemoryViews.MemorySearchHitView(m, 0.83);
        assertEquals(0.83, hit.score(), 1e-9);
        assertEquals(7L, hit.memory().id());
    }

    @Test
    @DisplayName("敏感掩码文本本身不能为空——空串会让前端以为「这条记忆没有内容」")
    void maskTextIsMeaningful() {
        assertTrue(MemoryViews.SENSITIVE_MASK.length() > 4);
    }
}
