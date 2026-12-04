package com.diewei.api.memory.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 语义检索记忆（契约 {@code MemorySearchRequest}）。
 *
 * <p>契约在 body 里有 {@code limit}（命中条数上限），端点又定义了同名 query
 * 参数 {@code limit}（分页页大小）。两者含义不同：body 管「取回多少条命中」，
 * query 管「这一页放多少条」。本批实现把两者都收下并在服务层取较小值——
 * 宁可少返回，也不让「body 要 50 条、query 只给 10 条」这种矛盾请求
 * 出现「说了要 50 却回来 10」的静默行为。
 */
public record MemorySearchRequest(
        Long agentId,

        @NotBlank(message = "query 不能为空")
        @Size(max = 500, message = "query 最多 500 字")
        String query,

        @Min(value = 1, message = "limit 不能小于 1")
        @Max(value = 50, message = "limit 不能大于 50")
        Integer limit,

        List<String> memoryTypes) {
}
