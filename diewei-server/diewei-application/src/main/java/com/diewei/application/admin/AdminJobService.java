package com.diewei.application.admin;

import com.diewei.application.knowledge.KnowledgeMappings;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.system.entity.AsyncJob;
import com.diewei.domain.system.entity.JobExecutionLog;
import com.diewei.domain.system.mapper.AsyncJobMapper;
import com.diewei.domain.system.mapper.JobExecutionLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 后台任务中心（契约 §28）。
 *
 * <p><b>本批只做只读的两个视图：</b>{@code GET /admin/knowledge/jobs}
 * （知识库解析/向量化任务）与 {@code GET /admin/jobs} 的通用筛选能力。
 * 重试（{@code POST /admin/jobs/{id}/retry}）、审计日志等其余后台接口
 * 属于第 9 批「后台接口 + RBAC」——本批把它们的分页与脱敏地基先打好，
 * 但不对外暴露写操作：一个没有 RBAC 的后台重试按钮等于给所有人开了
 * 一个「让别人的任务重新消耗上游 token」的开关。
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

    private final AsyncJobMapper jobMapper;
    private final JobExecutionLogMapper executionMapper;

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
