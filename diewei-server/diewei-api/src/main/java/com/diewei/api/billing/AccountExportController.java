package com.diewei.api.billing;

import com.diewei.api.common.Identity;
import com.diewei.application.billing.AccountExportService;
import com.diewei.application.billing.ExportRequestView;
import com.diewei.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 数据导出（契约 §account）：发起异步导出、查询最近一次导出状态。
 *
 * <p><b>发起返回 202</b>：导出是「受理一个未来的动作」，真正的生成在 worker 里异步进行，
 * 立即返回的不是一个已存在的导出资源，而是一个 {@code PROCESSING} 的任务句柄。
 *
 * <p><b>为什么不需要请求体</b>：导出的是「当前用户自己的全部数据」，范围由身份决定，
 * 客户端无需也不能指定导出谁的数据（租户/用户一律取自 {@link Identity}，不信前端入参）。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class AccountExportController {

    private final AccountExportService accountExportService;

    /** 发起数据导出（契约 {@code POST /account/export-request}，202）。已有进行中任务则返回它。 */
    @PostMapping("/account/export-request")
    public ResponseEntity<ApiResponse<ExportRequestView>> request() {
        ExportRequestView view = accountExportService.begin(Identity.tenantId(), Identity.userId());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(view));
    }

    /** 查询最近一次导出状态（契约 {@code GET /account/export-request}）。未发起过时 data 为 null。 */
    @GetMapping("/account/export-request")
    public ApiResponse<ExportRequestView> status() {
        return ApiResponse.ok(accountExportService.status(Identity.tenantId(), Identity.userId()));
    }
}
