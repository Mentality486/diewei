package com.diewei.application.admin;

import com.diewei.application.knowledge.KnowledgeMappings;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.enums.JobType;
import com.diewei.common.port.JobQueue;
import com.diewei.domain.system.entity.AsyncJob;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.entity.JobExecutionLog;
import com.diewei.domain.system.mapper.AsyncJobMapper;
import com.diewei.domain.system.mapper.JobExecutionLogMapper;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.mapper.AppUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 后台任务中心（契约 §28）。
 *
 * <p><b>只读的两个视图</b>：{@code GET /admin/knowledge/jobs}
 * （知识库解析/向量化任务）与 {@code GET /admin/jobs} 的通用筛选能力。
 * 第 9 批补齐了通用列表 {@code GET /admin/jobs}、详情 {@code GET /admin/jobs/{id}}
 * 与人工重试 {@code POST /admin/jobs/{id}/retry}（{@link #retry}）。
 * 写操作从「不做」变成「做，但必须过 RBAC + 必填原因 + 进审计」——
 * 一个没有 RBAC 的后台重试按钮等于给所有人开了一个
 * 「让别人的任务重新消耗上游 token」的开关。
 *
 * <p><b>后台看任务，不看内容</b>：只给「任务是什么、跑到哪、失败原因是什么」，
 * 从不给载荷的值、不给堆栈原文、不给文档正文。三条都在代码里落了：
 * {@code payloadKeys} 只列键名、{@code stackDigest} 原样转出（入库时已是摘要）、
 * 正文列根本不参与查询。
 *
 * <p><b>为什么管理员能看跨租户任务</b>：管理员排障的对象就是「某个用户的
 * 某个任务失败了」。限租户会让这个页面失去意义。但代价是这里不能返回
 * 任何用户内容——这就是为什么载荷只能给键名。
 *
 * <p><b>{@code tenantId} 不来自 {@code TenantContext}</b>：管理员身份没有租户
 * （{@code TenantPrincipal.tenantId} 为 null，且 {@code TenantContext.tenantId()}
 * 在管理员上下文里会抛 {@code FORBIDDEN}）。所以这里所有方法的
 * {@code tenantId} 参数都来自「筛选条件」，不是「当前身份」。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminJobService {

    /** 每页上限：后台表格再大也没人看第 500 行。 */
    public static final int MAX_PAGE_SIZE = 100;
    public static final int DEFAULT_PAGE_SIZE = 20;

    /**
     * 知识库相关任务的库侧类型。
     *
     * <p>只有两个值，但 {@code EMBEDDING} 同时承载「记忆向量化」与
     * 「文档切片向量化」——库里不区分，区别只在载荷里。所以这个视图
     * 会在出口再按载荷细分（{@code DOC_EMBED} / {@code MEMORY_EMBED}），
     * 而记忆向量化任务也会混进来。这是数据的真实形状，不做假过滤：
     * 把 {@code EMBEDDING} 整个排除会让「文档向量化失败」彻底看不见，
     * 那比混进几条记忆任务严重得多。
     */
    private static final List<String> KNOWLEDGE_JOB_TYPES =
            List.of("DOCUMENT_PARSE", "EMBEDDING");

    /** 操作原因的最小长度（第 9 批）：短于它的原因等同于没填。 */
    static final int MIN_REASON_LENGTH = 5;
    /** 与 audit_log.reason 列宽一致，超长让库报错不如在这里挡住。 */
    static final int MAX_REASON_LENGTH = 512;

    private final AsyncJobMapper jobMapper;
    private final JobExecutionLogMapper executionMapper;
    private final JobQueue jobQueue;
    private final AdminAudit adminAudit;
    private final AppUserMapper userMapper;

    /**
     * 知识库任务列表（{@code GET /admin/knowledge/jobs}）。
     *
     * <p>{@code jobType} 只允许契约里那两个知识库类型；
     * 传别的值报 1001 而不是静默返回空——后台筛选条件写错时
     * 空列表会被误读成「没有失败任务」。
     */
    public AdminViews.JobList listKnowledgeJobs(String jobType, String status, Long tenantId,
                                                Long userId, Instant from, Instant to,
                                                Integer page, Integer size) {
        List<String> types;
        if (jobType == null || jobType.isBlank()) {
            types = KNOWLEDGE_JOB_TYPES;
        } else {
            String dbType = KnowledgeMappings.dbJobType(jobType.trim().toUpperCase(Locale.ROOT));
            if (!KNOWLEDGE_JOB_TYPES.contains(dbType)) {
                throw new BizException(ErrorCode.INVALID_PARAM,
                        "该视图只包含知识库任务：" + jobType,
                        Map.of("supportedJobTypes", List.of("DOC_PARSE", "DOC_EMBED")));
            }
            types = List.of(dbType);
        }
        return list(types, status, tenantId, userId, from, to, page, size);
    }

    /** 通用列表（第 9 批的 {@code GET /admin/jobs} 直接复用）。 */
    public AdminViews.JobList list(List<String> dbTypes, String status, Long tenantId,
                                   Long userId, Instant from, Instant to,
                                   Integer page, Integer size) {
        String dbStatus = status == null || status.isBlank()
                ? null : dbStatusOf(status.trim().toUpperCase(Locale.ROOT));
        int safeSize = size == null || size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        int safePage = page == null || page <= 0 ? 1 : page;

        List<AsyncJob> rows = jobMapper.listPage(dbTypes, dbStatus, tenantId, userId, from, to,
                safeSize, (long) (safePage - 1) * safeSize);
        long total = jobMapper.countPage(dbTypes, dbStatus, tenantId, userId, from, to);

        List<AdminViews.JobView> items = new ArrayList<>();
        if (rows != null) {
            for (AsyncJob job : rows) {
                items.add(AdminViews.JobView.of(job,
                        KnowledgeMappings.apiJobType(job.getJobType(), job.getPayload()),
                        JsonPayloadKeys.longOf(job.getPayload(), "userId")));
            }
        }
        return AdminViews.JobList.of(items, total, safePage, safeSize);
    }

    /** 任务详情（含尝试记录，无堆栈原文）。第 9 批的 {@code GET /admin/jobs/{id}} 复用。 */
    public AdminViews.JobDetailView detail(Long jobId) {
        AsyncJob job = jobId == null ? null : jobMapper.findById(jobId);
        if (job == null) {
            throw new BizException(ErrorCode.JOB_NOT_FOUND, "任务不存在", Map.of("jobId", jobId));
        }
        AdminViews.JobView view = AdminViews.JobView.of(job,
                KnowledgeMappings.apiJobType(job.getJobType(), job.getPayload()),
                JsonPayloadKeys.longOf(job.getPayload(), "userId"));
        List<JobExecutionLog> executions = executionMapper.listByJob(jobId);
        return AdminViews.JobDetailView.of(view,
                AdminViews.payloadKeysOf(job.getPayload()),
                AdminViews.ExecutionView.of(executions));
    }

    /**
     * 人工重试一条失败任务（{@code POST /admin/jobs/{id}/retry}，第 9 批）。
     *
     * <p><b>为什么是「新入队一条任务」而不是「把原行改回 PENDING」</b>：
     * {@code AsyncJobMapper.resetForRetry} 能把原行改回 PENDING，但改完
     * <b>没有任何东西会去叫醒 worker</b>——这条消息的真相源虽然只是
     * {@code async_job.payload}，worker 仍需要一条 Stream 消息才会认领该行
     * （{@code WorkerRuntime} 只消费 Stream，不扫表；{@code StreamConsumer.claimStale}
     * 也只能捞回已经进过 PEL 的消息，捞不回「从未投递过」的行）。
     * 可以投递的端口只有 {@link JobQueue#enqueue}，而它插的是新行。
     * 两者只能选一个：要么留下一条永远停在 PENDING 的僵尸行（后台列表里
     * 那条任务会一直显示「排队中」，比报错更误导运维），要么承认重试
     * 产生一条新的任务记录。契约的幂等说明原文就是「重试会新增一次执行
     * 记录，不幂等」，所以选后者：原行保留 FAILED / DEAD_LETTER 作为历史，
     * 新行从 attempts=0 开始跑。
     *
     * <p><b>{@code resetAttempts} 的含义</b>（两者都是「新行」）：
     * {@code true}（默认）→ 新行拿满 {@code maxAttempts} 全额预算，对应
     * 「把尝试次数归零重来」；{@code false} → 新行只拿「原任务剩下的额度」
     * （{@code maxAttempts - attempts}，至少 1），对应「接着用剩下的次数」。
     * 后者在剩余额度已经为 0 时直接报 1903，不投一条注定再死一次的队列。
     *
     * @param jobId         原任务 id
     * @param resetAttempts 是否重置尝试次数（null 视为 true）
     * @param reason        操作原因，≥5 字符，必填并进审计
     * @param adminId       当前管理员 id（来自 SecurityContext）
     * @return 新入队的那条任务视图（状态 PENDING、attempts 0）
     */
    @Transactional
    public AdminViews.JobView retry(Long jobId, Boolean resetAttempts, String reason, Long adminId) {
        String cleanReason = requireReason(reason);

        AsyncJob job = jobId == null ? null : jobMapper.findById(jobId);
        if (job == null) {
            // 用可变 Map 而不是 Map.of：Map.of 不接受 null 值，jobId 为 null 时
            // 会在抛业务异常的路上先抛一个没有上下文的 NullPointerException，
            // 把「任务不存在」变成 500。
            Map<String, Object> notFound = new LinkedHashMap<>();
            notFound.put("jobId", jobId);
            throw new BizException(ErrorCode.JOB_NOT_FOUND, "任务不存在", notFound);
        }

        // 只有三种「已经停下来」的状态可以重试。PENDING / RUNNING 的任务
        // 再投一次会让同一件事被两个 worker 同时做一遍。
        String dbStatus = job.getStatus();
        if (!AsyncJob.STATUS_FAILED.equals(dbStatus)
                && !AsyncJob.STATUS_DEAD_LETTER.equals(dbStatus)
                && !AsyncJob.STATUS_CANCELLED.equals(dbStatus)) {
            throw new BizException(ErrorCode.JOB_STATE_INVALID,
                    "只有失败、死信或已取消的任务可以重试",
                    Map.of("jobId", jobId,
                            "status", KnowledgeMappings.apiJobStatus(dbStatus),
                            "supportedStatus", List.of("FAILED", "DEAD", "CANCELLED")));
        }

        int attemptsBefore = job.getAttempts() == null ? 0 : job.getAttempts();
        int maxAttempts = job.getMaxAttempts() == null || job.getMaxAttempts() <= 0
                ? 1 : job.getMaxAttempts();
        boolean reset = resetAttempts == null || resetAttempts;
        int budget;
        if (reset) {
            budget = maxAttempts;
        } else {
            int remaining = maxAttempts - attemptsBefore;
            if (remaining <= 0) {
                throw new BizException(ErrorCode.JOB_RETRY_EXHAUSTED,
                        "任务重试次数已用尽，如需继续请重置尝试次数",
                        Map.of("jobId", jobId, "attempts", attemptsBefore, "maxAttempts", maxAttempts));
            }
            budget = remaining;
        }

        JobType jobType;
        try {
            jobType = JobType.valueOf(job.getJobType());
        } catch (IllegalArgumentException | NullPointerException e) {
            // 库里有 check 约束限制 10 个值，正常到不了这里；真到了说明库被人改过，
            // 明确报错比抛一个没有上下文的 IllegalArgumentException 好排障。
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "任务类型无法识别：" + job.getJobType(),
                    Map.of("jobId", jobId, "jobType", job.getJobType()));
        }

        // 去重键必须唯一：ux_async_job_dedup 对 PENDING/RUNNING/SUCCEEDED 都占位，
        // 用固定键会让同一条任务只能重试一次。带随机后缀保证每次都能入队。
        String dedupKey = "admin-retry:" + jobId + ":" + UUID.randomUUID();
        boolean enqueued = jobQueue.enqueue(jobType, job.getTenantId(), dedupKey,
                job.getPayload(), job.getPriority() == null ? 5 : job.getPriority(), budget);
        if (!enqueued) {
            throw new BizException(ErrorCode.CONFLICT,
                    "重试任务入队冲突，请稍后重试",
                    Map.of("jobId", jobId, "dedupKey", dedupKey));
        }

        AsyncJob created = jobMapper.findActiveByDedup(job.getJobType(), dedupKey);
        if (created == null) {
            // 入队返回 true 说明行已经落库，但 findActiveByDedup 只认 PENDING/RUNNING：
            // 极快的情况下 worker 已经领走并跑完（行已 SUCCEEDED），于是这里查不到。
            // 不返回一条拼出来的假视图，也不静默返回 null——如实告诉调用方去刷新列表。
            log.warn("任务重试已入队但读不回新行：jobId={} dedupKey={}", jobId, dedupKey);
            throw new BizException(ErrorCode.CONFLICT,
                    "重试任务已入队但暂不可读，请稍后刷新列表",
                    Map.of("jobId", jobId));
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("jobType", KnowledgeMappings.apiJobType(created.getJobType(), created.getPayload()));
        detail.put("previousStatus", KnowledgeMappings.apiJobStatus(dbStatus));
        detail.put("attemptsBefore", attemptsBefore);
        detail.put("maxAttemptsBefore", maxAttempts);
        detail.put("resetAttempts", reset);
        detail.put("newJobId", created.getId());
        detail.put("tenantId", job.getTenantId());
        adminAudit.record(null, adminId, actorNameOf(adminId), "ADMIN_JOB_RETRY",
                "async_job", jobId, AuditLog.RESULT_SUCCESS, cleanReason, detail);

        return AdminViews.JobView.of(created,
                KnowledgeMappings.apiJobType(created.getJobType(), created.getPayload()),
                JsonPayloadKeys.longOf(created.getPayload(), "userId"));
    }

    /**
     * 原因必填校验（第 9 批）。
     *
     * <p>后台的每个写操作都要留「为什么」，否则事后只有一条「谁在什么时候
     * 点了重试」。短于 5 个字符的原因等同于没填（「测试」「试试」「aaa」），
     * 所以按长度挡掉。
     */
    static String requireReason(String reason) {
        if (reason == null || reason.trim().length() < MIN_REASON_LENGTH) {
            throw new BizException(ErrorCode.REASON_REQUIRED,
                    "必须填写操作原因（至少 " + MIN_REASON_LENGTH + " 个字符），它会进审计日志");
        }
        String cleaned = reason.trim();
        if (cleaned.length() > MAX_REASON_LENGTH) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "操作原因最多 " + MAX_REASON_LENGTH + " 个字符",
                    Map.of("length", cleaned.length(), "maxLength", MAX_REASON_LENGTH));
        }
        return cleaned;
    }

    /** 审计里的操作人显示名：优先昵称，回退邮箱；查不到就留空（审计不因取名失败而失败）。 */
    private String actorNameOf(Long adminId) {
        if (adminId == null) {
            return null;
        }
        AppUser admin = userMapper.findById(adminId);
        if (admin == null) {
            return null;
        }
        String displayName = admin.getDisplayName();
        return displayName != null && !displayName.isBlank() ? displayName : admin.getEmail();
    }

    /**
     * 契约词表的状态 → 库词表。
     *
     * <p>为什么不复用 {@code apiJobStatus} 的反向：那个方法只处理
     * {@code SUCCEEDED/DEAD_LETTER} 两处差异，反向时还需要拒绝
     * 库里有、契约没有的值。显式写一遍比「猜一个逆函数」更不容易错。
     */
    private static String dbStatusOf(String apiStatus) {
        return switch (apiStatus) {
            case "PENDING" -> AsyncJob.STATUS_PENDING;
            case "RUNNING" -> AsyncJob.STATUS_RUNNING;
            case "SUCCESS" -> AsyncJob.STATUS_SUCCEEDED;
            case "FAILED" -> AsyncJob.STATUS_FAILED;
            case "DEAD" -> AsyncJob.STATUS_DEAD_LETTER;
            case "CANCELLED" -> AsyncJob.STATUS_CANCELLED;
            default -> throw new BizException(ErrorCode.INVALID_PARAM,
                    "不支持的 status：" + apiStatus,
                    Map.of("supportedStatus", List.of("PENDING", "RUNNING", "SUCCESS",
                            "FAILED", "DEAD", "CANCELLED")));
        };
    }
}
