package com.diewei.domain.billing.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 订阅套餐（{@code subscription_plan}，V4__model_media_channel_billing.sql:527）。
 *
 * <p>平台级配置表，不按租户分组。{@code agent_limit} 是 V1 的核心闸门：
 * FREE 档为 1（C8），创建 Agent 时用它判断 1201 {@code AGENT_QUOTA_EXCEEDED}。
 *
 * <p>表注释说「运行期读缓存，不直连查表」，但本批没有配置缓存层——
 * 直接查表并接受这点开销：这是一张几十行的表、有唯一索引、且只在创建 Agent
 * 时读一次。接缓存是后续优化项，不是正确性依赖。
 */
@Getter
@Setter
@TableName("subscription_plan")
public class SubscriptionPlan {

    @TableId
    private Long id;

    private String code;

    private String name;

    private Integer tier;

    private BigDecimal priceMonthly;

    private BigDecimal priceYearly;

    private String currency;

    private Long monthlyTokenQuota;

    private Long storageQuotaBytes;

    private Integer knowledgeDocLimit;

    /** 可创建的 Agent 数上限；FREE 档为 1。 */
    private Integer agentLimit;

    /** 功能开关 JSON，如 {@code {"byok":true,"tts":false,"export":true}}。 */
    private String features;

    private String status;

    private Integer sortOrder;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /**
     * Agent 数量上限，null 或非正数时按 1 处理。
     *
     * <p>兜底成 1 而不是无限：套餐行缺配置时放行会让「限 1 个」的 V1 约束静默失效，
     * 而这类失效在生产上表现为「免费用户建了一堆 Agent」——不可逆的脏数据。
     */
    public int agentLimitOrOne() {
        return (agentLimit == null || agentLimit <= 0) ? 1 : agentLimit;
    }

    /**
     * 知识库文档数上限，null 或非正数时按 3（FREE 套餐的值）处理。
     *
     * <p>为什么兜底成 FREE 的值而不是「不限」：{@code knowledge_doc_limit}
     * 是套餐的计费边界，配置缺失时放行等于白送 PRO 权益，而拦得紧一点
     * 最坏是「升级了却传不上去」——用户会来问，我们能改；反过来没人会发现。
     */
    public int knowledgeDocLimitOrDefault() {
        return (knowledgeDocLimit == null || knowledgeDocLimit <= 0) ? 3 : knowledgeDocLimit;
    }

    /**
     * 知识库存储上限（字节），null 或非正数时按 100 MiB（FREE 套餐的值）处理。
     *
     * <p>兜底口径同上。注意这是<b>整个租户</b>的额度，不是单个空间的：
     * 一个用户的多个 Agent 共用这一份存储。
     */
    public long storageQuotaBytesOrDefault() {
        return (storageQuotaBytes == null || storageQuotaBytes <= 0)
                ? 100L * 1024 * 1024 : storageQuotaBytes;
    }
}
