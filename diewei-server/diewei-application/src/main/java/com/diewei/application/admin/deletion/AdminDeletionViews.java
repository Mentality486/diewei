package com.diewei.application.admin.deletion;

import com.diewei.application.billing.AccountDeletionMappings;
import com.diewei.domain.user.model.DeletionRequestAdminRow;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 后台注销申请视图（契约 §30，{@code /admin/deletion-requests**}）。
 *
 * <p><b>状态必须做一次映射</b>：库里 {@code PENDING} 与 {@code SCHEDULED} 是两个值
 * （前者刚申请、后者已被扫描器排期），但契约只有一个 {@code COOLING}。
 * 出口统一走 {@link AccountDeletionMappings#apiStatus}，与用户端
 * {@code GET /account/deletion-request} 用<b>同一个</b>映射函数——
 * 若后台另写一份 if，用户端显示「冷静中」而后台显示「PENDING」，
 * 客服与用户对着同一个申请说两种状态。
 *
 * <p><b>范围同理</b>：库里 {@code FULL_ACCOUNT} 是「整账号」的正式命名，契约写 {@code ACCOUNT}。
 * 未知值原样透传（与 {@code BillingMappings} 同一取舍）：新库值先出现、契约后补是常态，
 * 透传只是让前端少认识一个枚举值；回落成某个「安全」值才是说错话。
 */
public final class AdminDeletionViews {

    private AdminDeletionViews() {
    }

    /**
     * 注销申请（契约 {@code DeletionRequestDto}）。
     *
     * @param userId       注销完成后 {@code ON DELETE SET NULL} 会把它置空
     * @param userEmail    已脱敏（{@code a***@example.com}）；账号已物理删除时为 null
     * @param stepStatus   表名 → {@code DONE/FAILED/SKIPPED} 的分步进度；没有断点时为 null
     */
    public record DeletionRequestDto(
            Long id,
            Long userId,
            String userEmail,
            String scopeType,
            String status,
            Instant requestedAt,
            Instant executeAt,
            Instant startedAt,
            Instant finishedAt,
            Map<String, Object> stepStatus,
            String errorMessage) {
    }

    /** 申请列表（契约 {@code DeletionRequestList}）。 */
    public record DeletionRequestList(List<DeletionRequestDto> items, long total, int page, int size) {
    }

    /**
     * 立即执行注销的请求体（契约 {@code DeletionExecuteRequest}）。
     *
     * @param reason            必填，≥5 字，进审计
     * @param confirmSubjectHash 二次确认：必须与目标 {@code subject_hash} 一致
     */
    public record DeletionExecuteRequest(String reason, String confirmSubjectHash) {
    }

    /**
     * 一行 → 契约视图。
     *
     * <p>{@code stepStatus} 是 JSON 文本（SQL 里做了 {@code ::text}），在这里解析成 Map。
     * 解析失败给 null 而不是抛错：断点是「执行到哪一步」的辅助信息，
     * 一条坏 JSON 不该让整个列表 500。
     */
    public static DeletionRequestDto of(DeletionRequestAdminRow row, String maskedEmail) {
        return new DeletionRequestDto(
                row.getId(),
                row.getUserId(),
                maskedEmail,
                apiScope(row.getScopeType()),
                AccountDeletionMappings.apiStatus(row.getStatus()),
                row.getRequestedAt(),
                row.getExecuteAt(),
                row.getStartedAt(),
                row.getFinishedAt(),
                parseStepStatus(row.getStepStatus()),
                row.getErrorMessage()
        );
    }

    /**
     * 库 {@code scope_type} → 契约词表。
     *
     * <p>只映射 {@code FULL_ACCOUNT → ACCOUNT}；其余（{@code CONVERSATION} /
     * {@code MEMORY} / {@code MEMORY_RANGE}）在库与契约里同名，原样透传。
     */
    public static String apiScope(String dbScope) {
        if (dbScope == null) {
            return null;
        }
        return "FULL_ACCOUNT".equals(dbScope) ? "ACCOUNT" : dbScope;
    }

    /** 解析 {@code step_status} 的 JSON 文本；非对象或解析失败返回 null。 */
    private static Map<String, Object> parseStepStatus(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        JsonNode node = com.diewei.application.chat.JsonSupport.readTree(json);
        if (node == null || !node.isObject()) {
            return null;
        }
        Map<String, Object> steps = new LinkedHashMap<>();
        node.fields().forEachRemaining(entry -> {
            JsonNode value = entry.getValue();
            // 契约说值是 DONE/FAILED/SKIPPED，都是字符串；非字符串原样转成文本，
            // 不做类型猜测（断点是给人看的）
            steps.put(entry.getKey(), value.isNull() ? null : value.asText());
        });
        // 不能用 Map.copyOf：它对 null 值抛 NPE，而上面恰好会把 JSON null 放成 null。
        // 断点里出现一个 null（某一步没跑）是正常情况，不该让整个详情接口 500。
        return steps.isEmpty() ? null : java.util.Collections.unmodifiableMap(steps);
    }
}
