package com.diewei.application.me;

import com.diewei.common.api.PatchField;

import java.math.BigDecimal;

/**
 * 设置更新补丁（{@code PATCH /me/settings}）。
 *
 * <p>与 {@link ProfilePatch} 同一套「缺席 / 显式 null / 有值」三态语义。
 *
 * <p>数值类型用 {@link BigDecimal} 而不是 double：库列是 {@code NUMERIC(3,2)} /
 * {@code NUMERIC(4,3)}，用 double 传 0.75 可能写成 0.7499999999999999，
 * 前端按「阈值是否等于 0.750」判断就永远不成立。
 *
 * <p>字段集合与 {@code UserSettingUpdateRequest} 一一对应。
 * {@code extra} 不在其中：库里有 JSONB 但没有任何业务读路径，
 * 开放一个前端可任意写的 JSON 列等于开一个无人使用的后门。
 */
public record SettingPatch(
        PatchField<String> themeMode,
        PatchField<BigDecimal> fontScale,
        PatchField<String> language,
        PatchField<Boolean> notificationEnabled,
        PatchField<Boolean> streamEnabled,
        PatchField<Boolean> autoPlayTts,
        PatchField<Boolean> memoryAutoSave,
        PatchField<BigDecimal> memoryConfirmThreshold,
        PatchField<Integer> contextMessageLimit,
        PatchField<Long> defaultModelId) {

    /** 是否一个字段都没传。 */
    public boolean isEmpty() {
        return themeMode == null && fontScale == null && language == null
                && notificationEnabled == null && streamEnabled == null && autoPlayTts == null
                && memoryAutoSave == null && memoryConfirmThreshold == null
                && contextMessageLimit == null && defaultModelId == null;
    }
}
