package com.diewei.common.enums;

/**
 * 模型用途。取值与 {@code agent_model_config.purpose} / {@code model_usage.purpose}
 * 的 CHECK 约束严格一致。
 *
 * <p>为什么一个 Agent 要按用途分别绑模型：对话用大模型、嵌入用小模型、摘要用便宜模型，
 * 全部绑同一个会显著抬高成本（AGENTS §1 之外的工程取舍，见 DECISION_LOG D-024）。
 */
public enum ModelPurpose {

    /** 对话主链路。 */
    CHAT,

    /** 向量化。 */
    EMBEDDING,

    /** 会话摘要。 */
    SUMMARY,

    /** 记忆提取。 */
    MEMORY_EXTRACT,

    /** 语音转文字。 */
    ASR,

    /** 文字转语音。 */
    TTS
}
