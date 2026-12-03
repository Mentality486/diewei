package com.diewei.common.api;

import java.util.List;

/**
 * 游标分页包装。<b>不返回总数</b>（D-044）。
 *
 * <p>为什么没有 {@code total}：用户端列表（会话、消息、记忆、用量流水）在 3 亿量级下
 * {@code COUNT(*)} 收益极低而代价极高；客户端真正需要的只是「还有没有下一页」。
 * 后台列表另用 {@link OffsetPage}，那里允许 COUNT 且必须配合索引。
 *
 * @param items      当前页数据
 * @param nextCursor 下一页游标；{@code null} 表示已到末页
 * @param hasMore    是否还有更多
 * @param <T>        元素类型
 */
public record CursorPage<T>(List<T> items, String nextCursor, boolean hasMore) {

    /** 空页（末页语义）。 */
    public static <T> CursorPage<T> empty() {
        return new CursorPage<>(List.of(), null, false);
    }

    /**
     * 构造末页。
     *
     * @param items 最后一批数据
     */
    public static <T> CursorPage<T> last(List<T> items) {
        return new CursorPage<>(items, null, false);
    }

    /**
     * 构造有下一页的页。
     *
     * @param items        本页数据
     * @param nextCursor   下一页游标
     */
    public static <T> CursorPage<T> of(List<T> items, String nextCursor) {
        return new CursorPage<>(items, nextCursor, nextCursor != null);
    }

    /** 元素个数（便捷方法，避免调用方写 {@code page.items().size()}）。 */
    public int size() {
        return items == null ? 0 : items.size();
    }
}
