package com.diewei.api.memory;

import com.diewei.api.common.Identity;
import com.diewei.api.memory.dto.DeletionTaskCreateRequest;
import com.diewei.application.memory.MemoryService;
import com.diewei.application.memory.MemoryViews;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.CursorPage;
import jakarta.validation.Valid;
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
 * 记忆删除任务接口（契约 §12）。
 *
 * <p>三个接口的共同点：<b>全都异步</b>。删除的记忆可能牵连来源表、版本表与向量列，
 * 做成同步接口会让「删一条」等待数十毫秒到数秒，且中途失败只能给 500。
 * 用任务表 + 队列换来的是：可以重试、可以看进度、可以幂等。
 *
 * <p>注意 {@code POST} 返回 <b>202</b>（已受理，未完成），不是 200/201。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class MemoryDeletionController {

    private final MemoryService memoryService;

    /** 发起删除任务（202 Accepted）。 */
    @PostMapping("/memory-deletion-tasks")
    public ResponseEntity<ApiResponse<MemoryViews.DeletionTaskView>> create(
            @Valid @RequestBody DeletionTaskCreateRequest request) {
        MemoryViews.DeletionTaskView view = memoryService.createDeletionTask(
                Identity.tenantId(), Identity.userId(), request.agentId(),
                request.scopeType(), request.targetId(),
                request.rangeFromSeq(), request.rangeToSeq());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(view));
    }

    /** 查询删除任务（含三个进度计数）。 */
    @GetMapping("/memory-deletion-tasks/{id}")
    public ApiResponse<MemoryViews.DeletionTaskView> get(@PathVariable Long id) {
        return ApiResponse.ok(memoryService.getDeletionTask(Identity.tenantId(), id));
    }

    /** 删除任务列表（游标倒序）。 */
    @GetMapping("/memory-deletion-tasks")
    public ApiResponse<CursorPage<MemoryViews.DeletionTaskView>> list(
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(memoryService.listDeletionTasks(Identity.tenantId(), cursor, limit));
    }
}
