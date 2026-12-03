package com.diewei.common.enums;

/**
 * 额度类型。取值与 {@code quota_account.quota_type} / {@code quota_transaction.quota_type}
 * 的 CHECK 约束严格一致。
 */
public enum QuotaType {

    /** Token 额度（对话、摘要、记忆提取共用）。 */
    TOKEN,

    /** 存储额度（附件与知识库文档）。 */
    STORAGE,

    /** 调用次数额度（ASR/TTS/图片等按次计费）。 */
    CALL
}
