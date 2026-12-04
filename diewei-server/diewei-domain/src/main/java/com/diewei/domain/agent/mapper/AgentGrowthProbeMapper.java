package com.diewei.domain.agent.mapper;

import lombok.Data;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 成长档案的<b>实时聚合</b>查询（第 5 批补，针对第 3 批遗留④⑥）。
 *
 * <p><b>为什么读取不再依赖 {@code agent_growth_profile} 的计数列</b>：
 * {@code V2__agent_and_conversation.sql} 建了 {@code interaction_count} /
 * {@code memory_count} / {@code knowledge_doc_count} / {@code familiar_topics}，
 * 但 {@code V5__system_and_triggers.sql} 里<b>没有任何触发器</b>维护它们，
 * 应用层也从来没有写入方——于是 {@code GET /agents/{id}/growth} 永远返回
 * 「完成首次对话后即可查看成长档案」（1207），即使这个 Agent 已经聊了很多轮。
 * 这不是「功能未做」，是<b>数据永远为空</b>。
 *
 * <p>两条修法：①给对话/记忆/知识库各批次加写入方；②读取时从源表实时聚合。
 * 选②，理由是：计数是纯派生量，源表（{@code message} / {@code agent_memory} /
 * {@code knowledge_document}）才是真相；任何「写入方」都会在并发、重试、
 * 软删、回滚下偏离真相，需要再加对账任务去修。派生量实时算，慢一点但永远对。
 * 那些列保留为「异步任务缓存」，不再作为读取依据。
 *
 * <p><b>为什么不继承 {@code BaseMapper}</b>：这里没有任何实体读写需求，
 * 只要几个 {@code COUNT}。继承 {@code BaseMapper} 会带进一整套按主键的
 * CRUD，而 {@code agent_growth_profile} 的主键是行级 id，用不上。
 */
@Mapper
public interface AgentGrowthProbeMapper {

    /**
     * 已完成的助手消息数 = 「交互轮次」。
     *
     * <p>只数 {@code role='ASSISTANT' AND status='COMPLETED'}：失败或取消的
     * 回复不算一次交互，否则用户每点一次出错的发送，成长档案就涨一轮。
     */
    @Select("""
            SELECT count(*) FROM message
             WHERE tenant_id = #{tenantId}
               AND agent_id = #{agentId}
               AND role = 'ASSISTANT'
               AND status = 'COMPLETED'
               AND deleted_at IS NULL
            """)
    long countInteractions(@Param("tenantId") Long tenantId, @Param("agentId") Long agentId);

    /**
     * 生效中的长期记忆条数。
     *
     * <p>只数 {@code fact_status='ACTIVE'}：被取代（SUPERSEDED）、过期（EXPIRED）、
     * 已删（DELETED）的记忆不参与成长叙述——用户看到的「记住了你 N 件事」
     * 必须和他能在记忆列表里看到的条数一致。
     */
    @Select("""
            SELECT count(*) FROM agent_memory
             WHERE tenant_id = #{tenantId}
               AND agent_id = #{agentId}
               AND fact_status = 'ACTIVE'
               AND deleted_at IS NULL
            """)
    long countMemories(@Param("tenantId") Long tenantId, @Param("agentId") Long agentId);

    /**
     * 已索引完成的知识文档数。
     *
     * <p>必须经 {@code knowledge_space} 关联：{@code knowledge_document} 只有
     * {@code space_id}，没有 {@code agent_id}；直接按文档表数会把别的 Agent
     * 的文档算进来（同一租户下确实可能有多空间）。
     * 只数 {@code status='READY'}：还在 PARSING/INDEXING 的文档尚未可检索，
     * 算进来会让「知识库已就绪」的展示与实际能力不符。
     */
    @Select("""
            SELECT count(*) FROM knowledge_document d
              JOIN knowledge_space s
                ON s.id = d.space_id
               AND s.tenant_id = d.tenant_id
             WHERE d.tenant_id = #{tenantId}
               AND s.agent_id = #{agentId}
               AND d.status = 'READY'
               AND d.deleted_at IS NULL
               AND s.deleted_at IS NULL
            """)
    long countKnowledgeDocs(@Param("tenantId") Long tenantId, @Param("agentId") Long agentId);

    /**
     * 「熟悉的话题」——按记忆的强化次数聚合出的高频主题。
     *
     * <p>话题来源是记忆本身：{@code memory_key} 是同一槽位的稳定标识
     * （如 {@code "工作"}、{@code "技术栈"}），{@code reinforce_count} 记录
     * 它被反复提到的次数。按 {@code memory_key} 分组求和，正好得到
     * DDL 注释里那个 {@code [{"topic":"后端架构","weight":12}]} 的形状。
     *
     * <p>{@code coalesce(memory_key, memory_type)}：{@code memory_key} 允许为空
     * （{@code ux_memory_slot_active} 的条件里就有 {@code memory_key IS NOT NULL}），
     * 空键的记忆退化为按类型聚合，至少还能产出「偏好」「重要事实」这种粒度的话题，
     * 好过把它们整体丢掉。
     *
     * <p>{@code weight} 用 {@code sum(reinforce_count)} 而不是 {@code count(*)}：
     * 同一条偏好被强化 5 次，比 5 条各强化 1 次更能代表「熟悉」。
     */
    @Select("""
            SELECT coalesce(memory_key, memory_type) AS topic,
                   sum(reinforce_count)             AS weight
              FROM agent_memory
             WHERE tenant_id = #{tenantId}
               AND agent_id = #{agentId}
               AND fact_status = 'ACTIVE'
               AND deleted_at IS NULL
               AND is_sensitive = FALSE
             GROUP BY coalesce(memory_key, memory_type)
             ORDER BY sum(reinforce_count) DESC, coalesce(memory_key, memory_type)
             LIMIT #{limit}
            """)
    List<TopicWeight> topTopics(@Param("tenantId") Long tenantId,
                                @Param("agentId") Long agentId,
                                @Param("limit") int limit);

    /**
     * 一行聚合结果。
     *
     * <p>用可变 POJO 而不是 record：MyBatis 对 record 的映射依赖构造器参数名
     * 与列名的对应（需要 {@code -parameters} 编译参数），而这里在
     * {@code diewei-domain} 里，改 pom 加编译参数会影响全部模块。
     * setter 映射零配置、零风险。
     *
     * <p>{@code weight} 用 {@code Long}：PG 的 {@code sum(INTEGER)} 返回
     * {@code bigint}，映射到 {@code Integer} 在超过 21 亿时会抛异常。
     */
    @Data
    class TopicWeight {

        private String topic;

        private Long weight;
    }
}
