package com.diewei.admin.deletion;

import com.diewei.application.admin.deletion.AdminDeletionService;
import com.diewei.application.admin.deletion.AdminDeletionViews;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.context.TenantContext;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台「账号注销申请」接口（第 9 批，契约 §30 {@code /admin/deletion-requests**}）。
 *
 * <p><b>这里没有任何「删除数据」的代码</b>：立即执行是把 {@code execute_at} 提前到当前时刻，
 * 让现有的 {@code AccountDeletionSweeper}（每 10 分钟）照常捞走，再由
 * {@code JobType.DELETION} → {@code AccountPurgeService} 按外键拓扑序清理 44 张业务表 +
 * 脱敏三张事实表。理由：删一个账号要几分钟、跨四十多张表、要能断点续跑，
 * 它不可能在任何 HTTP 线程里做完；而「后台强删」若另写一套级联，
 * 迟早会出现「后台删漏了两张表」这种只在合规审计时才发现的窟窿。
 *
 * <p><b>立即执行返回 202 而不是 200</b>：契约写死此状态码，语义也正确——
 * 请求已受理，删除发生在下一轮扫描（≤10 分钟），此刻数据还在。
 */
@RestController
@RequestMapping("/api/v1/admin/deletion-requests")
@RequiredArgsConstructor
public class AdminDeletionController {

    private final AdminDeletionService adminDeletionService;

    /**
     * 注销申请列表（契约 {@code GET /admin/deletion-requests}）。
     *
     * <p>{@code status} 用契约词表（{@code COOLING/RUNNING/SUCCEEDED/FAILED/CANCELLED}），
     * 服务层负责把 {@code COOLING} 反向展开成库里的 {@code PENDING} 与 {@code SCHEDULED}——
     * 直接拿 {@code COOLING} 去查库会永远返回空列表。
     */
    @GetMapping
    @RequirePermission(PermissionCode.DELETION_READ)
    public ApiResponse<AdminDeletionViews.DeletionRequestList> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long userId,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(adminDeletionService.list(status, userId, page, size));
    }

    /**
     * 立即执行注销（契约 {@code POST /admin/deletion-requests/{id}/execute}，<b>202</b>）。
     *
     * <p>错误码：不存在 1904、已执行 1905、原因不足 2012、
     * <b>二次确认不符 2006</b>。2006 本是「管理员不能对自己执行该操作」，
     * 这里借它表达「调用方没能证明自己知道在删谁」——{@code confirmSubjectHash}
     * 与目标 {@code subject_hash} 对不上，说明手上的 id 与要删的人不一致
     * （复制错行、页面数据过期）。删账号不可逆且没有回滚路径，
     * 一次误删的代价远大于让运营多点一次确认；本批又不允许新增错误码，
     * 所以复用语义边界最宽的那一条。
     */
    @PostMapping("/{id}/execute")
    @RequirePermission(PermissionCode.DELETION_WRITE)
    public ResponseEntity<ApiResponse<AdminDeletionViews.DeletionRequestDto>> execute(
            @PathVariable Long id,
            @RequestBody AdminDeletionViews.DeletionExecuteRequest request) {
        AdminDeletionViews.DeletionRequestDto view =
                adminDeletionService.execute(TenantContext.require().userId(), id, request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(view));
    }
}
