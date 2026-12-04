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
 * Agent 当前人格（{@code agent_persona}，V2__agent_and_conversation.sql:56）。
 *
 * <p>与 {@link AgentPersonaVersion} 的关系是「当前值」与「历史快照」：本表只保留
 * 一份最新内容（{@code ux_agent_persona_agent} 是 1:1），每次修改都把<b>旧值</b>
 * 快照进版本表再更新本表。这样读路径永远只查一张表、一个索引，不必在历史里找
 * 「最新的那条」。
 *
 * <p><b>{@code personalityTraits} / {@code behaviorRules} 在库里是 TEXT 不是 JSONB</b>
 * （V2:63、V2:66）。契约把两者描述成 {@code string[]}，所以本类的字段刻意仍是
 * {@code String}，由应用层用 Jackson 编解成 JSON 数组文本。不要试图挂
 * {@code JsonbStringTypeHandler}——那是 jsonb 列专用的，挂在 TEXT 上会让
 * {@code Types.OTHER} 绑定被 PG 拒绝。
 *
 * <p>{@code identityText} 有 CHECK 约束要求非空白，{@code greetingText} 可空。
 */
@Getter
@Setter
@TableName("agent_persona")
public class AgentPersona {

    @TableId
    private Long id;

    private Long tenantId;

    private Long agentId;

    private Integer versionNo;

    /** 身份设定，必填。注入 ContextBuilder 的 SYSTEM_IDENTITY 区块。 */
    private String identityText;

    /** JSON 数组文本，如 {@code ["沉稳","直接"]}。契约是 string[]。 */
    private String personalityTraits;

    private String backgroundStory;

    private String speakingStyle;

    /** JSON 数组文本。注入 BEHAVIOR_RULES 区块，优先级高于人格描述。 */
    private String behaviorRules;

    private String greetingText;

    /** 是否被用户手工编辑过；TRUE 时系统不再自动覆盖。 */
    private Boolean isUserEdited;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /**
     * 人格是否「实质为空」。
     *
     * <p>契约 1206 {@code PERSONA_EMPTY} 的定义是「{@code identity_text} 与
     * {@code greeting_text} 都为空」。库上 CHECK 只保证 {@code identity_text} 非空白，
     * 所以这个判定只能在应用层做，而且必须在写库<b>之前</b>做——否则报的是
     * {@code DataIntegrityViolationException}（500），而不是契约要求的 400。
     */
    public boolean isEmptyPersona() {
        return (identityText == null || identityText.isBlank())
                && (greetingText == null || greetingText.isBlank());
    }
}
