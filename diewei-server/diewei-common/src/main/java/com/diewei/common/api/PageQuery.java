package com.diewei.common.api;

/**
 * 后台服务端分页请求参数。
 *
 * <p>上限来自 NFR 与 D-044：单页 {@code size} 最大 100，防止一次拉空表。
 * 越界不抛异常而是夹到边界，避免前端传错一个数字就 400——但会在响应里回显实际生效的 size。
 *
 * @param page 页码，从 1 开始；小于 1 时按 1 处理
 * @param size 每页大小；小于 1 时按 20，大于 100 时按 100
 */
public record PageQuery(int page, int size) {

    /** 默认页大小。 */
    public static final int DEFAULT_SIZE = 20;

    /** 单页上限（NFR / D-044）。 */
    public static final int MAX_SIZE = 100;

    /** 规范化：夹紧到合法区间。 */
    public PageQuery {
        page = Math.max(page, 1);
        size = size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
    }

    /** 默认第一页。 */
    public static PageQuery first() {
        return new PageQuery(1, DEFAULT_SIZE);
    }

    /** 用页码与大小构造（自动夹紧）。 */
    public static PageQuery of(Integer page, Integer size) {
        return new PageQuery(page == null ? 1 : page, size == null ? DEFAULT_SIZE : size);
    }

    /** SQL OFFSET。用 long 防止大页码溢出 int。 */
    public long offset() {
        return (long) (page - 1) * size;
    }
}
