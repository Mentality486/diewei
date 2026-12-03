package com.diewei.application.me;

import java.math.BigDecimal;

/**
 * 设置视图（对应契约 {@code UserSettingDto}）。
 *
 * <p>{@code memoryConfirmThreshold} 用 {@code BigDecimal} 而不是 {@code double}：
 * 库列是 {@code NUMERIC(4,3)}，转 double 后 0.750 会变成 0.7499999999…，
 * 客户端按等值判断（「用不用默认阈值」）就会失灵。
 *
 * <p>{@code extra} 刻意不暴露：库里的 JSONB 目前没有任何业务读路径，
 * 塞进契约只是把一个内部实现细节钉死在对外接口上。
 */
public record SettingView(String themeMode,
                          BigDecimal fontScale,
                          String language,
                          boolean notificationEnabled,
                          boolean streamEnabled,
                          boolean autoPlayTts,
                          boolean memoryAutoSave,
                          BigDecimal memoryConfirmThreshold,
                          int contextMessageLimit,
                          Long defaultModelId) {
}
