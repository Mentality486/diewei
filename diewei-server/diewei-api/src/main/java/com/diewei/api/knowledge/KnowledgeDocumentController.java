package com.diewei.api.knowledge;

import com.diewei.api.common.Identity;
import com.diewei.api.knowledge.dto.CompleteUploadRequest;
import com.diewei.api.knowledge.dto.KnowledgeSearchRequest;
import com.diewei.api.knowledge.dto.PresignRequest;
import com.diewei.application.knowledge.KnowledgeDocumentService;
import com.diewei.application.knowledge.KnowledgeSearchService;
import com.diewei.application.knowledge.KnowledgeViews;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.CursorPage;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识库文档与检索接口（契约 §13）：预签名上传、完成确认、列表、详情、删除、重建索引、检索。
 *
 * <p><b>为什么预签名与完成确认是两个接口</b>：文件不经过后端（见
 * {@code MediaService} 的类注释同理），后端只发钥匙、只在完成后回源校验。
 * 合成一个接口做不到——签名的时刻文件还没上传完。
 *
 * <p><b>为什么 {@code complete} 返回 202 而不是 200</b>：契约如此，且语义正确：
 * 这一刻文档只是「已受理、排队解析」，真正可检索要等索引完成。
 * 客户端应该轮询 {@code GET /knowledge/documents/{id}} 直到 {@code READY}。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class KnowledgeDocumentController {

    private final KnowledgeDocumentService documentService;
    private final KnowledgeSearchService searchService;

    /** 文档列表（契约 {@code GET /knowledge/spaces/{id}/documents}，游标分页）。 */
    @GetMapping("/knowledge/spaces/{id}/documents")
    public ApiResponse<CursorPage<KnowledgeViews.DocumentView>> list(
            @PathVariable Long id,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(documentService.list(
                Identity.tenantId(), id, status, cursor, limit));
    }

    /** 申请上传预签名（契约 {@code POST /knowledge/documents/presign}）。 */
    @PostMapping("/knowledge/documents/presign")
    public ApiResponse<KnowledgeDocumentService.PresignView> presign(
            @Valid @RequestBody PresignRequest request) {
        // 契约的 PresignResponse 是独立 schema（documentId/uploadUrl/expiresIn/method/headers），
        // 由应用层直接给一个同名 record，不再包一层视图——包成列表会让前端
        // 为了拿一个 documentId 去解 items[0]，是纯粹的噪声。
        return ApiResponse.ok(documentService.presign(
                Identity.tenantId(), Identity.userId(), request.spaceId(),
                request.fileName(), request.size(), request.mime(), request.sha256()));
    }

    /** 上传完成确认（契约 202）。 */
    @PostMapping("/knowledge/documents/{id}/complete")
    public ResponseEntity<ApiResponse<KnowledgeViews.DocumentView>> complete(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) CompleteUploadRequest request) {
        KnowledgeViews.DocumentView view = documentService.complete(
                Identity.tenantId(), Identity.userId(), id);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(view));
    }

    /** 文档详情。 */
    @GetMapping("/knowledge/documents/{id}")
    public ApiResponse<KnowledgeViews.DocumentView> get(@PathVariable Long id) {
        return ApiResponse.ok(documentService.get(Identity.tenantId(), id));
    }

    /** 删除文档（幂等）。 */
    @DeleteMapping("/knowledge/documents/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        documentService.delete(Identity.tenantId(), Identity.userId(), id);
        return ApiResponse.ok();
    }

    /** 重建索引（契约 202；已有进行中任务时返回当前快照）。 */
    @PostMapping("/knowledge/documents/{id}/reindex")
    public ResponseEntity<ApiResponse<KnowledgeViews.DocumentView>> reindex(
            @PathVariable Long id) {
        KnowledgeViews.DocumentView view = documentService.reindex(
                Identity.tenantId(), Identity.userId(), id);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(view));
    }

    /** 检索（契约 {@code POST /knowledge/search}，向量 0.7 + 关键词 0.3 融合，见 D-100）。 */
    @PostMapping("/knowledge/search")
    public ApiResponse<CursorPage<KnowledgeViews.SearchHitView>> search(
            @RequestParam(required = false) Long agentId,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit,
            @Valid @RequestBody KnowledgeSearchRequest request) {
        return ApiResponse.ok(searchService.search(
                Identity.tenantId(), Identity.userId(), agentId,
                request.spaceId(), request.query(), request.topK()));
    }
}
