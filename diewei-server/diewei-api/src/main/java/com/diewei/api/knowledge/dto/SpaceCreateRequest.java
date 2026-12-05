package com.diewei.api.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 创建知识空间（契约 {@code SpaceCreateRequest}）。
 *
 * <p><b>为什么 {@code agentId} 是必填的</b>：知识空间属于某个 Agent，
 * 不属于用户。用户可以有多个 Agent，每个 Agent 的知识库互不可见——
 * 这是「每个 Agent 有独立知识库」这条产品定义的最小实现。
 * 让 agentId 可选、缺失时取「默认 Agent」会埋一个坑：
 * 用户删了默认 Agent 之后所有创建请求都失败，而错误信息是「没有默认 Agent」，
 * 用户完全无法理解。要求显式传，报错也说得清。
 */
public record SpaceCreateRequest(
        @NotNull(message = "agentId 不能为空")
        Long agentId,

        @NotBlank(message = "name 不能为空")
        @Size(max = 64, message = "name 最多 64 字")
        String name,

        @Size(max = 500, message = "description 最多 500 字")
        String description) {
}
