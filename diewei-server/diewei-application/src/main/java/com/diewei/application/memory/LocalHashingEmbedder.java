package com.diewei.application.memory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 本地哈希向量器（无外部依赖的 embedding 兜底）。
 *
 * <p><b>为什么需要它</b>：本机演示环境的模型网关（{@code 127.0.0.1:3425}）只有对话模型，
 * 没有 embedding 模型——{@code POST /v1/embeddings} 对任何模型都返回 404/500。
 * 结果是知识库检索与记忆向量化稳定抛 {@code 1509}，整条向量链路（pgvector 写入、
 * 余弦召回、融合排序）在本环境一次都跑不通。
 *
 * <p><b>它是什么、不是什么（务必读）</b>：这是基于**字符 n-gram 哈希**的确定性向量，
 * 不是神经网络语义模型。它能工作是因为：
 * <ul>
 *   <li>同样的文本永远得到同一个向量（可复现，跨进程稳定）；</li>
 *   <li>共享字词越多的文本，余弦相似度越高——对中文按字二元组（bigram）切分后，
 *       「字面相近」与「语义相近」在多数查询里高度重叠；</li>
 *   <li>输出 1536 维、L2 归一化，与 {@code agent_memory.embedding halfvec(1536)} 对齐，
 *       pgvector 的余弦距离可以直接用。</li>
 * </ul>
 * 但它**理解不了同义词与改写**（「电脑」与「计算机」不会接近）。因此它只作为
 * 「没有真实 embedding 上游时让功能可跑通」的降级手段，由
 * {@code diewei.embedding.local-fallback} 显式开关控制（默认关），
 * 且写入的 {@code embedding_model} 列会标成 {@link #MODEL_CODE}，事后可区分、
 * 换真实模型后可重算。禁止把它当作「语义检索已实现」来宣称。
 */
public final class LocalHashingEmbedder {

    /** 落库到 {@code embedding_model} 的标识，用于区分「哈希向量」与真实模型向量。 */
    public static final String MODEL_CODE = "local-hashing-1536";

    /** 与 {@code agent_memory.embedding halfvec(1536)} / {@code knowledge_embedding.embedding vector(1536)} 对齐。 */
    public static final int DIMENSIONS = 1536;

    /** 超长文本只取前若干字符，避免哈希退化与耗时失控（切块本就 ≤800 字）。 */
    private static final int MAX_CHARS = 8000;

    private LocalHashingEmbedder() {
    }

    /**
     * 文本 → 1536 维归一化向量。
     *
     * @param text 原文（null/空串返回全零向量，调用方应自行判空）
     */
    public static float[] embed(String text) {
        float[] vector = new float[DIMENSIONS];
        if (text == null || text.isBlank()) {
            return vector;
        }
        String normalized = text.length() > MAX_CHARS ? text.substring(0, MAX_CHARS) : text;
        for (Map.Entry<String, Double> e : termWeights(normalized).entrySet()) {
            accumulate(vector, e.getKey(), e.getValue());
        }
        normalize(vector);
        return vector;
    }

    /**
     * 抽取词项并计权。
     *
     * <p>切分规则（面向中英混排）：连续 CJK 字符 → 单字（权重 1.0）+ 相邻二元组（权重 1.6）；
     * 连续拉丁字母/数字 → 一个整词（权重 1.2，小写化）。二元组权重更高是因为
     * 「向量」「检索」这类词组比单字更能区分主题，单字只作兜底防稀疏。
     */
    static Map<String, Double> termWeights(String text) {
        Map<String, Double> weights = new HashMap<>();
        List<String> cjkRun = new ArrayList<>();
        StringBuilder latin = new StringBuilder();

        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (isCjk(ch)) {
                flushLatin(latin, weights);
                cjkRun.add(String.valueOf(ch));
            } else if (Character.isLetterOrDigit(ch)) {
                flushCjk(cjkRun, weights);
                latin.append(Character.toLowerCase(ch));
            } else {
                flushCjk(cjkRun, weights);
                flushLatin(latin, weights);
            }
        }
        flushCjk(cjkRun, weights);
        flushLatin(latin, weights);
        return weights;
    }

    private static void flushCjk(List<String> run, Map<String, Double> weights) {
        if (run.isEmpty()) {
            return;
        }
        for (int i = 0; i < run.size(); i++) {
            weights.merge("c:" + run.get(i), 1.0, Double::sum);
            if (i + 1 < run.size()) {
                weights.merge("b:" + run.get(i) + run.get(i + 1), 1.6, Double::sum);
            }
        }
        run.clear();
    }

    private static void flushLatin(StringBuilder latin, Map<String, Double> weights) {
        if (latin.length() == 0) {
            return;
        }
        weights.merge("w:" + latin, 1.2, Double::sum);
        latin.setLength(0);
    }

    private static boolean isCjk(char ch) {
        return (ch >= 0x4E00 && ch <= 0x9FFF)      // CJK 统一表意
                || (ch >= 0x3400 && ch <= 0x4DBF)  // 扩展 A
                || (ch >= 0xF900 && ch <= 0xFAFF); // 兼容表意
    }

    /** 词项 → 两个独立哈希决定「落在哪一维」+「正负号」，减少单哈希碰撞的系统性偏差。 */
    private static void accumulate(float[] vector, String term, double weight) {
        int h = term.hashCode();
        int index = Math.floorMod(h ^ (h >>> 16), DIMENSIONS);
        int sign = ((h >>> 8) & 1) == 0 ? 1 : -1;
        vector[index] += (float) (sign * Math.sqrt(weight));
    }

    private static void normalize(float[] vector) {
        double sum = 0.0;
        for (float v : vector) {
            sum += (double) v * v;
        }
        if (sum <= 0.0) {
            return;
        }
        float norm = (float) Math.sqrt(sum);
        for (int i = 0; i < vector.length; i++) {
            vector[i] /= norm;
        }
    }
}
