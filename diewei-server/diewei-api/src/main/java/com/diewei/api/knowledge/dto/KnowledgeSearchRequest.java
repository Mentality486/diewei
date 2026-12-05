package com.diewei.api.knowledge.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 知识库检索（契约 {@code KnowledgeSearchRequest}）。
 *
 * <p><b>{@code spaceId} 必填</b>：AC-SEC-01「检索必须限定空间」。
 * 允许不传空间在整个租户里搜，等于把「某个 Agent 的私有知识」
 * 泄漏到另一个 Agent 的对话框里——产品定义里每个 Agent 的知识库是独立的。
 *
 * <p><b>{@code topK} 上限 20</b>：契约给的。真正的原因是
 * 每条命中都要回表取正文（{@code knowledge_chunk.content} 是 TEXT），
 * 取 100 条意味着一次响应几十万字符，前端渲染不动、上下文也塞不下。
 */
public record KnowledgeSearchRequest(
        @NotNull(message = "spaceId 不能为空")
        Long spaceId,

        @NotBlank(message = "query 不能为空")
        @Size(max = 500, message = "query 最多 500 字")
        String query,

        @Min(value = 1, message = "topK 不能小于 1")
        @Max(value = 20, message = "topK 不能大于 20")
        Integer topK) {
}
