package com.diewei.application.agent;

import java.time.Instant;
import java.util.List;

/**
 * 成长档案视图（契约 {@code GrowthDto}，api_schemas.py:504）。
 *
 * <p><b>没有等级、经验值、亲密度</b>——契约里没有，库里也没有（V2:110 表注释
 * 「仅有统计与摘要，无等级/经验/亲密度字段（C6，品牌红线）」）。这不是「还没做」，
 * 是产品边界：品牌红线明确不引入游戏化拟人。新增任何「成长值」字段都要先改
 * AGENTS.md §1 的红线，需用户书面确认。
 *
 * <p>{@code familiarTopics} 是 {@code string[]}，库里存的是
 * {@code [{"topic":"...","weight":N}]}，映射时按 {@code weight} 倒序取
 * {@code topic}，最多 10 条（契约上限）。
 */
public record GrowthView(
        Long agentId,
        long interactionCount,
        long memoryCount,
        long knowledgeDocCount,
        List<String> familiarTopics,
        String growthSummary,
        Instant lastUpdatedAt) {
}
