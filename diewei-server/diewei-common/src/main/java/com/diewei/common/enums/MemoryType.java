package com.diewei.common.enums;

/**
 * 记忆类型。取值与 {@code agent_memory.memory_type} 的 {@code ck_memory_type} 约束严格一致。
 */
public enum MemoryType {

    /** 基础档案：称呼、职业、所在地等稳定信息。 */
    BASIC_PROFILE,

    /** 偏好：喜欢/讨厌、风格偏好。 */
    PREFERENCE,

    /** 重要事实：客观且长期有效。 */
    IMPORTANT_FACT,

    /** 关系：与他人的关系及其称呼。 */
    RELATIONSHIP,

    /** 目标：想做/正在做的事。 */
    GOAL,

    /** 习惯：周期性行为。 */
    HABIT,

    /** 边界：不希望被提及或触碰的话题。 */
    BOUNDARY,

    /** 事件：某时发生的具体事。 */
    EVENT
}
