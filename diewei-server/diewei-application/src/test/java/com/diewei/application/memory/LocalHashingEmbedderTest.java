package com.diewei.application.memory;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 本地哈希向量器规则测试。
 *
 * <p>断言的是「可用性契约」：维度对齐 1536、确定性、归一化、以及
 * 「共享字面越多的文本越接近」这一最基本的排序性质——**不**断言语义理解，
 * 因为它本来就不是语义模型（见 {@link LocalHashingEmbedder} 类注释）。
 */
class LocalHashingEmbedderTest {

    @Test
    void 维度必须是1536且已归一化() {
        float[] v = LocalHashingEmbedder.embed("迭未是一个个人 AI Agent SaaS 平台");
        assertThat(v).hasSize(1536);
        double norm = 0;
        for (float x : v) {
            norm += (double) x * x;
        }
        assertThat(Math.sqrt(norm)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-3));
    }

    @Test
    void 同样文本得到同样向量() {
        float[] a = LocalHashingEmbedder.embed("知识库语义检索");
        float[] b = LocalHashingEmbedder.embed("知识库语义检索");
        assertThat(a).containsExactly(b);
    }

    @Test
    void 空文本返回全零向量() {
        float[] v = LocalHashingEmbedder.embed("   ");
        for (float x : v) {
            assertThat(x).isZero();
        }
    }

    @Test
    void 字面相近的文本相似度高于不相关文本() {
        float[] base = LocalHashingEmbedder.embed("向量检索的实现与调优");
        float[] related = LocalHashingEmbedder.embed("向量检索的实现细节");
        float[] unrelated = LocalHashingEmbedder.embed("天气预报明天有雨");
        assertThat(cosine(base, related)).isGreaterThan(cosine(base, unrelated));
    }

    @Test
    void 英文词按整词切分且大小写不敏感() {
        float[] a = LocalHashingEmbedder.embed("PostgreSQL pgvector");
        float[] b = LocalHashingEmbedder.embed("postgresql PGVECTOR");
        assertThat(cosine(a, b)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-4));
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            na += (double) a[i] * a[i];
            nb += (double) b[i] * b[i];
        }
        if (na == 0 || nb == 0) {
            return 0;
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }
}
