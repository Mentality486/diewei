package com.diewei.api.conversation;

import com.diewei.api.common.Identity;
import com.diewei.api.conversation.dto.ConversationCreateRequest;
import com.diewei.api.conversation.dto.ConversationUpdateRequest;
import com.diewei.application.chat.ConversationCreateCommand;
import com.diewei.application.chat.ConversationListView;
import com.diewei.application.chat.ConversationService;
import com.diewei.application.chat.ConversationView;
import com.diewei.common.api.ApiResponse;
import jakarta.validation.Valid;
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

/**
 * 会话接口（API_SPEC §5.1，7 个端点）。
 *
 * <p><b>列表不返 total</b>（D-044）：用户端是游标分页，{@code count(*)} 在
 * 「按 lastMessageAt 排序 + 大量会话」上比取一页数据还贵，而 app 也用不到总数。
 */
@RestController
@RequestMapping("/api/v1/conversations")
public class ConversationController {

    private final ConversationService conversationService;

    public ConversationController(ConversationService conversationService) {
        this.conversationService = conversationService;
    }

    /** 会话列表。{@code archived} 三态：不传＝全部非删除，true＝只归档，false＝只未归档。 */
    @GetMapping
    public ApiResponse<ConversationListView> list(
            @RequestParam(required = false) Long agentId,
            @RequestParam(required = false) Boolean archived,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(conversationService.list(
                Identity.tenantId(), Identity.userId(), agentId, archived, cursor, limit));
    }

    /** 新建会话。成功 201。 */
    @PostMapping
    public ResponseEntity<ApiResponse<ConversationView>> create(
            @Valid @RequestBody ConversationCreateRequest request) {
        ConversationView view = conversationService.create(
                Identity.tenantId(), Identity.userId(),
                new ConversationCreateCommand(request.agentId(), request.title()));
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    /** 会话详情。 */
    @GetMapping("/{id}")
    public ApiResponse<ConversationView> get(@PathVariable Long id) {
        return ApiResponse.ok(
                conversationService.get(Identity.tenantId(), Identity.userId(), id));
    }

    /** 改名 / 取消归档。 */
    @PatchMapping("/{id}")
    public ApiResponse<ConversationView> update(@PathVariable Long id,
                                                @Valid @RequestBody ConversationUpdateRequest request) {
        return ApiResponse.ok(conversationService.update(
                Identity.tenantId(), Identity.userId(), id,
                request.title(), request.status()));
    }

    /** 归档。幂等：已归档再归档返回成功（客户端重试不该报错）。 */
    @PostMapping("/{id}/archive")
    public ApiResponse<ConversationView> archive(@PathVariable Long id) {
        return ApiResponse.ok(
                conversationService.archive(Identity.tenantId(), Identity.userId(), id));
    }

    /** 取消归档。幂等。 */
    @PostMapping("/{id}/unarchive")
    public ApiResponse<ConversationView> unarchive(@PathVariable Long id) {
        return ApiResponse.ok(
                conversationService.unarchive(Identity.tenantId(), Identity.userId(), id));
    }

    /**
     * 删除会话。
     *
     * <p>{@code mode=soft}（缺省）只打 {@code deleted_at}，可恢复；
     * {@code mode=hard} 真删消息行。两种模式都<b>不删记忆</b>——
     * 记忆属于 Agent，跨会话存在，删一段聊天不该让 Agent 失忆
     * （这条是产品边界，见 DECISION_LOG）。
     */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id,
                                    @RequestParam(defaultValue = "soft") String mode) {
        conversationService.delete(Identity.tenantId(), Identity.userId(), id, mode);
        return ApiResponse.ok();
    }
}
