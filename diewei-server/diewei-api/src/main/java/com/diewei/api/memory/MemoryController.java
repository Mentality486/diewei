package com.diewei.api.memory;

import com.diewei.api.common.Identity;
import com.diewei.api.memory.dto.MemoryCreateRequest;
import com.diewei.api.memory.dto.MemoryLockRequest;
import com.diewei.api.memory.dto.MemorySearchRequest;
import com.diewei.api.memory.dto.MemoryUpdateRequest;
import com.diewei.application.memory.MemoryService;
import com.diewei.application.memory.MemoryViews;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.CursorPage;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 记忆相关接口（契约 §10）：增删改查、语义检索、锁定。
 *
 * <p>本控制器只管「HTTP 形状 ↔ 应用层入参」，所有校验与越权判断在
 * {@link MemoryService}。注意 {@code GET /memories/{id}} 与
 * {@code DELETE /memories/{id}} 不带 {@code agentId}——租户由登录态决定，
 * 归属校验在服务层用 {@code memory.tenant_id} 完成，<b>不要</b>在这里补
 * agentId 参数，那会让前端以为可以跨 Agent 读记忆。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class MemoryController {

    private final MemoryService memoryService;

    /** 记忆列表（契约 {@code GET /agents/{id}/memories}，游标分页）。 */
    @GetMapping("/agents/{id}/memories")
    public ApiResponse<CursorPage<MemoryViews.MemoryView>> list(
            @PathVariable Long id,
            @RequestParam(required = false) String memoryType,
            @RequestParam(required = false) String factStatus,
            @RequestParam(required = false) String layerType,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(memoryService.list(
                Identity.tenantId(), Identity.userId(), id,
                memoryType, factStatus, layerType, cursor, limit));
    }

    /** 手动新增记忆（契约 201）。 */
    @PostMapping("/agents/{id}/memories")
    public ResponseEntity<ApiResponse<MemoryViews.MemoryView>> create(
            @PathVariable Long id,
            @Valid @RequestBody MemoryCreateRequest request) {
        MemoryViews.MemoryView view = memoryService.create(
                Identity.tenantId(), Identity.userId(), id,
                request.memoryType(), request.memoryKey(), request.memoryContent(),
                request.layerType(), request.isSensitive());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    /** 记忆详情（含原文，不受 is_sensitive 遮罩影响）。 */
    @GetMapping("/memories/{id}")
    public ApiResponse<MemoryViews.MemoryView> get(@PathVariable Long id) {
        return ApiResponse.ok(memoryService.get(Identity.tenantId(), id));
    }

    /** 编辑记忆（用户编辑：confidence→1.0、写 memory_version）。 */
    @PatchMapping("/memories/{id}")
    public ApiResponse<MemoryViews.MemoryView> update(
            @PathVariable Long id,
            @Valid @RequestBody MemoryUpdateRequest request) {
        return ApiResponse.ok(memoryService.update(
                Identity.tenantId(), Identity.userId(), id,
                request.memoryContent(), request.memoryKey() == null ? null : request.memoryKey().value(),
                // 契约里 memoryKey 是「可选」：不传=保持不变，传 null=清空槽位。
                // PatchField 就是为区分这两者而存在的（D-059）；它本身为 null 即「没传」。
                request.memoryKey() != null,
                request.layerType(), request.isSensitive(), request.versionNo()));
    }

    /**
     * 删除单条记忆（契约返回删除任务）。
     *
     * <p>同一个 memoryId 已有进行中的删除任务时返回那个任务（契约 idem 声明），
     * 由 {@code createDeletionTask} 内部的 {@code findInProgress} 保证。
     */
    @DeleteMapping("/memories/{id}")
    public ApiResponse<MemoryViews.DeletionTaskView> delete(@PathVariable Long id) {
        return ApiResponse.ok(memoryService.deleteSingleMemory(
                Identity.tenantId(), Identity.userId(), id));
    }

    /** 语义检索（pgvector halfvec + HNSW）。 */
    @PostMapping("/agents/{id}/memories/search")
    public ApiResponse<CursorPage<MemoryViews.MemorySearchHitView>> search(
            @PathVariable Long id,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit,
            @Valid @RequestBody MemorySearchRequest request) {
        List<MemoryViews.MemorySearchHitView> hits = memoryService.search(
                Identity.tenantId(), Identity.userId(), id,
                request.query(), request.limit(), request.memoryTypes());
        // 检索不是「翻页浏览」：pgvector 每次都要重新算 top-k，cursor 对它没有语义。
        // 这里仍返回 CursorPage 形状（契约如此），但 nextCursor 恒为 null、hasMore 恒 false，
        // 免得前端以为翻下一页还能拿到更多（其实拿到的是另一批不相关的）。
        return ApiResponse.ok(CursorPage.of(hits, null));
    }

    /**
     * 锁定 / 解锁记忆。
     *
     * <p>请求体是<b>批量</b>（{@code memoryIds} 1~50 条），而契约响应模型是单条
     * {@code MemoryDto}。这里返回批次里第一条，作为「已生效」的代表——语义上
     * 本接口的成功与否由 {@code locked} 是否落到全部 id 决定，单条响应只是回执。
     * 不改成返回列表：改了要动契约（四份生成物 + OpenAPI 校验），而前端拿到的
     * 仍然是「刚锁的那批里的一条」，够用。
     */
    @PostMapping("/agents/{id}/memories/lock")
    public ApiResponse<MemoryViews.MemoryView> lock(
            @PathVariable Long id,
            @Valid @RequestBody MemoryLockRequest request) {
        List<MemoryViews.MemoryView> views = memoryService.lock(
                Identity.tenantId(), Identity.userId(), id,
                request.memoryIds(), Boolean.TRUE.equals(request.locked()));
        return ApiResponse.ok(views.get(0));
    }
}
