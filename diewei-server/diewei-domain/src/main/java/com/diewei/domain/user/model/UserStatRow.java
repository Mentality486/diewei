package com.diewei.domain.user.model;

import lombok.Data;

/**
 * 「按用户分组的一个数」的通用聚合行（Agent 数 / 消息数 / token 用量）。
 *
 * <p><b>为什么三个统计共用一个类</b>：三者形状完全一样（{@code user_id} + 一个整数），
 * 分成三个类只会让三个几乎相同的 SQL 各自对应一个无差别的方法。
 * 列别名统一 {@code stat_value}：{@code value} / {@code count} 在某些位置是
 * SQL 关键字，别名越普通越安全。
 *
 * <p>{@code statValue} 用 {@code Long}：PG 的 {@code count(*)} 与 {@code sum(bigint)}
 * 都返回 {@code bigint}，映射到 {@code Integer} 在超过 21 亿时抛异常。
 */
@Data
public class UserStatRow {

    private Long userId;

    private Long statValue;
}
