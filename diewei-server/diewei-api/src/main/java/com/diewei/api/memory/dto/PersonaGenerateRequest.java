package com.diewei.api.memory.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 引导式生成人格（契约 {@code PersonaGenerateRequest}）。
 *
 * <p><b>这个接口没有 Agent</b>：草稿只存在客户端本地（阶段 3 决定不落库），
 * 因此不能从这里反查「属于哪个 Agent」。契约把这条写进了端点描述，
 * 实现也就不该偷偷去查当前用户的默认 Agent——那样用户先有 A 的草稿时，
 * 会拿到一份带着 A 的记忆上下文的「全新人格」，这正是契约禁止的
 * 「不经过 ContextBuilder（避免把记忆注入人格）」。
 *
 * <p>答案列表至少 1 条：空问卷等于让模型凭空编人格，而编出来的人格
 * 是用户接下来长期交互的对象，起点必须来自用户自己说的话。
 */
public record PersonaGenerateRequest(
        @NotNull(message = "answers 不能为空")
        @Size(min = 1, message = "answers 至少 1 条")
        List<@NotNull PersonaAnswer> answers,

        @Size(max = 200, message = "styleHint 最多 200 字")
        String styleHint,

        String modelCode) {

    /**
     * 单条问卷答案。
     *
     * <p>{@code questionKey} 是客户端定义的键（如 {@code name} / {@code relation}），
     * 服务端不维护白名单：问卷的题目会随产品迭代变化，把键写死在服务端
     * 就意味着改一次问卷要发一次后端。风险是模型收到不认识的键——
     * 用「键：值」的形式直传，模型能自行理解。
     */
    public record PersonaAnswer(
            @NotBlank(message = "questionKey 不能为空")
            @Size(max = 64, message = "questionKey 最多 64 个字符")
            String questionKey,

            @NotBlank(message = "answer 不能为空")
            @Size(max = 500, message = "answer 最多 500 字")
            String answer) {
    }
}
