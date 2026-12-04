package com.diewei.api.memory;

import com.diewei.api.common.Identity;
import com.diewei.api.memory.dto.MemoryConfirmRequest;
import com.diewei.api.memory.dto.ResolveConflictRequest;
import com.diewei.application.memory.MemoryConfirmService;
import com.diewei.application.memory.MemoryViews;
import com.diewei.common.api.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 记忆确认与冲突裁决接口（契约 §11）。
 *
 * <p>这五个接口的共同点：都作用在「<b>还没进上下文</b>」的记忆上（FR-MEM-04）。
 * 唯一例外是 {@code confirm}——它把记忆从「等表态」推进到「可注入」。
 *
 * <p>裁决接口<b>刻意不幂等</b>（再裁决返 1403）：裁决会改写两条记忆的事实状态，
 * 重复执行等于允许用户「悄悄改掉上一次的结论」而界面无从察觉。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class MemoryConfirmController {

    private final MemoryConfirmService confirmService;

    /** 待确认列表（无分页：契约 {@code PendingMemoryList} 只有 items）。 */
    @GetMapping("/agents/{id}/memories/pending")
    public ApiResponse<MemoryViews.PendingMemoryList> pending(@PathVariable Long id) {
        return ApiResponse.ok(confirmService.listPending(Identity.tenantId(), Identity.userId(), id));
    }

    /** 确认记忆（可带 editedContent 先修正再确认）。 */
    @PostMapping("/memories/{id}/confirm")
    public ApiResponse<MemoryViews.MemoryView> confirm(
            @PathVariable Long id,
            @Valid @RequestBody MemoryConfirmRequest request) {
        return ApiResponse.ok(confirmService.confirm(
                Identity.tenantId(), Identity.userId(), id, request.editedContent()));
    }

    /** 拒绝记忆（PENDING_CONFIRM → REJECTED，并清向量）。 */
    @PostMapping("/memories/{id}/reject")
    public ApiResponse<MemoryViews.MemoryView> reject(@PathVariable Long id) {
        return ApiResponse.ok(confirmService.reject(Identity.tenantId(), Identity.userId(), id));
    }

    /** 冲突列表（默认只返回 PENDING 的）。 */
    @GetMapping("/agents/{id}/memories/conflicts")
    public ApiResponse<MemoryViews.ConflictList> conflicts(
            @PathVariable Long id,
            @RequestParam(defaultValue = "false") boolean includeResolved) {
        List<MemoryViews.ConflictView> items = confirmService.listConflicts(
                Identity.tenantId(), Identity.userId(), id, includeResolved);
        return ApiResponse.ok(new MemoryViews.ConflictList(items));
    }

    /** 裁决冲突（单事务：胜方 ACTIVE、败方 SUPERSEDED、双方各写一条版本）。 */
    @PostMapping("/memories/conflicts/{id}/resolve")
    public ApiResponse<MemoryViews.ConflictView> resolve(
            @PathVariable Long id,
            @Valid @RequestBody ResolveConflictRequest request) {
        return ApiResponse.ok(confirmService.resolve(
                Identity.tenantId(), Identity.userId(), id,
                request.winnerMemoryId(), request.decision(), request.correctedValue()));
    }
}
