package com.diewei.common.api;

import java.util.List;

/**
 * 服务端分页包装（后台列表用）。{@code total} 是允许 COUNT 的（D-044）。
 *
 * <p>为什么后台可以有 {@code total}：后台列表由运营手工筛选，数据量受租户/时间条件收敛，
 * 且翻页必须跳页（第 37 页），只靠 {@code hasMore} 无法满足。代价是 COUNT 必须走索引，
 * 有上限保护（见 {@code PageQuery}）。
 *
 * @param items 当前页数据
 * @param total 满足条件的总条数
 * @param page  当前页，从 1 开始
 * @param size  每页大小
 * @param <T>   元素类型
 */
public record OffsetPage<T>(List<T> items, long total, int page, int size) {

    /** 空页。 */
    public static <T> OffsetPage<T> empty(int page, int size) {
        return new OffsetPage<>(List.of(), 0L, page, size);
    }

    /**
     * 构造一页。
     *
     * @param items 数据
     * @param total 总数
     * @param page  页码（1 起）
     * @param size  页大小
     */
    public static <T> OffsetPage<T> of(List<T> items, long total, int page, int size) {
        return new OffsetPage<>(items, total, page, size);
    }

    /** 总页数（向上取整）；{@code size<=0} 时返回 0。 */
    public int totalPages() {
        if (size <= 0) {
            return 0;
        }
        return (int) ((total + size - 1) / size);
    }

    /** 是否还有下一页。 */
    public boolean hasNext() {
        return (long) page * size < total;
    }
}
