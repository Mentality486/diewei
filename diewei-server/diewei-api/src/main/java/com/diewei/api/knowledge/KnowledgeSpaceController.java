package com.diewei.api.knowledge;

import com.diewei.api.common.Identity;
import com.diewei.api.knowledge.dto.SpaceCreateRequest;
import com.diewei.application.knowledge.KnowledgeSpaceService;
import com.diewei.application.knowledge.KnowledgeViews;
import com.diewei.common.api.ApiResponse;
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
 * 知识空间接口（契约 §13）：创建、列出、详情、删除。
 *
 * <p><b>为什么列表不分页</b>：契约给的空间列表响应 {@code SpaceList} 只有
 * {@code items}，没有游标。这不是漏了——一个 Agent 的空间数受套餐
 * {@code knowledge_doc_limit} 约束（FREE 是 3 个文档，不是 3 个空间，
 * 但实际使用中空间数不会超过十几个）。做分页会让前端多一层空态处理，
 * 收益为零。真到了有人建几百个空间的那天，这个接口会成为问题，
 * 现在不做是「知道代价并接受」，不是「没想到」。
 *
 * <p><b>为什么这里不需要 agentId 校验注释</b>：{@code GET/DELETE/{id}}
 * 路径上没有 agentId。租户由登录态决定，Agent 归属在服务层用
 * {@code knowledge_space.agent_id + tenant_id} 一起校验——
 * <b>不要</b>在这里补 agentId 参数，那会让前端以为可以跨 Agent 访问空间。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class KnowledgeSpaceController {

    private final KnowledgeSpaceService spaceService;

    /** 空间列表（契约 {@code GET /knowledge/spaces}，不分页）。 */
    @GetMapping("/knowledge/spaces")
    public ApiResponse<KnowledgeViews.SpaceList> list(
            @RequestParam(required = false) Long agentId) {
        return ApiResponse.ok(KnowledgeViews.SpaceList.ofViews(
                spaceService.list(Identity.tenantId(), Identity.userId(), agentId)));
    }

    /** 空间详情（契约 {@code GET /knowledge/spaces/{id}}）。 */
    @GetMapping("/knowledge/spaces/{id}")
    public ApiResponse<KnowledgeViews.SpaceView> get(@PathVariable Long id) {
        return ApiResponse.ok(spaceService.get(Identity.tenantId(), id));
    }

    /** 创建空间（契约 201）。 */
    @PostMapping("/knowledge/spaces")
    public ResponseEntity<ApiResponse<KnowledgeViews.SpaceView>> create(
            @Valid @RequestBody SpaceCreateRequest request) {
        KnowledgeViews.SpaceView view = spaceService.create(
                Identity.tenantId(), Identity.userId(), request.agentId(),
                request.name(), request.description());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    /** 删除空间（幂等：已删或不属于本租户都按成功返回）。 */
    @DeleteMapping("/knowledge/spaces/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        spaceService.delete(Identity.tenantId(), Identity.userId(), id);
        return ApiResponse.ok();
    }
}
