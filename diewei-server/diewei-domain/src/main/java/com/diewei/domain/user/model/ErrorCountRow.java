package com.diewei.domain.user.model;

import lombok.Data;

/**
 * 错误码计数聚合行（{@code AdminUserDto.recentErrorCodes}）。
 *
 * <p>带 {@code userId} 是因为后台列表要<b>一次查一页用户的错误码</b>，
 * 结果集里必须能区分「这行属于谁」。若按用户分次查，一页 20 用户就是 20 次往返。
 *
 * <p>{@code count} 用 {@code Long} 而不是 {@code Integer}：PG 的
 * {@code count(*)} 返回 {@code bigint}，映射到 {@code Integer} 在超过 21 亿时抛异常。
 * 实际上单个用户 30 天内不可能出错这么多次，但把类型对齐能免掉一个「以后再说」的隐患。
 */
@Data
public class ErrorCountRow {

    private Long userId;

    private String code;

    private Long count;
}
