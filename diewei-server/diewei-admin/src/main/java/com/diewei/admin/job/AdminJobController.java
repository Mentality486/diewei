package com.diewei.admin.job;

import com.diewei.application.admin.AdminJobService;
import com.diewei.application.admin.AdminViews;
import com.diewei.application.knowledge.KnowledgeMappings;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.context.TenantContext;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 后台「异步任务中心」接口（第 9 批）。
 *
 * <p>三个端点：通用列表、详情、人工重试。
 *
 * <p><b>{@code tenantId} 不是查询参数</b>：契约 {@code GET /admin/jobs} 只给了
 * {@code jobType / status / userId / from / to} 五个筛选条件。管理员看的是全平台任务
 * （排障对象就是「某个用户的某个任务失败了」），限租户会让这个页面失去意义；
 * 而「按用户筛」用 {@code userId} 已经够用，且它匹配的是载荷里的 {@code userId}
 * 而不是身份上下文——管理员身份本来就没有租户。
 *
 * <p><b>重试是写操作，权限码用 {@code job:write}</b>：它会让上游重新消耗一次 token。
 * 原因必填（≥5 字符）并进审计，这样「谁在什么时候让哪条任务重跑了一遍」可查。
 */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminJobController {

    private final AdminJobService jobService;

    /**
     * 任务列表（{@code GET /admin/jobs}）。
     *
     * <p>{@code jobType} 为空表示全部类型；给了值则按契约词表（{@code CONV_SUMMARY} /
     * {@code DOC_PARSE} / {@code DOC_EMBED} / {@code MEMORY_EMBED} …）转成库词表再查。
     * 认不出的类型直接报 1001，不静默返回空——后台筛选条件写错时空列表会被
     * 误读成「没有失败任务」。
     */
    @GetMapping("/jobs")
    @RequirePermission(PermissionCode.JOB_READ)
    public ApiResponse<AdminViews.JobList> list(
            @RequestParam(required = false) String jobType,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        List<String> dbTypes = dbTypesOf(jobType);
        return ApiResponse.ok(jobService.list(dbTypes, status, null, userId, from, to, page, size));
    }

    /** 任务详情（{@code GET /admin/jobs/{id}}）：含尝试记录，但载荷只给键名、堆栈只给摘要。 */
    @GetMapping("/jobs/{id}")
    @RequirePermission(PermissionCode.JOB_READ)
    public ApiResponse<AdminViews.JobDetailView> detail(@PathVariable Long id) {
        return ApiResponse.ok(jobService.detail(id));
    }

    /**
     * 人工重试（{@code POST /admin/jobs/{id}/retry}）。
     *
     * <p>只有失败 / 死信 / 已取消的任务可以重试（否则 1902），
     * 剩余次数为 0 且不重置时报 1903。重试会在队列里新增一条执行记录，
     * 原任务保留失败状态作为历史——这正是契约声明「本接口不幂等」的原因。
     */
    @PostMapping("/jobs/{id}/retry")
    @RequirePermission(PermissionCode.JOB_WRITE)
    public ApiResponse<AdminViews.JobView> retry(@PathVariable Long id,
                                                 @RequestBody(required = false) JobRetryCommand command) {
        JobRetryCommand cmd = command == null ? new JobRetryCommand(null, null) : command;
        return ApiResponse.ok(jobService.retry(id, cmd.resetAttempts(), cmd.reason(),
                TenantContext.require().userId()));
    }

    /**
     * 把契约的任务类型词转成库里的 {@code async_job.job_type} 值。
     *
     * <p>为空返回 {@code null}（= 不过滤）。{@code KnowledgeMappings.dbJobType} 对
     * 不认识的取值原样返回，所以这里再比一次库侧枚举全集，认不出就报 1001。
     */
    private static List<String> dbTypesOf(String jobType) {
        if (jobType == null || jobType.isBlank()) {
            return null;
        }
        String dbType = KnowledgeMappings.dbJobType(jobType.trim().toUpperCase(Locale.ROOT));
        if (!DB_JOB_TYPES.contains(dbType)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "不支持的 jobType：" + jobType,
                    Map.of("supportedJobTypes", API_JOB_TYPES));
        }
        return List.of(dbType);
    }

    /** 库侧任务类型全集（与 {@code ck_async_job_type} 的 10 个值一致）。 */
    private static final List<String> DB_JOB_TYPES = List.of(
            "MEMORY_EXTRACT", "SUMMARY", "DOCUMENT_PARSE", "EMBEDDING",
            "ASR", "TTS", "MEDIA_CLEANUP", "EXPORT", "DELETION", "GROWTH_REFRESH");

    /** 契约侧任务类型全集（{@code JobDto.jobType}），用于报错时提示。 */
    private static final List<String> API_JOB_TYPES = List.of(
            "MEMORY_EXTRACT", "CONV_SUMMARY", "DOC_PARSE", "DOC_EMBED", "MEMORY_EMBED",
            "ASR", "TTS", "MEDIA_CLEANUP", "DELETION");

    /**
     * 重试入参（契约 {@code JobRetryRequest}）。
     *
     * <p>{@code resetAttempts} 用包装类型：{@code null} 表示「按默认值处理」（等同 true，
     * 即把尝试次数归零重来），用布尔基本类型会让「没传」和「传了 false」不可区分。
     */
    public record JobRetryCommand(String reason, Boolean resetAttempts) {
    }
}
