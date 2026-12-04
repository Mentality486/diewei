package com.diewei.application.agent;

import java.util.List;

/**
 * 人格版本分页结果（契约 {@code PersonaVersionList}，api_schemas.py:497）。
 *
 * <p>游标分页，不返回总数——契约如此定义，且理由成立：版本数会随使用持续增长，
 * 每次查 {@code count(*)} 都是全表扫描该 Agent 的所有版本，只为显示一个数字。
 */
public record PersonaVersionListView(
        List<PersonaVersionView> items,
        Integer nextCursor,
        boolean hasMore) {
}
