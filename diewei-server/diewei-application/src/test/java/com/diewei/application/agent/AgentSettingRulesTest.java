package com.diewei.application.agent;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.PatchField;
import com.diewei.domain.agent.entity.AgentSetting;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link AgentSettingService} 与 {@link AgentSettingView} 里不查库的纯规则。
 *
 * <p><b>为什么这些值得单测</b>：它们每条都能被一次疏忽打穿，而打穿后的
 * 表现全在用户侧——要么「保存了但没生效」，要么「改温度报 500」
 * （违反库上 CHECK 抛 {@code DataIntegrityViolationException}，而契约要 1001）。
 * 用真库验这些要起完整服务、造账号、等启动，而这些规则与库无关。
 *
 * <p>反射只碰三个私有纯函数（{@code checkTemperature} / {@code checkRange} /
 * {@code trimToNull}），不改它们的可见性——把生产代码的封装为测试让路，
 * 会让 API 面替测试买单。这三个入口都很小，反射成本远低于改封装。
 */
class AgentSettingRulesTest {

    /** 所有依赖都为 null：本测试只调用不触碰依赖的纯函数。 */
    private static final AgentSettingService SERVICE =
            new AgentSettingService(null, null, null, null);

    private static Method privateMethod(String name, Class<?>... types) throws Exception {
        Method m = AgentSettingService.class.getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m;
    }

    // ------------------------------------------------------------------
    // AgentSettingCommand.isEmpty()：全不传 = 纯读，不能产生 UPDATE
    // ------------------------------------------------------------------

    @Test
    @DisplayName("七个字段都不传时 isEmpty 为真")
    void commandIsEmptyWhenNothingProvided() {
        assertTrue(new AgentSettingCommand(null, null, null, null, null, null, null).isEmpty());
    }

    @Test
    @DisplayName("任一字段有值（含 false 这种「假值」）都不算空")
    void commandIsNotEmptyWhenAnyFieldProvided() {
        // false 这个「假值」最容易漏判：写成 if (memoryEnabled) 就会把
        // 「用户明确关掉记忆」当成没传，于是永远关不掉。
        assertFalse(new AgentSettingCommand(null, null, null, false, null, null, null).isEmpty());
        assertFalse(new AgentSettingCommand(null, null, null, null, null, null,
                PatchField.of("")).isEmpty());
        assertFalse(new AgentSettingCommand(BigDecimal.ZERO, null, null, null, null, null, null).isEmpty());
    }

    @Test
    @DisplayName("显式传 null 的 extraPrompt（三态的「清空」）不算空")
    void commandWithClearedExtraPromptIsNotEmpty() {
        // 这是三态的命门：如果这里判成空，服务层会走「纯读」分支，
        // 用户点「清空」永远清不掉，而且响应还是 200（看起来成功了）。
        assertFalse(new AgentSettingCommand(null, null, null, null, null, null,
                PatchField.cleared()).isEmpty());
    }

    // ------------------------------------------------------------------
    // checkTemperature：库里是 NUMERIC(3,2) + CHECK BETWEEN 0 AND 2
    // ------------------------------------------------------------------

    @Test
    @DisplayName("temperature 在 [0,2] 内原样返回，含两个边界")
    void temperatureInRangePasses() throws Exception {
        Method m = privateMethod("checkTemperature", BigDecimal.class);
        assertEquals(new BigDecimal("0"), m.invoke(SERVICE, new BigDecimal("0")));
        assertEquals(new BigDecimal("0.7"), m.invoke(SERVICE, new BigDecimal("0.7")));
        assertEquals(new BigDecimal("2"), m.invoke(SERVICE, new BigDecimal("2")));
        // 不传（null）返回 null 表示「不改」，不是「设为 0」
        assertNull(m.invoke(SERVICE, (Object) null));
    }

    @Test
    @DisplayName("temperature 越界抛 1001 而不是让库上的 CHECK 变成 500")
    void temperatureOutOfRangeRejected() throws Exception {
        Method m = privateMethod("checkTemperature", BigDecimal.class);
        BizException over = assertThrows(java.lang.reflect.InvocationTargetException.class,
                () -> m.invoke(SERVICE, new BigDecimal("2.01"))).getCause() instanceof BizException be
                ? be : null;
        assertEquals(ErrorCode.INVALID_PARAM, over.errorCode());

        BizException under = assertThrows(BizException.class,
                () -> {
                    try {
                        m.invoke(SERVICE, new BigDecimal("-0.01"));
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                }) instanceof BizException be2 ? be2 : null;
        assertEquals(ErrorCode.INVALID_PARAM, under.errorCode());
    }

    @Test
    @DisplayName("temperature 用 compareTo 而非 equals 比较：0.00 与 0 等价")
    void temperatureUsesNumericComparison() throws Exception {
        // BigDecimal.equals 会连 scale 一起比，new BigDecimal("0.00").equals(BigDecimal.ZERO)
        // 是 false。如果实现写成 equals，用户传 0.00 就会被误判越界。
        Method m = privateMethod("checkTemperature", BigDecimal.class);
        assertEquals(new BigDecimal("0.00"), m.invoke(SERVICE, new BigDecimal("0.00")));
    }

    // ------------------------------------------------------------------
    // checkRange：两个整型字段的两端边界
    // ------------------------------------------------------------------

    @Test
    @DisplayName("maxOutputTokens 边界 64 / 32768 放行，63 / 32769 拒绝")
    void maxOutputTokensBoundaries() throws Exception {
        Method m = privateMethod("checkRange", Integer.class, int.class, int.class, String.class);
        assertEquals(64, m.invoke(SERVICE, 64, 64, 32768, "t"));
        assertEquals(32768, m.invoke(SERVICE, 32768, 64, 32768, "t"));
        assertNull(m.invoke(SERVICE, null, 64, 32768, "t"));
        assertThrows(BizException.class, () -> {
            try {
                m.invoke(SERVICE, 63, 64, 32768, "t");
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw (RuntimeException) e.getCause();
            }
        });
        assertThrows(BizException.class, () -> {
            try {
                m.invoke(SERVICE, 32769, 64, 32768, "t");
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw (RuntimeException) e.getCause();
            }
        });
    }

    @Test
    @DisplayName("historyMessageLimit 边界 1 / 200 放行，0 / 201 拒绝")
    void historyLimitBoundaries() throws Exception {
        Method m = privateMethod("checkRange", Integer.class, int.class, int.class, String.class);
        assertEquals(1, m.invoke(SERVICE, 1, 1, 200, "h"));
        assertEquals(200, m.invoke(SERVICE, 200, 1, 200, "h"));
        assertThrows(BizException.class, () -> {
            try {
                m.invoke(SERVICE, 0, 1, 200, "h");
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw (RuntimeException) e.getCause();
            }
        });
        assertThrows(BizException.class, () -> {
            try {
                m.invoke(SERVICE, 201, 1, 200, "h");
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw (RuntimeException) e.getCause();
            }
        });
    }

    // ------------------------------------------------------------------
    // trimToNull：空白字符串与「清空」等价
    // ------------------------------------------------------------------

    @Test
    @DisplayName("trimToNull 把空白串归一成 null，让「传空格」也能清空附加提示")
    void trimToNullNormalizesBlank() throws Exception {
        Method m = privateMethod("trimToNull", String.class);
        assertNull(m.invoke(SERVICE, (Object) null));
        assertNull(m.invoke(SERVICE, ""));
        assertNull(m.invoke(SERVICE, "   "));
        assertNull(m.invoke(SERVICE, "\n\t "));
        assertEquals("abc", m.invoke(SERVICE, "  abc  "));
    }

    // ------------------------------------------------------------------
    // AgentSettingView.of：历史脏数据不能把 null 漏给客户端
    // ------------------------------------------------------------------

    @Test
    @DisplayName("实体三列为 null 时视图回落默认值而不是漏 null")
    void viewFallsBackToDefaults() {
        // 库上三列 NOT NULL，但历史数据可能被人为改坏。前端拿 null 去算
        // 「温度 0.7 的滑块位置」会直接崩，所以这里必须兜底。
        AgentSetting setting = new AgentSetting();
        setting.setAgentId(7L);
        setting.setUpdatedAt(Instant.parse("2026-12-04T00:00:00Z"));

        AgentSettingView view = AgentSettingView.of(setting);

        assertEquals(7L, view.agentId());
        assertEquals(AgentSetting.DEFAULT_TEMPERATURE, view.temperature());
        assertEquals(AgentSetting.DEFAULT_MAX_OUTPUT_TOKENS, view.maxOutputTokens());
        assertEquals(AgentSetting.DEFAULT_HISTORY_MESSAGE_LIMIT, view.historyMessageLimit());
        // 三个 boolean 的默认语义：记忆/知识库开，TTS 关
        assertFalse(view.memoryEnabled());
        assertFalse(view.knowledgeEnabled());
        assertFalse(view.autoTtsEnabled());
        assertNull(view.extraPrompt());
    }

    @Test
    @DisplayName("实体有值时视图如实透出（不被默认值盖掉）")
    void viewPassesThroughRealValues() {
        AgentSetting setting = new AgentSetting();
        setting.setAgentId(8L);
        setting.setTemperature(new BigDecimal("1.50"));
        setting.setMaxOutputTokens(4096);
        setting.setHistoryMessageLimit(50);
        setting.setMemoryEnabled(true);
        setting.setKnowledgeEnabled(false);
        setting.setAutoTtsEnabled(true);
        setting.setExtraPrompt("只用简体中文");

        AgentSettingView view = AgentSettingView.of(setting);

        assertEquals(new BigDecimal("1.50"), view.temperature());
        assertEquals(4096, view.maxOutputTokens());
        assertEquals(50, view.historyMessageLimit());
        assertTrue(view.memoryEnabled());
        assertFalse(view.knowledgeEnabled());
        assertTrue(view.autoTtsEnabled());
        assertEquals("只用简体中文", view.extraPrompt());
    }
}
