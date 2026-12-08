package com.diewei.application.admin.audit;

import com.diewei.domain.system.entity.AuditLog;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 后台审计视图（契约 §29，{@code /admin/audit-logs**}）。
 *
 * <p><b>审计详情里的 {@code detail} 是 {@code Object}（JSON 树）而不是字符串</b>：
 * 契约把它声明成 {@code object}，前端要按 key 取字段渲染成表格。直接吐原始 JSON
 * 字符串会让前端多做一次 {@code JSON.parse}，而这一步在某些序列化配置下
 * 会把字符串二次转义成 {@code "{\"a\":1}"}。
 *
 * <p><b>裁剪而不是透传</b>：{@code detail} 是各写入方自己拼的，其中难免有人顺手
 * 塞了不该外泄的内容。出口按白名单只保留「标识 + 数量 + 状态」这类字段，
 * 任何看起来像正文的键都被丢掉——这层过滤是最后一道闸，不指望每个写入方都自觉。
 */
public final class AdminAuditViews {

    /**
     * 白名单：这些 key 允许出现在后台 {@code detail} 里。
     *
     * <p><b>这份清单必须覆盖所有真实写点，否则审计详情会被裁成 {@code null}</b>。
     * 第 9 批实测踩到过：清单最初只按「额度 + 状态」想的，结果
     * {@code admin.provider-create}（{@code code/name/baseUrl/protocol/authType}）、
     * {@code ADMIN_CREATE}（{@code username/roleCodes}）、
     * {@code admin.login}（{@code sessionId}）、
     * {@code ADMIN_PERMISSION_DENIED}（{@code endpoint/requiredPermission}）
     * 这些明细全被丢掉，详情页对着一行非空的 {@code detail} 显示「无附加信息」。
     * 加键的正确姿势是「先看写点写了什么」，不是「猜哪些词安全」。
     *
     * <p><b>为什么不改成黑名单</b>：黑名单漏一个词就是一次泄漏，而白名单漏一个词
     * 只是少显示一个字段——后者可回退，前者不可。所以这里继续用白名单，
     * 但接受「清单要跟着写点一起演进」这份维护成本。
     */
    private static final List<String> SAFE_KEYS = List.of(
            // —— 标识 ——
            "resourceType", "resourceId", "targetUserId", "targetTenantId",
            "code", "name", "username", "endpoint", "familyId", "sessionId",
            "deviceRecordId", "deviceFingerprint", "platform", "requestId",
            "providerCode", "modelCode", "modelType", "credentialMode",
            "baseUrl", "authType", "protocol", "capabilityCount", "isDefault",
            // —— 状态迁移 ——
            "fromStatus", "toStatus", "status", "statusBefore", "statusAfter",
            "fromValue", "toValue", "result", "dryRun",
            // —— 权限 / 角色 ——
            "roleCode", "roleCodes", "rolesBefore", "rolesAfter",
            "permissionCode", "requiredPermission", "displayNameChanged",
            "inviteRequested", "revokeSessions", "revokedSessionCount",
            // —— 额度 / 订阅 ——
            "quotaType", "amount", "beforeAvailable", "afterAvailable",
            "availableAmount", "requestedDelta", "transactionId",
            "fromPlan", "toPlan", "billingCycle", "intent", "expireAt",
            // —— 任务 ——
            "jobType", "attempts", "maxAttempts", "executionId", "latencyMs",
            // —— 配置 / 规则 ——
            "changedKeys", "changedCount", "changedFields", "itemCount",
            "createdCodes", "updatedCodes",
            // —— 删除 / 计量 ——
            "scopeType", "subjectMatched", "periodStart", "periodEnd",
            // —— 计数 / 分页 ——
            "count", "total", "skip", "limit", "affectedRows",
            // —— 错误 ——
            "reasonCode", "errorCode", "error"
    );

    /**
     * 字符串值允许的最大长度。
     *
     * <p>白名单只保证「键名安全」，不保证「值里没有正文」——{@code name}、{@code error}
     * 这类键完全可能被人塞进一整段对话。200 字符足够放标识、错误码、短原因，
     * 又短到装不下任何真正的内容。
     */
    private static final int MAX_STRING_LENGTH = 200;

    /** 列表值的最大元素数：{@code roleCodes} 这类天然短，超出的部分不可能是「标识」。 */
    private static final int MAX_LIST_SIZE = 20;

    private AdminAuditViews() {
    }

    /** 审计日志视图（契约 {@code AuditLogDto}）。 */
    public record AuditLogDto(
            Long id,
            String actorType,
            Long actorId,
            String actorName,
            String action,
            String resourceType,
            Long resourceId,
            String result,
            String reason,
            String ipAddress,
            String requestId,
            Instant createdAt) {

        /** null 安全转换。 */
        public static AuditLogDto of(AuditLog log) {
            return new AuditLogDto(
                    log.getId(),
                    log.getActorType(),
                    log.getActorId(),
                    log.getActorName(),
                    log.getAction(),
                    log.getResourceType(),
                    log.getResourceId(),
                    log.getResult(),
                    log.getReason(),
                    log.getIpAddress(),
                    log.getRequestId(),
                    log.getCreatedAt()
            );
        }
    }

    /** 审计列表（契约 {@code AuditLogList}）。 */
    public record AuditLogList(List<AuditLogDto> items, long total, int page, int size) {
    }

    /**
     * 审计详情（契约 {@code AuditLogDetailDto}）。
     *
     * @param detail    已按白名单裁剪的结构化明细；为空时为 {@code null} 而不是空对象——
     *                  前端可以用「有没有 detail」决定是否渲染「附加信息」区块
     * @param userAgent 客户端 UA，审计排查里能直接回答「这条操作是手机还是浏览器发起的」
     */
    public record AuditLogDetailDto(AuditLogDto log, Map<String, Object> detail, String userAgent) {
    }

    /**
     * 按白名单裁剪一次 detail。
     *
     * <p>嵌套对象整体丢弃而不是递归裁剪：目前的 detail 都是一层扁平结构，
     * 递归会把「哪天有人塞进来一棵树」变成一条能进后台的路径，
     * 而那种情况本来就该由写入方改，不该由读出口兜。
     *
     * <p>值做类型限制：留字符串（超长截断）/数字/布尔/null，以及<b>由这些标量组成的列表</b>。
     * 允许列表是第 9 批补的：{@code rolesBefore/rolesAfter/changedKeys/createdCodes}
     * 这些写点天然是数组，一刀切丢掉会让「角色从 A 改成 B」在详情里只剩一句话都读不出来。
     * 嵌套 Map 与数组仍然丢——它们既不是「标识」也不是「数量」。
     */
    public static Map<String, Object> pruneDetail(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        Map<String, Object> safe = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            if (!SAFE_KEYS.contains(entry.getKey())) {
                continue;
            }
            Object value = sanitize(entry.getValue());
            if (value != null || entry.getValue() == null) {
                safe.put(entry.getKey(), value);
            }
        }
        // 不能用 Map.copyOf：它对 null 值抛 NPE，而上面对 null 是刻意放行的
        // （「某个键存在但没值」在审计里是有意义的信号，不该让详情接口 500）。
        return safe.isEmpty() ? null : java.util.Collections.unmodifiableMap(safe);
    }

    /**
     * 把单个值收成「可安全外泄」的形态：标量原样（字符串截断），标量列表逐项处理后返回。
     *
     * @return 处理后的值；不可接受的值返回 {@code null}（调用方据此决定是否保留该键）
     */
    private static Object sanitize(Object value) {
        if (value == null || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof String text) {
            return text.length() <= MAX_STRING_LENGTH
                    ? text
                    : text.substring(0, MAX_STRING_LENGTH) + "…";
        }
        if (value instanceof List<?> list) {
            List<Object> out = new java.util.ArrayList<>(Math.min(list.size(), MAX_LIST_SIZE));
            for (Object item : list) {
                if (out.size() >= MAX_LIST_SIZE) {
                    break;
                }
                if (item == null || item instanceof Number || item instanceof Boolean) {
                    out.add(item);
                } else if (item instanceof String text) {
                    out.add(text.length() <= MAX_STRING_LENGTH
                            ? text
                            : text.substring(0, MAX_STRING_LENGTH) + "…");
                }
                // 嵌套 Map / 数组 / byte[]：静默跳过，不放进结果
            }
            return out;
        }
        return null;
    }

    /** 状态规范化，空白视为不过滤。 */
    public static String normalizeUpper(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim().toUpperCase(java.util.Locale.ROOT);
    }
}
