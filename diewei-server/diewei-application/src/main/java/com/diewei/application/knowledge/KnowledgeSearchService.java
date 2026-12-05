package com.diewei.application.knowledge;

import com.diewei.application.memory.MemoryVectorizer;
import com.diewei.common.api.BizException;
import com.diewei.common.api.CursorPage;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.knowledge.entity.KnowledgeSpace;
import com.diewei.domain.knowledge.mapper.KnowledgeChunkMapper;
import com.diewei.domain.knowledge.model.KnowledgeSearchRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识库检索（契约 {@code POST /knowledge/search}）。
 *
 * <p><b>混合检索怎么做的</b>（D-100）：向量一路取 top-K（按余弦相似度），
 * 关键词一路取 top-K（{@code content ILIKE} + 命中位置粗排），两路按
 * {@code chunk_id} 合并打分 {@code 0.7 * vectorScore + 0.3 * keywordScore}，
 * 再按融合分排序取前 {@code topK}。
 *
 * <p><b>为什么关键词权重只有 0.3</b>：本库没有中文分词器
 * （{@code zhparser}/{@code pg_jieba} 都没装），关键词一路只能做子串匹配，
 * 对「意思相近但用词不同」完全无能为力；而向量一路能处理语义。
 * 0.3 的作用是「当两段内容向量距离接近时，字面命中的排前面」，
 * 而不是让它主导排序。
 *
 * <p><b>没有向量模型时直接 1509，不降级成纯关键词</b>：这看起来不友好，
 * 但降级的结果更糟——用户会得到「搜出来一堆不相关的东西」并以为功能坏了，
 * 而不是知道「服务暂时不可用」。1509 是可重试的（{@code retryable=true}），
 * 客户端可以显示「知识库检索暂不可用，请稍后再试」。
 *
 * <p><b>为什么不做缓存</b>：检索结果随文档变化，缓存会让「刚上传的文档搜不到」，
 * 而这个现象极难排查（用户会以为上传失败了）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeSearchService {

    /** 契约 {@code KnowledgeSearchRequest.query} 的 max=500。 */
    static final int QUERY_MAX = 500;
    /** 契约 {@code KnowledgeSearchRequest.topK} 的 max=20。 */
    static final int TOP_K_MAX = 20;
    /** {@code topK} 默认值（契约默认 5）。 */
    static final int TOP_K_DEFAULT = 5;
    /** 每一路先取的候选数：取 {@code topK * 3} 给融合留出重排空间。 */
    static final int CANDIDATE_FACTOR = 3;

    /** 向量一路的权重（D-100）。 */
    static final double W_VECTOR = 0.7;
    /** 关键词一路的权重（D-100）。 */
    static final double W_KEYWORD = 0.3;

    private final KnowledgeSpaceService spaceService;
    private final KnowledgeChunkMapper chunkMapper;
    private final MemoryVectorizer vectorizer;

    /**
     * 检索。
     *
     * @param spaceId 必填：契约把 {@code spaceId} 放在请求体里且为必填，
     *                对应 AC-SEC-01「检索必须限定空间」
     * @param topK    命中数；{@code null} 或非正数用默认 5，超过 20 取 20
     */
    public CursorPage<KnowledgeViews.SearchHitView> search(Long tenantId, Long userId, Long agentId,
                                                           Long spaceId, String query, Integer topK) {
        if (spaceId == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "spaceId 不能为空");
        }
        String text = requireQuery(query);
        int k = clampTopK(topK);

        KnowledgeSpace space = spaceService.requireSpace(tenantId, spaceId);
        Long effectiveAgentId = agentId != null ? agentId : space.getAgentId();

        // 向量化失败会抛 1509（MemoryVectorizer 已把「没有可用 embedding 模型」
        // 统一转成 1509 并附人话说明）。这里刻意不 catch：检索没有向量就没有意义。
        MemoryVectorizer.Embedded embedded = vectorizer.embed(tenantId, userId, effectiveAgentId, text);
        String literal = toVectorLiteral(embedded.vector());

        int candidates = Math.max(k * CANDIDATE_FACTOR, k);
        List<KnowledgeSearchRow> vectorHits = chunkMapper.searchByVector(tenantId, spaceId, literal, candidates);
        List<KnowledgeSearchRow> keywordHits = chunkMapper.searchByKeyword(tenantId, spaceId, text, candidates);

        List<KnowledgeSearchRow> fused = fuse(vectorHits, keywordHits, k);
        log.debug("知识库检索 tenantId={} spaceId={} queryLen={} vectorHits={} keywordHits={} fused={}",
                tenantId, spaceId, text.length(), vectorHits.size(), keywordHits.size(), fused.size());

        return CursorPage.last(fused.stream().map(KnowledgeViews.SearchHitView::of).toList());
    }

    /**
     * 融合两路结果。
     *
     * <p>按 {@code chunkId} 合并：同一块出现在两路里时，分数相加而不是取最大——
     * 「字面命中且语义接近」比「只是其中之一」更可信，这个差别用户感知得到
     * （搜专有名词时，两路都命中的那一块才是他要的）。
     *
     * <p>只在一路里出现的块，另一路按 0 计。这不是惩罚：0.7 与 0.3 的权重
     * 本身已经表达了「向量为主」。
     */
    static List<KnowledgeSearchRow> fuse(List<KnowledgeSearchRow> vectorHits,
                                         List<KnowledgeSearchRow> keywordHits,
                                         int k) {
        Map<Long, Scored> merged = new LinkedHashMap<>();

        for (KnowledgeSearchRow row : vectorHits) {
            if (row.getChunkId() == null) {
                continue;
            }
            merged.computeIfAbsent(row.getChunkId(), id -> new Scored(row))
                    .vector = scoreOf(row);
        }
        for (KnowledgeSearchRow row : keywordHits) {
            if (row.getChunkId() == null) {
                continue;
            }
            merged.computeIfAbsent(row.getChunkId(), id -> new Scored(row))
                    .keyword = scoreOf(row);
        }

        List<Scored> scored = new ArrayList<>(merged.values());
        for (Scored s : scored) {
            s.total = W_VECTOR * s.vector + W_KEYWORD * s.keyword;
        }
        scored.sort((a, b) -> Double.compare(b.total, a.total));

        List<KnowledgeSearchRow> out = new ArrayList<>(Math.min(k, scored.size()));
        for (int i = 0; i < scored.size() && i < k; i++) {
            Scored s = scored.get(i);
            // 把融合分写回投影：契约的 score 是「相关性」，应该是融合后的值，
            // 只给向量分会让客户端看到「关键词精确命中却排在后面」的错乱数字。
            out.add(withScore(s.row, s.total));
        }
        return out;
    }

    /**
     * 复制一行投影并替换分数。
     *
     * <p>不复用原对象是因为同一个 {@link KnowledgeSearchRow} 可能同时被
     * 向量命中与关键词命中引用两次，改它的 {@code score} 会让另一路
     * 拿到被污染的值（{@code fuse} 的两路以同一实例出现在两个列表里是常态）。
     */
    private static KnowledgeSearchRow withScore(KnowledgeSearchRow row, double score) {
        KnowledgeSearchRow copy = new KnowledgeSearchRow();
        copy.setChunkId(row.getChunkId());
        copy.setDocumentId(row.getDocumentId());
        copy.setDocumentName(row.getDocumentName());
        copy.setContent(row.getContent());
        copy.setPageFrom(row.getPageFrom());
        copy.setPageTo(row.getPageTo());
        copy.setHeadingPath(row.getHeadingPath());
        copy.setScore(score);
        return copy;
    }

    private static double scoreOf(KnowledgeSearchRow row) {
        Double score = row.getScore();
        if (score == null || score.isNaN()) {
            return 0.0;
        }
        // 余弦相似度理论上可能略超 1（浮点误差）或为负（完全相反）。
        // 夹到 [0,1] 再参与加权，否则负分会把融合结果压成负数，
        // 客户端按百分比显示时会出现「-3% 相关」。
        return Math.max(0.0, Math.min(1.0, score));
    }

    private static String requireQuery(String query) {
        if (query == null || query.isBlank()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "检索内容不能为空");
        }
        String trimmed = query.trim();
        if (trimmed.length() > QUERY_MAX) {
            throw new BizException(ErrorCode.INVALID_PARAM, "检索内容不能超过 " + QUERY_MAX + " 个字符");
        }
        return trimmed;
    }

    private static int clampTopK(Integer topK) {
        if (topK == null || topK <= 0) {
            return TOP_K_DEFAULT;
        }
        return Math.min(topK, TOP_K_MAX);
    }

    /** float[] → pgvector 文本字面量 {@code [0.1,0.2,...]}。 */
    static String toVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 10).append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }

    /** 融合过程中的可变累加器。 */
    private static final class Scored {
        private final KnowledgeSearchRow row;
        private double vector;
        private double keyword;
        private double total;

        private Scored(KnowledgeSearchRow row) {
            this.row = row;
        }
    }
}
