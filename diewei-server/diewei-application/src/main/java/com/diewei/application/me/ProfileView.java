package com.diewei.application.me;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 资料视图（对应契约 {@code UserProfileDto}）。
 *
 * <p>{@code avatarUrl} 由 {@code avatarMediaId} 拼出；库里的 {@code user_profile} 只有媒体 id，
 * 没有地址列——媒体地址在阶段 6 的媒体批才会有真正的签名 URL，这里先给相对路径。
 *
 * <p>字段顺序与契约一致，便于和 {@code api_schemas.py} 逐项对照。
 */
public record ProfileView(String nickname,
                          String preferredName,
                          String avatarUrl,
                          String bio,
                          String occupation,
                          String timezone,
                          String locale) {
}
