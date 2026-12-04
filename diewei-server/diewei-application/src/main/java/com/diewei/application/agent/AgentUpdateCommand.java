package com.diewei.application.agent;

/**
 * 改 Agent 基本信息的入参（来自 {@code AgentUpdateRequest}，api_schemas.py:453）。
 *
 * <p>契约说 PATCH 只改「名字 / 头像 / 简介」，人格走 PUT /persona。
 *
 * <p>{@code avatarMediaId} 用 {@link com.diewei.common.api.PatchField} 承载：
 * 契约标它 nullable，且「清空头像」是合法操作——用普通 {@code Long} 无法区分
 * 「不传」与「传 null 表示清空」。这正是 D-059 定下的三态语义。
 *
 * <p>{@code name} 与 {@code shortIntro} 用普通 {@code String}：「清空名字」不成立
 * （名字有 CHECK 级别的非空要求），而「清空简介」用空串表达即可，不需要三态。
 */
public record AgentUpdateCommand(
        String name,
        com.diewei.common.api.PatchField<Long> avatarMediaId,
        String shortIntro) {
}
