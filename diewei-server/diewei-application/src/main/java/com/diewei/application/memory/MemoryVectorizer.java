package com.diewei.application.memory;

import com.diewei.application.chat.ModelRouteResolver;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.gateway.ModelGateway;
import com.diewei.gateway.provider.ModelProviderAdapter;
import com.diewei.gateway.route.ModelRoute;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 记忆向量化：文本 → 1536 维向量。
 *
 * <p><b>为什么单独一个类</b>：向量化的模型不是对话模型（用途 {@code EMBEDDING}），
 * 路由走 {@code agent_model_config} 里 EMBEDDING 那条配置，失败码是 {@code 1509}
 * 而不是 {@code 1604/1606}。把它塞进 {@link MemoryService} 会让「对话模型配错了」
 * 和「向量模型配错了」在日志里长得一样。
 *
 * <p><b>维度必须自己校验</b>：{@code agent_memory.embedding} 是
 * {@code halfvec(1536)}（V3:63）。上游若返回别的维度，PG 会在 {@code CAST} 时
 * 报「expected 1536 dimensions, not N」——那个错误在 MyBatis 层被包成一串
 * {@code SQLException}，看不出是维度问题。这里先判，给一句人话。
 *
 * <p><b>本机环境的已知事实</b>：开发用的本地上游网关没有可用的 embedding 模型
 * （{@code POST /v1/embeddings} 对 {@code text-embedding-3-small} 返 404、
 * 对对话模型返 500「embedding model not found」），因此向量化与语义检索
 * 在本环境只能验证「失败路径是否正确」，不能验证「检索质量」。
 * 这一条按 AGENTS §5 禁令 10 标注为待验证（TBD-07）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryVectorizer {

    /** 与 {@code agent_memory.embedding halfvec(1536)} 对齐。 */
    static final int DIMENSIONS = 1536;

    private final ModelRouteResolver routeResolver;
    private final ModelGateway modelGateway;

    /**
     * 无真实向量上游时是否允许用本地哈希向量兜底（{@link LocalHashingEmbedder}）。
     *
     * <p>默认关：哈希向量不是语义模型，静默替代会让人误以为「语义检索已实现」。
     * 演示/离线环境显式打开（{@code DIEWEI_EMBEDDING_LOCAL_FALLBACK=true}），
     * 让向量写入、pgvector 召回与融合排序这些链路能真实跑通；写入的
     * {@code embedding_model} 会标 {@code local-hashing-1536}，可事后区分与重算。
     */
    @Value("${diewei.embedding.local-fallback:false}")
    private boolean localFallback;

    /**
     * 向量化结果：向量 + 实际用的模型。
     *
     * <p>把 {@code modelCode} 一起带出来是因为 {@code agent_memory.embedding_model}
     * 那一列要记「这条向量是谁算的」——换过模型之后，旧向量与新向量不可比，
     * 检索时要能看出来。
     */
    public record Embedded(String modelCode, float[] vector) {
    }

    /**
     * 把一段文本向量化。
     *
     * @throws BizException 无法路由到 embedding 模型、上游失败、或返回维度不符时
     */
    public Embedded embed(Long tenantId, Long userId, Long agentId, String text) {
        ModelRoute route;
        try {
            route = routeResolver.resolveForPurpose(tenantId, userId, agentId,
                    AgentModelConfig.PURPOSE_EMBEDDING, null);
        } catch (BizException e) {
            if (localFallback) {
                log.warn("无可用 embedding 模型，使用本地哈希向量兜底（非语义模型）：{}", e.displayMessage());
                return fallbackEmbedded(text);
            }
            // 1604「没有可用的 embedding 模型」在语义上是「这个能力当前不可用」，
            // 对用户应该报 1509（可重试的服务不可用），而不是让他去改模型配置
            throw new BizException(ErrorCode.EMBEDDING_FAILED,
                    "向量服务不可用：" + e.displayMessage());
        }

        ModelProviderAdapter.EmbeddingResult result;
        try {
            result = modelGateway.embed(route,
                    new ModelProviderAdapter.EmbeddingRequest(route.upstreamName(), List.of(text)));
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            if (localFallback) {
                log.warn("向量化调用失败 model={}，使用本地哈希向量兜底：{}", route.modelCode(), e.toString());
                return fallbackEmbedded(text);
            }
            log.warn("向量化调用失败 model={}：{}", route.modelCode(), e.toString());
            throw new BizException(ErrorCode.EMBEDDING_FAILED, "向量化失败，请稍后重试");
        }

        List<float[]> vectors = result == null ? null : result.vectors();
        if (vectors == null || vectors.isEmpty() || vectors.get(0) == null) {
            if (localFallback) {
                log.warn("向量服务返回空结果，使用本地哈希向量兜底");
                return fallbackEmbedded(text);
            }
            throw new BizException(ErrorCode.EMBEDDING_FAILED, "向量服务返回了空结果");
        }
        float[] vector = vectors.get(0);
        if (vector.length != DIMENSIONS) {
            if (localFallback) {
                log.warn("向量维度不符（期望 {}，实际 {}），使用本地哈希向量兜底", DIMENSIONS, vector.length);
                return fallbackEmbedded(text);
            }
            throw new BizException(ErrorCode.EMBEDDING_FAILED,
                    "向量维度不符：期望 " + DIMENSIONS + "，实际 " + vector.length);
        }
        return new Embedded(route.modelCode(), vector);
    }

    /** 本地哈希兜底：确定性、1536 维、非语义模型；标识写进 {@code embedding_model} 以便区分。 */
    private Embedded fallbackEmbedded(String text) {
        return new Embedded(LocalHashingEmbedder.MODEL_CODE, LocalHashingEmbedder.embed(text));
    }
}
