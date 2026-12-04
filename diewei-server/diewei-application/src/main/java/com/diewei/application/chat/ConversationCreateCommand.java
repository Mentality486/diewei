package com.diewei.application.chat;

/**
 * 创建会话命令。
 *
 * @param agentId 目标 Agent，必须属于当前用户且未归档
 * @param title   可空，空则用「新对话」
 */
public record ConversationCreateCommand(Long agentId, String title) {
}
