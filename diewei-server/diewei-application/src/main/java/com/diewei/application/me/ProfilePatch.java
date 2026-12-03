package com.diewei.application.me;

import com.diewei.common.api.PatchField;

/**
 * 资料更新补丁（{@code PATCH /me/profile}）。
 *
 * <p>每个字段都用 {@link PatchField} 包一层，为了区分<b>三种</b>输入状态：
 * 字段缺席（不改）、显式 {@code null}（清空）、有值（改写）。
 * 用裸 {@code String} 做不到——Jackson 把缺席与显式 null 都映射成 null。
 *
 * <p>字段集合与 {@code UserProfileUpdateRequest} 一一对应，不增不减：
 * 多出来的字段没人写、少一个则契约里的能力没人实现。
 */
public record ProfilePatch(
        PatchField<String> nickname,
        PatchField<String> preferredName,
        PatchField<Long> avatarMediaId,
        PatchField<String> bio,
        PatchField<String> occupation,
        PatchField<String> timezone,
        PatchField<String> locale) {

    /** 是否一个字段都没传。用于把「空补丁」当参数错误拦掉，而不是白跑一次 UPDATE。 */
    public boolean isEmpty() {
        return nickname == null && preferredName == null && avatarMediaId == null
                && bio == null && occupation == null && timezone == null && locale == null;
    }
}
