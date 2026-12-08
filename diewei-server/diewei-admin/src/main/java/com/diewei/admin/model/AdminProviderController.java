package com.diewei.admin.model;

import com.diewei.application.admin.model.AdminModelViews;
import com.diewei.application.admin.model.AdminProviderService;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.context.TenantContext;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台「模型供应商」接口（第 9 批）。
 *
 * <p>controller 只做「请求体 → 应用层命令」与「应用层视图 → 统一响应」，
 * 不含任何业务判断。这样后台与将来任何第二个入口（脚本、内部工具）复用的是同一套规则。
 *
 * <p><b>身份只从 {@code TenantContext} 取</b>：管理员身份没有租户
 * （{@code app_user.tenant_id} 在 ADMIN 时为 NULL），所以这里只取 {@code userId}
 * 用于审计，绝不调 {@code TenantContext.tenantId()}——那一列对管理员会抛 403。
 */
@RestController
@RequestMapping("/api/v1/admin/model-providers")
@RequiredArgsConstructor
public class AdminProviderController {

    private final AdminProviderService providerService;

    /**
     * 供应商列表。
     *
     * <p>契约没有分页参数：供应商是运营手工维护的少量数据，分页只会让前端多一次翻页。
     */
    @GetMapping
    @RequirePermission(PermissionCode.MODEL_READ)
    public ApiResponse<AdminModelViews.ProviderList> list(@RequestParam(required = false) String status,
                                                          @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(providerService.list(status, keyword));
    }

    /**
     * 新建供应商。
     *
     * <p>返回 201（契约 {@code status=201}）：「新建了一个资源」与「改了一个资源」
     * 在 HTTP 语义上不同，前端据此决定是插入列表行还是替换。
     *
     * <p>请求体里没有密钥字段，也不接受密钥明文——密钥不上后台接口，避免经过浏览器、日志、代理。
     */
    @PostMapping
    @RequirePermission(PermissionCode.MODEL_WRITE)
    public ResponseEntity<ApiResponse<AdminModelViews.ProviderView>> create(
            @RequestBody AdminModelViews.ProviderUpsertCommand command) {
        AdminModelViews.ProviderView view = providerService.create(command, TenantContext.require().userId());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    /**
     * 局部更新供应商：只覆盖请求里出现的字段，{@code code} 不可改。
     */
    @PatchMapping("/{id}")
    @RequirePermission(PermissionCode.MODEL_WRITE)
    public ApiResponse<AdminModelViews.ProviderView> patch(
            @PathVariable Long id,
            @RequestBody AdminModelViews.ProviderUpsertCommand command) {
        return ApiResponse.ok(providerService.patch(id, command, TenantContext.require().userId()));
    }
}
