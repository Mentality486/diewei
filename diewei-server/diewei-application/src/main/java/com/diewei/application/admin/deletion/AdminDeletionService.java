package com.diewei.application.admin.deletion;

import com.diewei.application.admin.AdminAudit;
import com.diewei.application.admin.user.AdminUserViews;
import com.diewei.application.billing.AccountDeletionMappings;
import com.diewei.application.billing.SubjectHasher;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.PageQuery;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.user.entity.DataDeletionRequest;
import com.diewei.domain.user.mapper.AdminDeletionQueryMapper;
import com.diewei.domain.user.mapper.AppUserMapper;
import com.diewei.domain.user.model.DeletionRequestAdminRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 后台注销申请（契约 §30：{@code /admin/deletion-requests**}）。
 *
 * <p><b>这一类只做「看」与「把冷静期归零」，绝不自己删数据</b>。真正的清理由
 * {@code AccountDeletionSweeper}（{@code @Scheduled} 每 10 分钟）→
 * {@code JobType.DELETION} → {@code AccountPurgeService} 完成，
 * 那里按外键拓扑序清 44 张业务表 + 脱敏三张事实表。这条链路存在的理由很实在：
 * 删一个账号要几分钟、要跨四十多张表、要能断点续跑，它<b>不可能</b>在任何
 * HTTP 线程里做完。后台「立即执行」把 {@code execute_at} 提前到 now，
 * 之后完全复用同一条链路——这样「后台强删」与「到期自然删」的级联逻辑只有一份，
 * 不会出现「后台删漏了两张表」这种只在合规审计时才发现的窟窿。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminDeletionService {

    /** 契约里「还能被撤销」的两个库状态（出口折叠成 COOLING）。 */
    private static final List<String> COOLING_STATUSES =
            List.of(DataDeletionRequest.STATUS_PENDING, DataDeletionRequest.STATUS_SCHEDULED);

    /** 契约 status 枚举到库状态的映射键（用于把 COOLING 展开回两个库值）。 */
    private static final List<String> ALL_API_STATUSES =
            List.of("COOLING", "RUNNING", "SUCCEEDED", "FAILED", "CANCELLED");

    private final AdminDeletionQueryMapper queryMapper;
    private final SubjectHasher subjectHasher;
    private final AdminAudit adminAudit;
    private final AppUserMapper appUserMapper;
    private final Clock clock;

    /**
     * 注销申请列表（契约 {@code GET /admin/deletion-requests}）。
     *
     * <p><b>状态筛选必须做「契约词表 → 库词表」的反向展开</b>：用户按 {@code COOLING}
     * 筛时，库里对应的是 {@code PENDING} 与 {@code SCHEDULED} 两行状态；
     * 若直接拿 {@code COOLING} 去查库，结果永远是空——这是「契约状态是折叠后的
     * 视图」这个设计必然带来的坑，只能在这里显式摊开。
     *
     * <p>邮箱脱敏后返回：后台需要认出「是不是这个用户的申请」，
     * 但不必看到完整邮箱（与用户列表同一脱敏口径）。
     */
    public AdminDeletionViews.DeletionRequestList list(String status, Long userId,
                                                       Integer page, Integer size) {
        PageQuery pq = PageQuery.of(page, size);

        List<String> dbStatuses = dbStatusesOf(status);

        List<DeletionRequestAdminRow> rows =
                queryMapper.listPage(dbStatuses, userId, pq.size(), pq.offset());
        long total = queryMapper.countPage(dbStatuses, userId);

        List<AdminDeletionViews.DeletionRequestDto> items = new ArrayList<>(rows.size());
        for (DeletionRequestAdminRow row : rows) {
            items.add(AdminDeletionViews.of(row, AdminUserViews.maskEmail(row.getUserEmail())));
        }
        return new AdminDeletionViews.DeletionRequestList(items, total, pq.page(), pq.size());
    }

    /**
     * 立即执行注销（契约 {@code POST /admin/deletion-requests/{id}/execute}，<b>202</b>）。
     *
     * <p><b>二次确认为什么复用 {@code ADMIN_CANNOT_MODIFY_SELF}（2006）</b>：
     * 契约给这个接口列的错误码里，唯一语义上接近「拒绝执行这次危险操作」的就是 2006。
     * 它本来用于「管理员不能对自己执行该操作」，用在这里表达的是同一件事——
     * <b>这次请求被系统拦下了，因为调用方没能证明自己知道在删谁</b>。
     * {@code confirmSubjectHash} 与目标 {@code subject_hash} 不一致，说明管理员手上的
     * 那条 id 与他要删的人对不上（复制错行、页面数据过期），这是本接口唯一能防住的误删形态：
     * 删账号不可逆、跨四十多张表、还会连带脱敏三张事实表，误删一次没有回滚路径。
     * 因此宁可借一个语义边界更宽的错误码，也不新增错误码（本批不得改生成文件）。
     *
     * <p><b>盐未配置时（{@code subject_hash} 为 null）一律拒绝</b>：
     * 此时无法做任何二次确认，放行等于「危险操作只剩一个 reason 挡着」。
     * 报 2012（{@code REASON_REQUIRED}）不合适（原因是填了的），
     * 报 2006 更准确——「你没能证明要删谁」。
     *
     * <p><b>只把 {@code execute_at} 提前，不自己删</b>：见类注释。
     * 提前成功后立刻返回 202 与当前视图，真正的执行在下一个扫描周期（≤10 分钟）。
     */
    @Transactional
    public AdminDeletionViews.DeletionRequestDto execute(Long adminId, Long requestId,
                                                         AdminDeletionViews.DeletionExecuteRequest request) {
        String actorName = actorNameOf(adminId);
        if (requestId == null) {
            throw new BizException(ErrorCode.DELETION_REQUEST_NOT_FOUND, "注销申请 ID 不能为空");
        }
        if (request == null) {
            // 缺请求体时不能靠后面 request.reason() 抛 NPE 变成 500
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        String reason = requireReason(request.reason());
        String confirmHash = request.confirmSubjectHash();

        DeletionRequestAdminRow row = queryMapper.findById(requestId);
        if (row == null) {
            throw new BizException(ErrorCode.DELETION_REQUEST_NOT_FOUND, "注销申请不存在",
                    Map.of("deletionRequestId", requestId));
        }

        String dbStatus = row.getStatus();
        if (DataDeletionRequest.STATUS_RUNNING.equals(dbStatus)
                || DataDeletionRequest.STATUS_SUCCEEDED.equals(dbStatus)) {
            throw new BizException(ErrorCode.DELETION_ALREADY_EXECUTED,
                    "该注销申请已开始执行或已完成，无法再次执行",
                    Map.of("status", AccountDeletionMappings.apiStatus(dbStatus)));
        }
        // CANCELLED / FAILED 既不是「已执行」也不该被「提前冷静期」复活：
        // 撤销是用户的意思，失败要由重试链路处理，直接报状态冲突让运营看清现状
        if (DataDeletionRequest.STATUS_CANCELLED.equals(dbStatus)
                || DataDeletionRequest.STATUS_FAILED.equals(dbStatus)) {
            throw new BizException(ErrorCode.CONFLICT,
                    "该注销申请状态为 " + dbStatus + "，不能立即执行；"
                            + "失败的可由重试任务处理，已撤销的需用户重新提交",
                    Map.of("status", AccountDeletionMappings.apiStatus(dbStatus)));
        }

        // 二次确认：confirmSubjectHash 必须与目标一致（见方法注释里的理由）
        String targetHash = row.getSubjectHash();
        if (confirmHash == null || confirmHash.isBlank()) {
            throw new BizException(ErrorCode.ADMIN_CANNOT_MODIFY_SELF,
                    "缺少二次确认 confirmSubjectHash：立即执行注销不可逆，必须与目标 subject_hash 一致",
                    Map.of("deletionRequestId", requestId, "confirmRequired", true));
        }
        if (!subjectHasher.isConfigured() || targetHash == null) {
            // 盐没配就生成不了 hash，此时「确认」无从校验——拒绝而不是放行
            throw new BizException(ErrorCode.ADMIN_CANNOT_MODIFY_SELF,
                    "当前部署未配置 diewei.crypto.subject-salt，无法校验二次确认，"
                            + "请先配置后再执行强制注销",
                    Map.of("deletionRequestId", requestId, "saltConfigured", false));
        }
        if (!targetHash.equals(confirmHash.trim())) {
            throw new BizException(ErrorCode.ADMIN_CANNOT_MODIFY_SELF,
                    "二次确认与目标不匹配：确认值对不上说明要删的对象与页面上显示的不一致，已拒绝执行",
                    Map.of("deletionRequestId", requestId, "subjectMatched", false));
        }

        Instant now = clock.instant();
        int expedited = queryMapper.expedite(requestId, now);
        if (expedited == 0) {
            // 并发：另一个管理员刚把它推进到 RUNNING，或用户刚撤销
            DeletionRequestAdminRow latest = queryMapper.findById(requestId);
            String latestStatus = latest == null ? null : latest.getStatus();
            if (DataDeletionRequest.STATUS_RUNNING.equals(latestStatus)
                    || DataDeletionRequest.STATUS_SUCCEEDED.equals(latestStatus)) {
                throw new BizException(ErrorCode.DELETION_ALREADY_EXECUTED,
                        "该注销申请已开始执行或已完成",
                        Map.of("status", latestStatus));
            }
            throw new BizException(ErrorCode.CONFLICT,
                    "该注销申请状态已变化，请刷新后重试",
                    Map.of("status", latestStatus == null ? "UNKNOWN" : latestStatus));
        }
        queryMapper.noteAdminReason(requestId, "后台强制注销：" + reason);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("deletionRequestId", requestId);
        detail.put("targetUserId", row.getUserId());
        detail.put("scopeType", AdminDeletionViews.apiScope(row.getScopeType()));
        detail.put("previousExecuteAt", row.getExecuteAt() == null
                ? null : row.getExecuteAt().toString());
        detail.put("newExecuteAt", now.toString());
        detail.put("requestStatusBefore", dbStatus);
        adminAudit.record(null, adminId, actorName,
                "ADMIN_DELETION_FORCE_EXECUTE", "data_deletion_request", requestId,
                AuditLog.RESULT_SUCCESS, reason, detail);

        log.warn("后台强制注销 adminId={} requestId={} userId={} 冷静期已归零，等扫描器执行",
                adminId, requestId, row.getUserId());

        DeletionRequestAdminRow after = queryMapper.findById(requestId);
        if (after == null) {
            throw new BizException(ErrorCode.DELETION_REQUEST_NOT_FOUND,
                    "注销申请在执行瞬间消失", Map.of("deletionRequestId", requestId));
        }
        return AdminDeletionViews.of(after, AdminUserViews.maskEmail(after.getUserEmail()));
    }

    // ------------------------------------------------------------------ 内部工具

    /**
     * 契约状态 → 库状态集合。
     *
     * <p>{@code null} 表示不筛。{@code COOLING} 展开成两个库值（见方法调用处的注释）。
     */
    private static List<String> dbStatusesOf(String status) {
        if (status == null || status.isBlank()) {
            return List.of();
        }
        String normalized = status.trim().toUpperCase(java.util.Locale.ROOT);
        return switch (normalized) {
            case "COOLING" -> COOLING_STATUSES;
            case "RUNNING" -> List.of(DataDeletionRequest.STATUS_RUNNING);
            case "SUCCEEDED" -> List.of(DataDeletionRequest.STATUS_SUCCEEDED);
            case "FAILED" -> List.of(DataDeletionRequest.STATUS_FAILED);
            case "CANCELLED" -> List.of(DataDeletionRequest.STATUS_CANCELLED);
            default -> throw new BizException(ErrorCode.INVALID_PARAM,
                    "status 取值非法，允许：" + String.join("/", ALL_API_STATUSES),
                    Map.of("supportedStatus", ALL_API_STATUSES));
        };
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.trim().length() < 5) {
            throw new BizException(ErrorCode.REASON_REQUIRED,
                    "必须填写执行原因（至少 5 个字符），它会进审计日志");
        }
        String trimmed = reason.trim();
        if (trimmed.length() > 500) {
            throw new BizException(ErrorCode.INVALID_PARAM, "执行原因最多 500 字");
        }
        return trimmed;
    }

    /**
     * 取管理员展示名写审计；查不到也不影响主流程（审计丢名字好过整单失败）。
     *
     * <p>与 {@code AdminUserService} 里同名方法同一口径：展示名缺失时退回邮箱，
     * 因为审计表存名字是为了让审计页不必 join {@code app_user}。
     */
    private String actorNameOf(Long adminId) {
        if (adminId == null) {
            return null;
        }
        com.diewei.domain.user.entity.AppUser admin = appUserMapper.findById(adminId);
        if (admin == null) {
            return null;
        }
        if (admin.getDisplayName() != null && !admin.getDisplayName().isBlank()) {
            return admin.getDisplayName().trim();
        }
        return admin.getEmail();
    }
}
