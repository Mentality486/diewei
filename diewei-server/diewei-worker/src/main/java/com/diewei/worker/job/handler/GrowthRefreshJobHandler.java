package com.diewei.worker.job.handler;

import com.diewei.common.enums.JobType;
import com.diewei.domain.agent.entity.AgentGrowthProfile;
import com.diewei.domain.agent.mapper.AgentGrowthProbeMapper;
import com.diewei.domain.agent.mapper.AgentGrowthProfileMapper;
import com.diewei.worker.job.JobEnvelope;
import com.diewei.worker.job.JobHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * 刷新 {@code agent_growth_profile} 的计数缓存（{@code GROWTH_REFRESH}）。
 *
 * <p><b>它解决什么</b>：{@code GET /agents/{id}/growth} 已经改成从源表实时聚合
 * （第 5 批，针对第 3 批遗留④⑥），所以<b>读取不依赖这张表的计数列</b>。
 * 但那些列还在，若永远不写，任何人查库都会看到「聊了 200 轮，表里 interaction_count=0」，
 * 误以为功能坏了。本处理器把它们同步成真相值，让表本身自洽。
 *
 * <p><b>为什么这是「缓存」而不是「真相」</b>：源表（{@code message} /
 * {@code agent_memory} / {@code knowledge_document}）才是真相。任何写入方
 * 都会在并发、重试、软删下偏离，所以读取永远实时算，本处理器只负责让缓存不撒谎。
 *
 * <p><b>载荷</b>：{@code {"jobId":"...","tenantId":"...","agentId":"..."}}。
 * 缺 {@code tenantId}/{@code agentId} 时直接抛异常进死信——不能猜，
 * 猜错会把别人的计数器刷成本人的。
 *
 * <p><b>幂等</b>：重算而非累加，跑 N 次结果相同。这是刻意选的形态：
 * 累加型处理器一旦重投就会把数字刷高，而 Stream 的至少一次投递保证
 * 让「重投」是常态而不是异常。
 */
@Component
public class GrowthRefreshJobHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(GrowthRefreshJobHandler.class);

    /** 与 {@code GrowthView} 的上限一致（契约说「最多 10 个」）。 */
    private static final int TOPIC_LIMIT = 10;

    private final AgentGrowthProbeMapper probeMapper;
    private final AgentGrowthProfileMapper growthProfileMapper;
    private final ObjectMapper objectMapper;

    public GrowthRefreshJobHandler(AgentGrowthProbeMapper probeMapper,
                                   AgentGrowthProfileMapper growthProfileMapper,
                                   ObjectMapper objectMapper) {
        this.probeMapper = probeMapper;
        this.growthProfileMapper = growthProfileMapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public String jobType() {
        return JobType.GROWTH_REFRESH.name();
    }

    @Override
    public void handle(JobEnvelope envelope) throws Exception {
        Long tenantId = requireLong(envelope, "tenantId");
        Long agentId = requireLong(envelope, "agentId");

        AgentGrowthProfile profile = growthProfileMapper.findByAgentId(agentId, tenantId);
        if (profile == null) {
            // Agent 已被物理删除或从未建过档案：没有可刷新的对象，正常结束。
            // 这里不抛异常——把它投死信只会让 DLQ 里堆满「已删除 Agent」的噪音。
            log.info("成长档案不存在，跳过 agentId={} tenantId={}", agentId, tenantId);
            return;
        }

        long interactions = probeMapper.countInteractions(tenantId, agentId);
        long memories = probeMapper.countMemories(tenantId, agentId);
        long docs = probeMapper.countKnowledgeDocs(tenantId, agentId);
        List<AgentGrowthProbeMapper.TopicWeight> topics =
                probeMapper.topTopics(tenantId, agentId, TOPIC_LIMIT);

        profile.setInteractionCount(interactions);
        profile.setMemoryCount(Math.toIntExact(memories));
        profile.setKnowledgeDocCount(Math.toIntExact(docs));
        profile.setFamiliarTopics(encodeTopics(topics));
        profile.setLastUpdatedAt(Instant.now());

        growthProfileMapper.updateById(profile);
        log.debug("成长档案已刷新 agentId={} interactions={} memories={} docs={} topics={}",
                agentId, interactions, memories, docs, topics.size());
    }

    /** 编码成 DDL 注释里的形状：{@code [{"topic":"后端架构","weight":12}]}。 */
    private String encodeTopics(List<AgentGrowthProbeMapper.TopicWeight> topics) throws Exception {
        ArrayNode array = objectMapper.createArrayNode();
        for (AgentGrowthProbeMapper.TopicWeight row : topics) {
            if (row == null || row.getTopic() == null || row.getTopic().isBlank()) {
                continue;
            }
            ObjectNode node = array.addObject();
            node.put("topic", row.getTopic());
            node.put("weight", row.getWeight() == null ? 0L : row.getWeight());
        }
        return objectMapper.writeValueAsString(array);
    }

    private static Long requireLong(JobEnvelope envelope, String field) {
        String raw = envelope.fields().get(field);
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(
                    "GROWTH_REFRESH 载荷缺少 " + field + "：" + envelope.describe());
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "GROWTH_REFRESH 载荷 " + field + " 不是数字：" + raw, e);
        }
    }
}
