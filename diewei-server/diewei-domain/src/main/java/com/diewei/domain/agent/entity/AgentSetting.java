package com.diewei.domain.agent.entity;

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
 * Agent 行为参数（{@code agent_setting}，V2__agent_and_conversation.sql:132）。
 *
 * <p><b>模型选择不在这张表</b>，在 {@code agent_model_config}（表注释原文）。
 * 分开的理由：行为参数（温度、历史条数）与「用哪个模型」的生命周期不同——
 * 换模型是运维动作、改温度是用户动作，混一张表会让改温度时连带重写模型行。
 *
 * <p>三个 CHECK 与契约/常量必须同步：{@code temperature ∈ [0,2]}、
 * {@code max_output_tokens ∈ [64,32768]}、{@code history_message_limit ∈ [1,200]}。
 * 应用层要在写库前校验，否则违反 CHECK 会抛
 * {@code DataIntegrityViolationException}（500），而契约要的是 400。
 */
@Getter
@Setter
@TableName("agent_setting")
public class AgentSetting {

    public static final BigDecimal DEFAULT_TEMPERATURE = new BigDecimal("0.70");

    public static final int DEFAULT_MAX_OUTPUT_TOKENS = 2048;

    public static final int DEFAULT_HISTORY_MESSAGE_LIMIT = 20;

    @TableId
    private Long id;

    private Long tenantId;

    private Long agentId;

    private BigDecimal temperature;

    private Integer maxOutputTokens;

    private Integer historyMessageLimit;

    private Boolean memoryEnabled;

    private Boolean knowledgeEnabled;

    private Boolean autoTtsEnabled;

    /** 用户自定义补充指令，注入 persona 之后、behavior_rules 之前。 */
    private String extraPrompt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
