package com.diewei.application.admin;

import com.diewei.application.admin.audit.AdminAuditViews;
import com.diewei.application.admin.billing.AdminBillingViews;
import com.diewei.application.admin.model.AdminModelViews;
import com.diewei.application.admin.system.AdminSystemViews;
import com.diewei.application.admin.user.AdminUserViews;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 后台域的「值怎么解释」规则（第 9 批）。
 *
 * <p>冒烟能证明接口通、字段非空，但证明不了这些：库值到契约值的双向映射、
 * 区间上界、脱敏边界、审计明细的白名单。它们全都是<b>错了也不抛异常</b>的那类，
 * 只会让前端拿到一个 switch 里没有的值、或者让一个本该被拒的请求通过。
 *
 * <p>每一条都对应一个真实会踩的场景，注释里写的是「为什么这个方向会错」，
 * 不是「这个函数做了什么」。
 */
class AdminRulesTest {

    // =========================================================================
    // 模型 / 供应商枚举
    // =========================================================================

    @Test
    @DisplayName("供应商状态：库 ENABLED ↔ 契约 ACTIVE，未知值出口取最保守的 DISABLED")
    void providerStatus() {
        assertEquals("ACTIVE", AdminModelViews.apiProviderStatus("ENABLED"));
        assertEquals("DISABLED", AdminModelViews.apiProviderStatus("DISABLED"));
        // 未知值 / null 出口取 DISABLED：把一个状态未知的供应商在后台显示成「启用」，
        // 会让运营以为它在给用户提供服务，进而按错误的结论排障。
        assertEquals("DISABLED", AdminModelViews.apiProviderStatus("PAUSED"));
        assertEquals("DISABLED", AdminModelViews.apiProviderStatus(null));

        assertEquals("ENABLED", AdminModelViews.dbProviderStatus("ACTIVE"));
        assertEquals("ENABLED", AdminModelViews.dbProviderStatus("active"));
        assertEquals("DISABLED", AdminModelViews.dbProviderStatus("DISABLED"));
        // null = 不修改（PATCH 语义），不能当成「改成 DISABLED」
        assertNull(AdminModelViews.dbProviderStatus(null));
        assertNull(AdminModelViews.dbProviderStatus("   "));
        // 契约里没有 ENABLED，传进来必须 1001 而不是静默写成 ENABLED——
        // 写进去之后前端读回来是 ACTIVE，看起来「成功了」，但调用方本意不明
        assertCode(ErrorCode.INVALID_PARAM, () -> AdminModelViews.dbProviderStatus("ENABLED"));
    }

    @Test
    @DisplayName("模型类型：库 VISION ↔ 契约 IMAGE；入参两个名字都收")
    void modelType() {
        assertEquals("IMAGE", AdminModelViews.apiModelType("VISION"));
        assertEquals("CHAT", AdminModelViews.apiModelType("chat"));
        assertNull(AdminModelViews.apiModelType(null));

        // 出参只有 IMAGE；入参同时接受 VISION，因为用户端 ModelService 的筛选参数
        // 历史上就允许 VISION，后台只认 IMAGE 会让同一个模型在两个页面有两种写法。
        assertEquals("VISION", AdminModelViews.dbModelType("IMAGE"));
        assertEquals("VISION", AdminModelViews.dbModelType("VISION"));
        assertEquals("CHAT", AdminModelViews.dbModelType("CHAT"));
        assertNull(AdminModelViews.dbModelType(null));
        assertCode(ErrorCode.INVALID_PARAM, () -> AdminModelViews.dbModelType("VIDEO"));
    }

    @Test
    @DisplayName("协议：库 OPENAI_COMPATIBLE ↔ 契约 OPENAI；CUSTOM 允许登记但不表示已接入")
    void protocol() {
        assertEquals("OPENAI", AdminModelViews.apiProtocol("OPENAI_COMPATIBLE"));
        assertEquals("ANTHROPIC", AdminModelViews.apiProtocol("anthropic"));
        // CUSTOM 原样透传：它只是「登记了还没接适配器」，出口不能假装它是三种已支持协议之一
        assertEquals("CUSTOM", AdminModelViews.apiProtocol("CUSTOM"));

        assertEquals("OPENAI_COMPATIBLE", AdminModelViews.dbProtocol("OPENAI"));
        assertEquals("CUSTOM", AdminModelViews.dbProtocol("CUSTOM"));
        assertCode(ErrorCode.INVALID_PARAM, () -> AdminModelViews.dbProtocol("GRPC"));
    }

    @Test
    @DisplayName("能力等级缺省为 FULL，且不接受 null 之外的非法值")
    void capabilityLevel() {
        // 库里 level 有 DEFAULT 'FULL'，Java 侧也显式给 FULL：
        // 批量插入 SQL 是 COALESCE(#{r.level}, 'FULL')，若把 null 真传进 JDBC，
        // PostgreSQL 会因「推断不出参数类型」报错，而不是走默认值。
        assertEquals("FULL", AdminModelViews.dbCapabilityLevel(null));
        assertEquals("PARTIAL", AdminModelViews.dbCapabilityLevel("partial"));
        assertCode(ErrorCode.INVALID_PARAM, () -> AdminModelViews.dbCapabilityLevel("HALF"));
    }

    // =========================================================================
    // 套餐 / 额度
    // =========================================================================

    @Test
    @DisplayName("套餐状态：契约 DISABLED → 库 ARCHIVED（库里没有 DISABLED 这个值）")
    void planStatus() {
        // ck_plan_status 只有 ACTIVE/ARCHIVED，硬写 DISABLED 会被约束打回成 500
        assertEquals("ARCHIVED", AdminBillingViews.dbPlanStatus("DISABLED"));
        assertEquals("ACTIVE", AdminBillingViews.dbPlanStatus("ACTIVE"));
        assertNull(AdminBillingViews.dbPlanStatus(null));
        // 出口原样透传：后台列表要能看出「这条已经被归档」，
        // 折成 DISABLED 会让「归档」与「从未启用」不可区分
        assertEquals("ARCHIVED", AdminBillingViews.apiPlanStatus("ARCHIVED"));
        assertEquals("ACTIVE", AdminBillingViews.apiPlanStatus("ACTIVE"));
    }

    @Test
    @DisplayName("tier 必须是数字字符串，猜 0 会把新套餐全塞进最低档")
    void tier() {
        assertEquals(2, AdminBillingViews.parseTier("2"));
        assertNull(AdminBillingViews.parseTier("  "));
        // 契约把 tier 写成 string 只是为了让前端放档位名，库列是 INTEGER。
        // 猜一个 0 会让所有新套餐都被当成最低档，那比报错难查得多。
        assertCode(ErrorCode.INVALID_PARAM, () -> AdminBillingViews.parseTier("FREE"));
    }

    @Test
    @DisplayName("流水类型：库 ADJUST → 契约 ADMIN_ADJUST；CONSUME 作为历史值仍可过滤")
    void txType() {
        assertEquals("ADJUST", AdminBillingViews.dbTxType("ADMIN_ADJUST"));
        assertEquals("ADMIN_ADJUST", AdminBillingViews.apiTxType("ADJUST"));
        // CONSUME 是第 5 批之前的历史值：库里还在，契约里没有。
        // 出口原样透传（否则老流水在后台会显示成空），入口接受它以便按它对账。
        assertTrue(AdminBillingViews.API_TX_TYPES_WITH_CONSUME.contains("CONSUME"));
        assertEquals("CONSUME", AdminBillingViews.apiTxType("CONSUME"));
    }

    // =========================================================================
    // 区间
    // =========================================================================

    @Test
    @DisplayName("用量区间：缺省 30 天、含首含尾、超过 366 天报 1001")
    void usageRange() {
        LocalDate today = LocalDate.of(2026, 12, 7);

        AdminBillingViews.DayRange byDefault = AdminBillingViews.resolveRange(null, null, today);
        assertEquals(today, byDefault.to());
        // 30 天是「含首含尾」的 30 天：12-07 往前数 29 天 = 11-08
        assertEquals(today.minusDays(29), byDefault.from());

        AdminBillingViews.DayRange oneDay = AdminBillingViews.resolveRange("2026-12-07", "2026-12-07", today);
        assertEquals(oneDay.from(), oneDay.to());

        // 必须有上界：model_usage 每行都要 join 模型目录算成本，
        // from=2020-01-01 会把后台一次翻页变成全表扫描
        assertCode(ErrorCode.INVALID_PARAM,
                () -> AdminBillingViews.resolveRange("2024-01-01", "2026-12-07", today));
        assertCode(ErrorCode.INVALID_PARAM,
                () -> AdminBillingViews.resolveRange("2026-12-08", "2026-12-07", today));
        assertCode(ErrorCode.INVALID_PARAM,
                () -> AdminBillingViews.resolveRange("2026/12/01", null, today));
    }

    @Test
    @DisplayName("区间转瞬时按上海时区当天零点，不是 UTC 零点")
    void rangeInstantUsesShanghai() {
        // 库列是 timestamptz，但「今天」是运营脑子里的本地今天。
        // 用 UTC 零点会让每日统计在早上 8 点前少算一整个工作日。
        AdminBillingViews.DayRange range =
                AdminBillingViews.resolveRange("2026-12-07", "2026-12-07", LocalDate.of(2026, 12, 7));
        assertEquals("2026-12-06T16:00:00Z", range.startInstant().toString());
    }

    // =========================================================================
    // 脱敏 / 计数 / 比率
    // =========================================================================

    @Test
    @DisplayName("邮箱脱敏保留首字符与域名，脏数据退化成 ***")
    void maskEmail() {
        assertEquals("a***@example.com", AdminUserViews.maskEmail("alice@example.com"));
        // 本地名只有 1 位也照常输出「a***」：长度本身也是信息，
        // 整段打码反而让人以为邮箱格式有问题
        assertEquals("a***@x.com", AdminUserViews.maskEmail("a@x.com"));
        assertEquals("***", AdminUserViews.maskEmail("not-an-email"));
        assertNull(AdminUserViews.maskEmail("  "));
    }

    @Test
    @DisplayName("计数溢出夹到 int 上界，不强转成负数")
    void clampCount() {
        assertEquals(0, AdminUserViews.clampCount(-5));
        assertEquals(7, AdminUserViews.clampCount(7));
        // 强转会溢出成负数，后台显示「-21 亿个 Agent」，比一个明显偏大的上限值更难判断
        assertEquals(Integer.MAX_VALUE, AdminUserViews.clampCount(9_000_000_000L));
    }

    @Test
    @DisplayName("错误率固定 4 位小数，无数据时为 0 而不是 NaN")
    void errorRate() {
        assertEquals("0.3333", AdminSystemViews.DashboardOverviewView.errorRateOf(1, 3).toPlainString());
        // 0/0 若直接做除法会得到 NaN，序列化成 null 让前端显示「NaN%」
        assertEquals("0.0000", AdminSystemViews.DashboardOverviewView.errorRateOf(0, 0).toPlainString());
        assertEquals("1.0000", AdminSystemViews.DashboardOverviewView.errorRateOf(9, 9).toPlainString());
    }

    // =========================================================================
    // 审计明细白名单
    // =========================================================================

    @Test
    @DisplayName("审计明细：白名单外的键被丢掉，标量原样保留")
    void pruneDetailDropsUnknownKeys() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("status", "DISABLED");
        raw.put("quotaType", "TOKEN");
        raw.put("password", "hunter2");
        raw.put("totpSecret", "JBSWY3DPEHPK3PXP");
        raw.put("rawBody", "{\"a\":1}");

        Map<String, Object> pruned = AdminAuditViews.pruneDetail(raw);
        assertEquals(Map.of("status", "DISABLED", "quotaType", "TOKEN"), pruned);
    }

    @Test
    @DisplayName("审计明细：真实写点用到的键都能活下来（白名单漂移是回归）")
    void pruneDetailKeepsRealWriteSites() {
        // 这些键分别来自 admin.provider-create / ADMIN_CREATE / ADMIN_PERMISSION_DENIED /
        // admin.login / ADMIN_UPDATE / ADMIN_CONFIG_UPDATE。白名单曾因为只按
        // 「额度 + 状态」设想而漏掉它们，导致详情页对着一行有明细的审计显示「无附加信息」。
        List<String> realKeys = List.of(
                "code", "name", "username", "endpoint", "familyId", "sessionId",
                "providerCode", "modelCode", "modelType", "baseUrl", "authType", "protocol",
                "rolesBefore", "rolesAfter", "requiredPermission",
                "changedKeys", "changedCount", "itemCount", "createdCodes", "updatedCodes",
                "fromStatus", "toStatus", "quotaType", "amount", "errorCode");
        Map<String, Object> raw = new LinkedHashMap<>();
        for (String key : realKeys) {
            raw.put(key, "v-" + key);
        }
        Map<String, Object> pruned = AdminAuditViews.pruneDetail(raw);
        assertEquals(realKeys.size(), pruned.size(), "有真实写点的键被白名单漏掉了：" + pruned.keySet());
    }

    @Test
    @DisplayName("审计明细：字符串超长截断，嵌套对象丢弃，标量列表保留")
    void pruneDetailValueShapes() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("error", "x".repeat(500));
        raw.put("rolesAfter", List.of("SUPER_ADMIN", "AUDITOR"));
        raw.put("detail", Map.of("nested", "value"));

        Map<String, Object> pruned = AdminAuditViews.pruneDetail(raw);
        String error = (String) pruned.get("error");
        assertTrue(error.length() <= 201, "字符串必须截断到 200 字符加省略号，实际 " + error.length());
        assertTrue(error.endsWith("…"));
        // 角色是数组：一刀切丢掉会让「角色从 A 改成 B」在详情里读不出来
        assertEquals(List.of("SUPER_ADMIN", "AUDITOR"), pruned.get("rolesAfter"));
        // 嵌套对象不是「标识」也不是「数量」，整体丢弃而不是递归裁剪
        assertFalse(pruned.containsKey("detail"));
    }

    @Test
    @DisplayName("审计明细：全被裁掉时返回 null 而不是空对象")
    void pruneDetailReturnsNullWhenEmpty() {
        // null 与 {} 的区别是「有没有明细」：前端靠它决定要不要渲染附加信息区。
        // 返回空对象会让那一区永远展开成一个空白框。
        assertNull(AdminAuditViews.pruneDetail(Map.of("password", "x")));
        assertNull(AdminAuditViews.pruneDetail(null));
        assertNull(AdminAuditViews.pruneDetail(Map.of()));
    }

    @Test
    @DisplayName("审计明细：null 值的键保留（「有键无值」本身是信号）")
    void pruneDetailKeepsNullValue() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("toStatus", null);
        Map<String, Object> pruned = AdminAuditViews.pruneDetail(raw);
        assertTrue(pruned.containsKey("toStatus"));
        assertNull(pruned.get("toStatus"));
        // 注意：Map.copyOf 对 null 值抛 NPE，所以出口用的是
        // Collections.unmodifiableMap——这条断言同时钉住那个实现选择
    }

    @Test
    @DisplayName("审计明细：标量列表超长时截到 20 项")
    void pruneDetailListCap() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            many.add("code-" + i);
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("createdCodes", many);
        @SuppressWarnings("unchecked")
        List<Object> pruned = (List<Object>) AdminAuditViews.pruneDetail(raw).get("createdCodes");
        assertEquals(20, pruned.size());
    }

    // =========================================================================
    // 校验工具
    // =========================================================================

    @Test
    @DisplayName("操作原因：不填放行，填了至少 5 字，超 500 字拒绝")
    void optionalReason() {
        // 契约请求体里没有 reason 字段，强制必填就与按契约实现的前端互斥；
        // 但「填了 1 个字」等于没填——审计里一条 reason="改" 比没有更糟
        assertNull(AdminModelViews.optionalReason(null));
        assertNull(AdminModelViews.optionalReason("   "));
        assertCode(ErrorCode.REASON_REQUIRED, () -> AdminModelViews.optionalReason("改"));
        // audit_log.reason 是 varchar(512)，超长会在写审计时被数据库拒绝
        assertCode(ErrorCode.INVALID_PARAM, () -> AdminModelViews.optionalReason("长".repeat(501)));
        assertEquals("停用违规账号", AdminModelViews.optionalReason("停用违规账号"));
    }

    @Test
    @DisplayName("必填文本把空白当缺失，报错里带字段名")
    void requireText() {
        assertCode(ErrorCode.INVALID_PARAM, () -> AdminModelViews.requireText("  ", "code"));
        assertEquals("x", AdminModelViews.requireText(" x ", "code"));
    }

    @Test
    @DisplayName("成本固定 6 位小数，null 当 0")
    void scaleCost() {
        assertEquals("0.013801", AdminBillingViews.scaleCost(new BigDecimal("0.0138014")).toPlainString());
        assertEquals("0.000000", AdminBillingViews.scaleCost(null).toPlainString());
    }

    // =========================================================================

    private static void assertCode(ErrorCode expected, Runnable action) {
        BizException e = assertThrows(BizException.class, action::run);
        assertEquals(expected.code(), e.errorCode().code(),
                "错误码不符，实际消息：" + e.detail());
    }
}
