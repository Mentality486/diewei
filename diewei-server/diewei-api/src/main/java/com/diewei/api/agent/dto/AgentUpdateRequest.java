package com.diewei.api.agent.dto;

import com.diewei.common.api.PatchField;
import jakarta.validation.constraints.Size;

/**
 * 改 Agent 基本信息（契约 {@code AgentUpdateRequest}，api_schemas.py:453）。
 *
 * <p>{@code avatarMediaId} 用 {@link PatchField} 承载三态：不传=不改、
 * 传 null=清空头像、传值=换头像（D-059）。
 *
 * <p>{@code name} / {@code shortIntro} 不用三态：「清空名字」不成立，
 * 「清空简介」用空串表达即可。
 */
public record AgentUpdateRequest(
        @Size(min = 1, max = 32, message = "Agent 名称长度需在 1~32 之间")
        String name,

        PatchField<Long> avatarMediaId,

        @Size(max = 200, message = "简介不能超过 200 个字符")
        String shortIntro) {
}
