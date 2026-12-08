package com.diewei.application.admin.audit;

import com.diewei.application.chat.JsonSupport;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.PageQuery;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.mapper.AdminAuditSearchMapper;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 后台审计检索（契约 §29：{@code GET /admin/audit-logs}、{@code GET /admin/audit-logs/{id}}）。
 *
 * <p><b>只读，且必须带时间窗</b>：{@code audit_log} 按 {@code created_at} 做 RANGE 月分区
 * （14 个月分区 + {@code _default}），不带时间范围的查询会扫全部分区。
 * 契约把 {@code from}/{@code to} 标成可选，所以这里补一个默认窗口（最近 7 天）——
 * 这与用户端列表接口「默认第一页」是同一类取舍：默认值要选一个**在后台真会被看**的范围，
 * 而不是「最近 24 小时」（运营翻查问题时很少只看一天）也不是「全部」（等于不裁剪）。
 *
 * <p><b>{@code detail} 在出口按白名单裁剪</b>，见 {@link AdminAuditViews#pruneDetail}。
 * 为什么不在写入侧裁剪：{@code AdminAudit} / {@code BillingAudit} / 认证链路的
 * {@code AuthTx} 各自不知道「后台哪一天会把 detail 拿出来展示」；出口一处收口，
 * 新加的写入方不会因为忘了改而把内容漏出去。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminAuditQueryService {

    /** 不给时间范围时的默认窗口（天）。 */
    private static final int DEFAULT_WINDOW_DAYS = 7;

    /** 契约 {@code actorType} 的三值（库 {@code ck_audit_actor_type} 一致）。 */
    private static final List<String> ACTOR_TYPES = List.of("USER", "ADMIN", "SYSTEM");

    /** 契约 {@code result} 的三值（库 {@code ck_audit_result} 一致）。 */
    private static final List<String> RESULTS = List.of("SUCCESS", "FAILURE", "DENIED");

    private final AdminAuditSearchMapper searchMapper;
    private final Clock clock;

    /**
     * 审计列表（契约 {@code GET /admin/audit-logs}）。
     *
     * @param from 时间起（含）。为 null 时取 {@code to} 往前 7 天
     * @param to   时间止（<b>不含</b>）。为 null 时取当前时刻
     */
    public AdminAuditViews.AuditLogList list(String actorType, Long actorId, String action,
                                             String resourceType, String result, String keyword,
                                             Instant from, Instant to,
                                             Integer page, Integer size) {
        PageQuery pq = PageQuery.of(page, size);

        String normalizedActor = AdminAuditViews.normalizeUpper(actorType);
        if (normalizedActor != null && !ACTOR_TYPES.contains(normalizedActor)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "actorType 取值非法，允许：" + String.join("/", ACTOR_TYPES));
        }
        String normalizedResult = AdminAuditViews.normalizeUpper(result);
        if (normalizedResult != null && !RESULTS.contains(normalizedResult)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "result 取值非法，允许：" + String.join("/", RESULTS));
        }

        Instant end = to == null ? clock.instant() : to;
        Instant start = from == null ? end.minus(Duration.ofDays(DEFAULT_WINDOW_DAYS)) : from;
        if (!start.isBefore(end)) {
            // 空窗口会让分区裁剪退化成「扫全部」，且结果必然是空——直接拒更诚实
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "from 必须早于 to（时间为半开区间 [from, to)）",
                    Map.of("from", start.toString(), "to", end.toString()));
        }

        String trimmedKeyword = keyword == null || keyword.isBlank() ? null : keyword.trim();
        String trimmedAction = blankToNull(action);
        String trimmedResource = blankToNull(resourceType);

        List<AuditLog> rows = searchMapper.listPage(normalizedActor, actorId, trimmedAction,
                trimmedResource, normalizedResult, trimmedKeyword,
                start, end, pq.size(), pq.offset());
        long total = searchMapper.countPage(normalizedActor, actorId, trimmedAction,
                trimmedResource, normalizedResult, trimmedKeyword, start, end);

        List<AdminAuditViews.AuditLogDto> items = new ArrayList<>(rows.size());
        for (AuditLog row : rows) {
            items.add(AdminAuditViews.AuditLogDto.of(row));
        }
        return new AdminAuditViews.AuditLogList(items, total, pq.page(), pq.size());
    }

    /**
     * 审计详情（契约 {@code GET /admin/audit-logs/{id}}）。
     *
     * <p>找不到抛 {@code NOT_FOUND}（契约 errors 里的 1004），而不是 200 + null：
     * 「这条审计不存在」与「查到了但没细节」是两件事，前者通常说明 id 抄错了。
     *
     * <p>{@code detail} 先解析成树再按白名单裁剪。解析失败时给 {@code null} 而不是抛错：
     * 审计表里可能有历史脏数据（早期写入方直接拼字符串），
     * 一条坏数据不该让整个详情页 500。
     */
    public AdminAuditViews.AuditLogDetailDto detail(Long id) {
        if (id == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "审计日志 ID 不能为空");
        }
        AuditLog row = searchMapper.findByIdAnyPartition(id);
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "审计日志不存在",
                    Map.of("auditLogId", id));
        }
        return new AdminAuditViews.AuditLogDetailDto(
                AdminAuditViews.AuditLogDto.of(row),
                prune(row.getDetail()),
                row.getUserAgent()
        );
    }

    /**
     * 把 {@code detail} 的 JSON 文本解析成树，再按白名单裁剪成扁平 Map。
     *
     * <p>二次裁剪（先解析成 {@code Map} 再走 {@code pruneDetail}）而不是直接对文本做
     * 正则：文本层面的判断会被转义、嵌套、Unicode 各种写法绕过，
     * 解析成结构后再按 key 取舍才是可靠的。
     */
    private static Map<String, Object> prune(String detailJson) {
        if (detailJson == null || detailJson.isBlank()) {
            return null;
        }
        JsonNode node = JsonSupport.readTree(detailJson);
        if (node == null || !node.isObject()) {
            return null;
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        node.fields().forEachRemaining(entry -> {
            JsonNode value = entry.getValue();
            if (value.isTextual()) {
                raw.put(entry.getKey(), value.asText());
            } else if (value.isNumber()) {
                raw.put(entry.getKey(), value.numberValue());
            } else if (value.isBoolean()) {
                raw.put(entry.getKey(), value.asBoolean());
            } else if (value.isNull()) {
                raw.put(entry.getKey(), null);
            }
            // 嵌套对象与数组刻意忽略：detail 里出现树结构说明写入方放错了东西，
            // 出口不该替它做递归提取（见 AdminAuditViews#pruneDetail 注释）
        });
        return AdminAuditViews.pruneDetail(raw);
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim();
    }
}
