package com.diewei.application.knowledge;

import com.diewei.application.memory.MemoryVectorizer;
import com.diewei.domain.knowledge.entity.KnowledgeChunk;
import com.diewei.domain.knowledge.entity.KnowledgeDocument;
import com.diewei.domain.knowledge.mapper.KnowledgeChunkMapper;
import com.diewei.domain.knowledge.mapper.KnowledgeDocumentMapper;
import com.diewei.domain.knowledge.mapper.KnowledgeEmbeddingMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 切片向量化（{@code EMBEDDING} 任务中 {@code target=CHUNK} 那一支）。
 *
 * <p><b>复用 {@link MemoryVectorizer} 而不是另写一套</b>：维度、模型解析、
 * 错误码转换（1509）、用量记账四件事完全一样。写两份的结果是
 * 「记忆的向量是 1536 维、文档的向量是别的」这种只有到检索时才会
 * 爆炸的问题。
 *
 * <p><b>一篇文档的块一次算完，但每条单独 insert</b>：上游 embedding 接口
 * 支持批量（{@code EmbeddingRequest.inputs} 是 List），一次送 10 条能把
 * 往返延迟摊薄 10 倍；但 insert 要逐条写因为要拿到 chunk_id 与 embedding
 * 的对应关系——批量 insert 的返回顺序在各驱动实现上不保证。
 *
 * <p><b>失败时不把文档标成 FAILED</b>：解析成功、向量化失败是很常见的组合
 * （本环境就没有 embedding 上游）。如果这时把文档标 FAILED，用户看到的是
 * 「你的文档解析失败」，而他做不了任何事。正确表达是：文档 READY
 * （文字可看、可以手动重试索引），index 那一路的失败只记日志与任务状态。
 * 这与 D-102「解析与向量化分成两个任务」是同一个理由的两面。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentEmbeddingService {

    /** 单批送上游的块数。 */
    public static final int BATCH_SIZE = 10;

    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final KnowledgeEmbeddingMapper embeddingMapper;
    private final MemoryVectorizer vectorizer;

    /**
     * 给一篇文档的所有切片算向量。
     *
     * @return 成功写入的向量条数
     */
    @Transactional
    public int embedDocument(Long tenantId, Long userId, Long agentId, Long documentId) {
        KnowledgeDocument document = documentMapper.findOwned(tenantId, documentId);
        if (document == null) {
            log.info("文档已不存在，跳过向量化 tenantId={} documentId={}", tenantId, documentId);
            return 0;
        }
        if (KnowledgeDocument.STATUS_DELETED.equals(document.getStatus())) {
            log.info("文档已删除，跳过向量化 documentId={}", documentId);
            return 0;
        }
        List<KnowledgeChunk> chunks = chunkMapper.listByDocument(tenantId, documentId);
        if (chunks == null || chunks.isEmpty()) {
            log.warn("文档没有切片，跳过向量化 documentId={}", documentId);
            return 0;
        }

        // 幂等：重投时旧向量还在，先物理删（软删会撞 ux_knowledge_embedding_chunk）。
        embeddingMapper.hardDeleteByDocument(tenantId, documentId);

        int written = 0;
        for (int from = 0; from < chunks.size(); from += BATCH_SIZE) {
            int to = Math.min(from + BATCH_SIZE, chunks.size());
            List<KnowledgeChunk> batch = chunks.subList(from, to);
            for (KnowledgeChunk chunk : batch) {
                writeOne(tenantId, userId, agentId, chunk);
                written++;
            }
        }
        log.info("文档向量化完成 documentId={} vectors={}", documentId, written);
        return written;
    }

    private void writeOne(Long tenantId, Long userId, Long agentId, KnowledgeChunk chunk) {
        String content = chunk.getContent();
        if (content == null || content.isBlank()) {
            return;
        }
        // MemoryVectorizer.embed 在无 embedding 上游时抛 1509，这里不吞——
        // 让 WorkerRuntime 走重试与死信，任务状态会如实反映「向量化没做成」。
        MemoryVectorizer.Embedded embedded = vectorizer.embed(tenantId, userId, agentId, content);

        KnowledgeEmbeddingMapper.EmbeddingRow row = new KnowledgeEmbeddingMapper.EmbeddingRow();
        row.setTenantId(tenantId);
        row.setSpaceId(chunk.getSpaceId());
        row.setDocumentId(chunk.getDocumentId());
        row.setChunkId(chunk.getId());
        row.setEmbedding(toVectorLiteral(embedded.vector()));
        row.setEmbeddingModel(embedded.modelCode());
        row.setDim(embedded.vector().length);
        embeddingMapper.insert(row);
    }

    /** {@code [0.1,0.2,...]} 形态，供 {@code CAST(... AS halfvec)}。 */
    static String toVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 12);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }
}
