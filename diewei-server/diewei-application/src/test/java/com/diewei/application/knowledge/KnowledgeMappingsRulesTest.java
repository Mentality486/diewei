package com.diewei.application.knowledge;

import com.diewei.domain.knowledge.entity.KnowledgeDocument;
import com.diewei.domain.knowledge.model.KnowledgeSearchRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 知识库出口映射与检索融合规则。
 *
 * <p><b>为什么映射要单独钉</b>：契约词表与库词表有六处不对齐（D-099），
 * 每一处都只有「出口」这一条缝。错了不会有异常、不会让接口 500，
 * 只会让前端拿到一个它在 switch 里没有分支的值，然后画面空白。
 * 这类缺陷只能靠枚举往返测出来。
 *
 * <p><b>为什么融合权重也要钉</b>：0.7/0.3 是「向量为主、字面为辅」这个
 * 产品判断的数字化。如果有人把权重改成 0.5/0.5，检索结果会在
 * 长文档上明显变差，但任何断言「有结果」的测试都仍然会绿。
 */
class KnowledgeMappingsRulesTest {

    // ---------- 文档状态 ----------

    @Test
    @DisplayName("库 FAILED 按 parse_error 前缀区分解析失败与索引失败")
    void failedSplitsByPrefix() {
        assertEquals(KnowledgeMappings.API_STATUS_PARSE_FAILED,
                KnowledgeMappings.documentStatus("FAILED", "PARSE:PDF 无法解析"));
        assertEquals(KnowledgeMappings.API_STATUS_INDEX_FAILED,
                KnowledgeMappings.documentStatus("FAILED", "INDEX:上游不可用"));
    }

    @Test
    @DisplayName("库 FAILED 没有前缀时按解析失败出口（多数失败发生在更早的一步）")
    void failedWithoutPrefixIsParseFailed() {
        assertEquals(KnowledgeMappings.API_STATUS_PARSE_FAILED,
                KnowledgeMappings.documentStatus("FAILED", null));
        assertEquals(KnowledgeMappings.API_STATUS_PARSE_FAILED,
                KnowledgeMappings.documentStatus("FAILED", "   "));
    }

    @Test
    @DisplayName("PENDING 在出口分成 UPLOADING 与 PENDING_PARSE（靠 parse_error 是否为空区分不了，故统一 PENDING_PARSE）")
    void pendingMapsToPendingParse() {
        assertEquals(KnowledgeMappings.API_STATUS_PENDING_PARSE,
                KnowledgeMappings.documentStatus("PENDING", null));
    }

    @Test
    @DisplayName("其余状态一一对应，且未知值原样透传（D-068 口径：枚举不当校验器）")
    void passthrough() {
        assertEquals(KnowledgeMappings.API_STATUS_PARSING,
                KnowledgeMappings.documentStatus("PARSING", null));
        assertEquals(KnowledgeMappings.API_STATUS_INDEXING,
                KnowledgeMappings.documentStatus("INDEXING", null));
        assertEquals(KnowledgeMappings.API_STATUS_READY,
                KnowledgeMappings.documentStatus("READY", null));
        assertEquals(KnowledgeMappings.API_STATUS_DELETED,
                KnowledgeMappings.documentStatus("DELETED", null));
        assertEquals("SOMETHING_NEW",
                KnowledgeMappings.documentStatus("SOMETHING_NEW", null));
        // null 进 null 出：库里 status 是 NOT NULL，真出现 null 说明映射层
        // 拿错了行，此时补一个 "UNKNOWN" 会让这个错误继续往下走。
        assertNull(KnowledgeMappings.documentStatus(null, null));
    }

    @Test
    @DisplayName("契约状态回写库时，两种失败都收敛到 FAILED")
    void reverseStatus() {
        assertEquals(KnowledgeDocument.STATUS_FAILED,
                KnowledgeMappings.dbDocumentStatus(KnowledgeMappings.API_STATUS_PARSE_FAILED));
        assertEquals(KnowledgeDocument.STATUS_FAILED,
                KnowledgeMappings.dbDocumentStatus(KnowledgeMappings.API_STATUS_INDEX_FAILED));
        assertEquals(KnowledgeDocument.STATUS_PENDING,
                KnowledgeMappings.dbDocumentStatus(KnowledgeMappings.API_STATUS_PENDING_PARSE));
        assertEquals(KnowledgeDocument.STATUS_DELETED,
                KnowledgeMappings.dbDocumentStatus(KnowledgeMappings.API_STATUS_DELETED));
    }

    // ---------- 错误信息脱敏 ----------

    @Test
    @DisplayName("parse_error 出口要剥掉机器前缀（前缀只给程序看，用户看到的是人话）")
    void errorPrefixIsStripped() {
        assertNull(KnowledgeMappings.cleanError(null));
        assertEquals("PDF 无法解析",
                KnowledgeMappings.cleanError("PARSE:PDF 无法解析"));
        assertEquals("上游不可用",
                KnowledgeMappings.cleanError("INDEX:上游不可用"));
    }

    @Test
    @DisplayName("脱敏会把绝对路径替换掉（异常消息里常带对象键与本地路径）")
    void sanitizeStripsPaths() {
        String cleaned = KnowledgeMappings.sanitize(
                "open failed at C:\\Users\\bob\\a.pdf and /var/lib/diewei/objects/ab12cd34.bin", 500);
        assertFalse(cleaned.contains("bob"));
        assertFalse(cleaned.contains("/var/lib/diewei"));
        assertTrue(cleaned.contains("<path>"));
    }

    @Test
    @DisplayName("脱敏会截断超长内容并保留省略号")
    void sanitizeTruncates() {
        String longText = "x".repeat(800);
        String out = KnowledgeMappings.sanitize(longText, 100);
        assertEquals(101, out.length());
        assertTrue(out.endsWith("…"));
    }

    // ---------- 任务类型与状态 ----------

    @Test
    @DisplayName("任务类型双向映射：CONV_SUMMARY/SUMMARY、DOC_PARSE/DOCUMENT_PARSE")
    void jobTypeMapping() {
        assertEquals("SUMMARY", KnowledgeMappings.dbJobType("CONV_SUMMARY"));
        assertEquals("DOCUMENT_PARSE", KnowledgeMappings.dbJobType("DOC_PARSE"));
        assertEquals("EMBEDDING", KnowledgeMappings.dbJobType("DOC_EMBED"));
        assertEquals("EMBEDDING", KnowledgeMappings.dbJobType("MEMORY_EMBED"));
        assertEquals("CONV_SUMMARY", KnowledgeMappings.apiJobType("SUMMARY", "{}"));
        assertEquals("DOC_PARSE", KnowledgeMappings.apiJobType("DOCUMENT_PARSE", "{}"));
    }

    @Test
    @DisplayName("EMBEDDING 出口按载荷细分成 DOC_EMBED / MEMORY_EMBED")
    void embeddingSplitByPayload() {
        assertEquals("DOC_EMBED", KnowledgeMappings.apiJobType("EMBEDDING", "{\"chunkId\":3}"));
        assertEquals("MEMORY_EMBED", KnowledgeMappings.apiJobType("EMBEDDING", "{\"memoryId\":3}"));
    }

    @Test
    @DisplayName("任务状态映射：SUCCEEDED→SUCCESS、DEAD_LETTER→DEAD")
    void jobStatus() {
        assertEquals("SUCCESS", KnowledgeMappings.apiJobStatus("SUCCEEDED"));
        assertEquals("DEAD", KnowledgeMappings.apiJobStatus("DEAD_LETTER"));
        assertEquals("RUNNING", KnowledgeMappings.apiJobStatus("RUNNING"));
    }

    @Test
    @DisplayName("执行状态映射：TIMEOUT 归 FAILED")
    void executionStatus() {
        assertEquals("SUCCESS", KnowledgeMappings.apiExecutionStatus("SUCCEEDED"));
        assertEquals("FAILED", KnowledgeMappings.apiExecutionStatus("TIMEOUT"));
        assertEquals("FAILED", KnowledgeMappings.apiExecutionStatus(null));
    }

    @Test
    @DisplayName("清理状态：SKIPPED 出口成 FAILED（跳过对运营就是没清成）")
    void cleanupStatus() {
        assertEquals("SUCCESS", KnowledgeMappings.apiCleanupStatus("SUCCEEDED"));
        assertEquals("FAILED", KnowledgeMappings.apiCleanupStatus("SKIPPED"));
    }

    // ---------- 融合 ----------

    @Test
    @DisplayName("融合按 chunkId 去重，向量 0.7 + 关键词 0.3，同块两路相加")
    void fuseWeights() {
        KnowledgeSearchRow vectorOnly = row(1L, 0.9);
        KnowledgeSearchRow both = row(2L, 0.8);
        KnowledgeSearchRow keywordOnly = row(3L, 1.0);

        List<KnowledgeSearchRow> fused = KnowledgeSearchService.fuse(
                List.of(vectorOnly, both), List.of(row(2L, 1.0), keywordOnly), 3);

        assertEquals(3, fused.size(), "三块各自只出现一次");
        // 2 号同时命中两路：0.7*0.8 + 0.3*1.0 = 0.86
        assertEquals(2L, fused.get(0).getChunkId());
        assertEquals(0.86, fused.get(0).getScore(), 1e-9);
        // 1 号只有向量：0.7*0.9 = 0.63
        assertEquals(1L, fused.get(1).getChunkId());
        assertEquals(0.63, fused.get(1).getScore(), 1e-9);
        // 3 号只有关键词：0.3*1.0 = 0.3
        assertEquals(3L, fused.get(2).getChunkId());
        assertEquals(0.3, fused.get(2).getScore(), 1e-9);
    }

    @Test
    @DisplayName("分数夹到 0~1 后再加权（余弦相似度可能因浮点略超 1）")
    void fuseClamps() {
        List<KnowledgeSearchRow> fused = KnowledgeSearchService.fuse(
                List.of(row(1L, 1.2)), List.of(), 5);
        // 夹取发生在单路分数上、加权在之后：1.2 → 1.0 → 0.7*1.0 = 0.7。
        // 若先加权后夹取会得到 1.0，那样「只有向量一路命中」的块也能报满分，
        // 与「两路都命中才更可信」的设计相反。
        assertEquals(0.7, fused.get(0).getScore(), 1e-9);

        // 负分同理被压到 0，否则会出现「-3% 相关」这样的展示
        List<KnowledgeSearchRow> negative = KnowledgeSearchService.fuse(
                List.of(row(9L, -0.5)), List.of(), 5);
        assertEquals(0.0, negative.get(0).getScore(), 1e-9);
    }

    @Test
    @DisplayName("topK 截断生效")
    void fuseLimit() {
        List<KnowledgeSearchRow> fused = KnowledgeSearchService.fuse(
                List.of(row(1L, 0.9), row(2L, 0.8), row(3L, 0.7)), List.of(), 2);
        assertEquals(2, fused.size());
    }

    private static KnowledgeSearchRow row(Long chunkId, double score) {
        KnowledgeSearchRow row = new KnowledgeSearchRow();
        row.setChunkId(chunkId);
        row.setDocumentId(100L + chunkId);
        row.setDocumentName("doc-" + chunkId);
        row.setContent("内容" + chunkId);
        row.setScore(score);
        assertNotNull(row.getContent());
        return row;
    }
}
