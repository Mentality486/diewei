package com.diewei.worker.job.handler;

import com.diewei.application.chat.JsonSupport;
import com.diewei.application.chat.ModelRouteResolver;
import com.diewei.application.knowledge.DocumentEmbeddingService;
import com.diewei.application.memory.MemoryVectorizer;
import com.diewei.application.usage.ModelUsageRecorder;
import com.diewei.common.api.BizException;
import com.diewei.common.enums.JobType;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.domain.memory.entity.AgentMemory;
import com.diewei.domain.memory.entity.MemoryVersion;
import com.diewei.domain.memory.mapper.AgentMemoryMapper;
import com.diewei.domain.memory.mapper.MemoryVersionMapper;
import com.diewei.domain.system.entity.AsyncJob;
import com.diewei.domain.system.mapper.AsyncJobMapper;
import com.diewei.worker.job.JobEnvelope;
import com.diewei.worker.job.JobHandler;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 记忆向量化（{@code EMBEDDING}，{@code payload.target=MEMORY}）。
 *
 * <p><b>为什么单独一个处理器</b>：{@code ck_async_job_type} 只有 10 个取值，
 * 向量化只有 {@code EMBEDDING} 一个位置（V5:91），知识库切片与记忆正文共流。
 * 用 payload 里的 {@code target} 区分：{@code MEMORY} 归本类，其它（如
 * {@code KNOWLEDGE_CHUNK}）留给第 7 批。
 *
 * <p><b>为什么向量化必须异步</b>：它是唯一一个「失败不影响业务」的步骤——
 * 记忆本体已经落库，向量没算出来只是检索不到，用户还能编辑、确认、删除。
 * 同步做会让 {@code POST /memories} 的响应时间取决于上游 embedding 服务的
 * 抖动（本机 3425 网关 40ms，公网可能 2 秒）。
 *
 * <p><b>幂等</b>：按 {@code async_job.id} 查状态，终态直接返回。
 * 向量化本身也是幂等的（同一个正文算两遍得到同一个向量，覆盖写）。
 *
 * <p><b>上游没有 embedding 模型时怎么办</b>：本机 3425 网关实测无 embedding
 * （{@code POST /v1/embeddings} 返 404 / 500），此时
 * {@link MemoryVectorizer#embed} 会抛 1509。本处理器把 1509 当作
 * <b>可重试失败</b>：抛出去让分派器记一次失败，{@code async_job.attempts}
 * 涨到 {@code max_attempts} 后进死信。不吞、不假装成功——
 * 「记忆列表里看着有，搜却搜不到」比报错难查得多。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryEmbeddingJobHandler implements JobHandler {

    /** payload 里 {@code target} 取该值表示「记忆正文」（与第 7 批的知识库切片区分）。 */
    public static final String TARGET_MEMORY = "MEMORY";

    /**
     * payload 里 {@code target} 取该值表示「知识库切片」。
     *
     * <p>{@code ck_async_job_type} 只有 10 个取值、向量化只占 {@code EMBEDDING}
     * 一个（V5:91），记忆正文与文档切片必然共流。分派靠 payload 的
     * {@code target}：{@code MEMORY} 走记忆那一路，{@code CHUNK} 走知识库那一路。
     * 把这个判断放在同一个类里而不是再注册一个 {@code EMBEDDING} 处理器，
     * 是因为 {@code JobDispatcher} 构造期会因重复 {@code jobType} 直接启动失败。
     */
    public static final String TARGET_CHUNK = "CHUNK";

    private final AsyncJobMapper jobMapper;
    private final AgentMemoryMapper memoryMapper;
    private final MemoryVersionMapper versionMapper;
    private final MemoryVectorizer vectorizer;
    private final ModelRouteResolver routeResolver;
    private final ModelUsageRecorder usageRecorder;
    private final DocumentEmbeddingService documentEmbeddingService;

    @Override
    public String jobType() {
        return JobType.EMBEDDING.name();
    }

    @Override
    public void handle(JobEnvelope envelope) throws Exception {
        // 先取任务行：载荷真相源在 async_job.payload，Stream 字段只带着
        // jobType/jobId/tenantId（见 RedisJobQueue）。第一版从 Stream 字段读 payload
        // 永远拿到 null，任务全部被判「非记忆向量化」跳过（端到端实测抓出来的）。
        Long jobId = envelope.jobId();
        AsyncJob job = jobId == null ? null : jobMapper.findById(jobId);
        if (job != null && !AsyncJob.STATUS_PENDING.equals(job.getStatus())
                && !AsyncJob.STATUS_RUNNING.equals(job.getStatus())) {
            log.debug("任务已是终态，跳过 jobId={} status={}", jobId, job.getStatus());
            return;
        }

        JsonNode payload = readPayload(job, envelope);
        String target = text(payload, "target");
        if (target == null) {
            target = envelope.fields().get("target");
        }
        if (TARGET_CHUNK.equals(target)) {
            handleChunk(payload, envelope);
            return;
        }
        if (!TARGET_MEMORY.equals(target)) {
            // 既不是 MEMORY 也不是 CHUNK：生产者写错了载荷。记一条 warn 让任务
            // 正常收尾即可——反复重投只会产生同样一条 warn，而抛异常会把它
            // 送进死信，让运维去查一个「其实没有数据损失」的问题。
            log.warn("未知的向量化 target，跳过：{} target={}", envelope.describe(), target);
            return;
        }

        Long tenantId = optionalLong(payload, "tenantId");
        if (tenantId == null) {
            tenantId = parseLong(envelope.fields().get("tenantId"));
        }
        Long memoryId = optionalLong(payload, "memoryId");
        if (tenantId == null || memoryId == null) {
            throw new IllegalArgumentException(
                    "EMBEDDING(MEMORY) 载荷缺少 tenantId/memoryId（库与 Stream 都没有）："
                            + envelope.describe());
        }
        // 用户 id 只为记账（model_usage.user_id）而取，缺失不算错误：
        // async_job 表本身没有 user_id 列（V5:74-84），所以只能从载荷里带。
        Long userId = optionalLong(payload, "userId");

        AgentMemory memory = memoryMapper.findOwned(memoryId, tenantId);
        if (memory == null) {
            // 记忆已被删除：任务没有意义，正常结束（不投死信）。
            log.info("记忆已不存在，跳过向量化 memoryId={} tenantId={}", memoryId, tenantId);
            return;
        }
        if (!memory.injectable()) {
            // 待确认 / 已拒绝 / 已删除的记忆不生成向量：检索引擎不该看见它们
            // （searchByVector 也会过滤，但没必要为不会命中的行付上游费用）。
            log.info("记忆不可注入，跳过向量化 memoryId={} factStatus={} confirm={}",
                    memoryId, memory.getFactStatus(), memory.getConfirmationStatus());
            return;
        }

        long startedAt = System.nanoTime();
        MemoryVectorizer.Embedded embedded;
        try {
            embedded = vectorizer.embed(tenantId, userId, memory.getAgentId(), memory.getMemoryContent());
        } catch (BizException e) {
            // 1509 等业务异常：原样抛出，让分派器按失败处理（attempts+1，到上限进死信）。
            // 不在这里 catch 后 return——那会把「上游不可用」记成「成功」。
            throw e;
        }

        int updated = memoryMapper.updateEmbedding(memoryId, tenantId,
                toVectorLiteral(embedded.vector()), embedded.modelCode());
        if (updated == 0) {
            // 并发：另一个任务刚好把它删了/改了。不是错误，不重试。
            log.info("向量写入时记忆已变更，jobId={} memoryId={}", jobId, memoryId);
            return;
        }

        // 向量化也要记账：embedding 是按 token 计费的，而且这里是平台代付
        // （记忆抽取是平台能力，不是用户主动发起的对话）。
        int latencyMs = (int) ((System.nanoTime() - startedAt) / 1_000_000L);
        usageRecorder.record(tenantId, userId, memory.getAgentId(), null, null,
                routeFor(tenantId, userId, memory.getAgentId()),
                "EMBEDDING", ModelUsageRecorder.MODE_PLATFORM, null, true, latencyMs, true, null);

        log.debug("记忆向量化完成 memoryId={} model={} dim={} latencyMs={}",
                memoryId, embedded.modelCode(), embedded.vector().length, latencyMs);
    }

    /**
     * 知识库切片那一路的向量化。
     *
     * <p>与记忆那一路的区别只有一个：身份来源不同。记忆的载荷带
     * {@code memoryId} 与 {@code userId}，文档的载荷带
     * {@code documentId} 与 {@code spaceId}。业务全在
     * {@link DocumentEmbeddingService} 里（那里要读块、批量算向量、逐条写
     * {@code knowledge_embedding}），本方法只负责把载荷搬过去。
     *
     * <p>{@code userId} 缺失是允许的：文档可能在后台被批量处理（第 9 批），
     * 那时没有「发起用户」。记账允许 user_id 为空，向量化本身也不需要它。
     */
    private void handleChunk(JsonNode payload, JobEnvelope envelope) {
        Long tenantId = optionalLong(payload, "tenantId");
        if (tenantId == null) {
            tenantId = parseLong(envelope.fields().get("tenantId"));
        }
        Long documentId = optionalLong(payload, "documentId");
        if (tenantId == null || documentId == null) {
            throw new IllegalArgumentException(
                    "EMBEDDING(CHUNK) 载荷缺少 tenantId/documentId（库与 Stream 都没有）："
                            + envelope.describe());
        }
        Long userId = optionalLong(payload, "userId");
        Long agentId = optionalLong(payload, "agentId");

        int vectors = documentEmbeddingService.embedDocument(tenantId, userId, agentId, documentId);
        log.debug("文档切片向量化完成 documentId={} vectors={}", documentId, vectors);
    }

    /**
     * 取一次路由，仅用于记账时带上 {@code model_id}。
     *
     * <p>失败返回 {@code null}：记账是旁路，不该因为「解析不到路由」让已经
     * 成功的向量化变成失败。{@code ModelUsageRecorder} 允许 {@code route} 为 null。
     */
    private com.diewei.gateway.route.ModelRoute routeFor(Long tenantId, Long userId, Long agentId) {
        try {
            return routeResolver.resolveForPurpose(tenantId, userId, agentId,
                    AgentModelConfig.PURPOSE_EMBEDDING, null);
        } catch (RuntimeException e) {
            log.debug("解析 embedding 路由失败（不影响向量化本身）：{}", e.getMessage());
            return null;
        }
    }

    /** 先取库里的 payload，缺了再退回 Stream 字段里的 payload 副本（兼容手工 XADD）。 */
    private static JsonNode readPayload(AsyncJob job, JobEnvelope envelope) {
        JsonNode node = job == null ? null : JsonSupport.readTree(job.getPayload());
        if (node == null) {
            node = JsonSupport.readTree(envelope.fields().get("payload"));
        }
        return node == null ? JsonSupport.readTree("{}") : node;
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    /** 可选数值字段：载荷里没有或不是数字都返回 null（记账用，不该因此失败）。 */
    private static Long optionalLong(JsonNode node, String field) {
        String raw = text(node, field);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 从 Stream 字段解析数字（手工 XADD 兜底），非法返回 null 而非抛错。 */
    private static Long parseLong(String raw) {
        if (raw == null || raw.isBlank() || "null".equals(raw.trim())) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** {@code [0.1,0.2,...]} —— 交给 PG 的 {@code CAST(... AS halfvec)}。 */
    static String toVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 8 + 2);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        sb.append(']');
        return sb.toString();
    }

    /** 写一条版本（向量重建时也记一笔，让「这条记忆变过几次」可追溯）。 */
    @SuppressWarnings("unused")
    private void writeVersion(Long tenantId, AgentMemory memory, String changeType) {
        Integer max = versionMapper.maxVersionNo(memory.getId(), tenantId);
        int next = max == null ? 1 : max + 1;
        MemoryVersion version = new MemoryVersion();
        version.setTenantId(tenantId);
        version.setMemoryId(memory.getId());
        version.setVersionNo(next);
        version.setContentSnapshot(memory.getMemoryContent());
        version.setConfidence(memory.getConfidence() == null ? BigDecimal.ONE : memory.getConfidence());
        version.setChangeType(changeType);
        version.setChangedBy(null);
        version.setChangeReason("向量重建");
        version.setCreatedAt(Instant.now());
        versionMapper.insert(version);
    }
}
