package com.diewei.domain.agent.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 成长档案（{@code agent_growth_profile}，V2__agent_and_conversation.sql:107）。
 *
 * <p><b>刻意没有等级 / 经验值 / 亲密度字段</b>——表注释原文「仅有统计与摘要，
 * 无等级/经验/亲密度（C6，品牌红线）」。任何「养成感」的设计都必须先改这条，
 * 而改它等于改产品边界，需用户书面确认（AGENTS.md §5 第 9 条）。
 *
 * <p>{@code familiarTopics} 在库里是 {@code [{"topic":"后端架构","weight":12}]}
 * 这样的对象数组，而契约 {@code GrowthDto.familiarTopics} 是 {@code string[]}。
 * 映射在应用层做（取 {@code topic} 字段），本实体保持库里的形状不动——
 * {@code weight} 是排序依据，丢了它顺序就没来源。
 */
@Getter
@Setter
@TableName(value = "agent_growth_profile", autoResultMap = true)
public class AgentGrowthProfile {

    @TableId
    private Long id;

    private Long tenantId;

    private Long agentId;

    /** 累计互动轮次。 */
    private Long interactionCount;

    private Integer memoryCount;

    private Integer knowledgeDocCount;

    /** jsonb 数组文本，元素形如 {@code {"topic":"...","weight":N}}。 */
    @TableField(typeHandler = com.diewei.domain.system.typehandler.JsonbStringTypeHandler.class)
    private String familiarTopics;

    /** 异步任务周期生成的成长叙述，纯展示用途。 */
    private String growthSummary;

    private Instant lastUpdatedAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /**
     * 是否已经「开始成长」。
     *
     * <p>契约 1207 {@code GROWTH_NOT_AVAILABLE} 的定义是「首次对话前不返回成长档案」。
     * 判定依据是 {@code interaction_count > 0}：比 {@code last_updated_at} 可靠，
     * 后者依赖异步任务跑过，而互动计数在对话落库时同步累加。
     */
    public boolean hasStarted() {
        return interactionCount != null && interactionCount > 0;
    }
}
