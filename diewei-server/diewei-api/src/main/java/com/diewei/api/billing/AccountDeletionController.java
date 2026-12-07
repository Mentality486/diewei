package com.diewei.api.billing;

import com.diewei.api.billing.dto.AccountDeletionRequest;
import com.diewei.api.common.Identity;
import com.diewei.application.billing.AccountDeletionService;
import com.diewei.application.billing.AccountDeletionView;
import com.diewei.common.api.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 账号注销（契约 §account）：申请、查状态、撤销。
 *
 * <p><b>这三个端点在 {@code PENDING_DELETION} 状态下必须仍可调用</b>（1103 的例外）。
 * 现状是安全的：1103 只在 {@code AuthService} 的登录/刷新路径上抛，
 * 过滤器链不拦。但这条不能靠「碰巧如此」维持——所以这里明确写下：
 * <b>若将来有人把「账号注销处理中」提到 {@code TenantContextFilter}/{@code AuthorizationFilter}
 * 做全局拦截，这三个端点会一起失效，用户在冷静期内将无法撤销自己的注销申请。</b>
 * 冷静期设计的全部价值就在于「能反悔」，撤销不了的话它就是个延迟执行的删除。
 *
 * <p><b>申请返回 202 而不是 201</b>：契约写死 {@code status=202}。语义是
 * 「你的请求已受理，真正的删除将在冷静期后异步执行」——创建的是一个「未来的动作」，
 * 不是立刻存在的资源。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class AccountDeletionController {

    private final AccountDeletionService accountDeletionService;

    /**
     * 提交注销申请（契约 {@code POST /account/deletion-request}，202）。
     *
     * <p>密码错 1907、已在冷静期 1906、重复并发 1906。
     *
     * <p>把 {@code sessionId()} 一并传下去：服务层用它「保留当前会话、吊销其它设备」。
     * 不传的后果是冷静期内用户被锁在门外、撤销接口永远调不到。
     */
    @PostMapping("/account/deletion-request")
    public ResponseEntity<ApiResponse<AccountDeletionView>> request(
            @Valid @RequestBody AccountDeletionRequest request) {
        AccountDeletionView view = accountDeletionService.request(
                Identity.tenantId(), Identity.userId(), request.password(), request.reason(),
                Identity.sessionId());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(view));
    }

    /** 查询注销状态（契约 {@code GET /account/deletion-request}）。没申请过时 data 为 null。 */
    @GetMapping("/account/deletion-request")
    public ApiResponse<AccountDeletionView> status() {
        return ApiResponse.ok(accountDeletionService.status(Identity.tenantId(), Identity.userId()));
    }

    /**
     * 撤销注销申请（契约 {@code POST /account/deletion-request/cancel}）。
     *
     * <p>已开始执行返 1905（数据正在删，撤回只会得到一个半删账号）；已撤销则幂等返回。
     */
    @PostMapping("/account/deletion-request/cancel")
    public ApiResponse<AccountDeletionView> cancel() {
        return ApiResponse.ok(accountDeletionService.cancel(Identity.tenantId(), Identity.userId()));
    }
}
