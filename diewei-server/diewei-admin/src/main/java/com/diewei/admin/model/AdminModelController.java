package com.diewei.admin.model;

import com.diewei.application.admin.model.AdminModelService;
import com.diewei.application.admin.model.AdminModelViews;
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
 * 后台「模型目录」接口（第 9 批）。
 *
 * <p>模型与供应商分开两个控制器，因为它们的管理权限粒度与变更频率不同：
 * 供应商是「接哪家上游」的基础配置，模型是「上架哪个版本」的日常运营动作。
 * 合在一个控制器里会让 {@code @RequirePermission} 的粒度被迫拉齐。
 *
 * <p><b>模型 id 用 {@code Long}</b>：库主键是 BIGINT。路径变量宽松接收字符串再转
 * Spring 会直接 400（{@code MethodArgumentTypeMismatchException}），
 * 与契约不一致的是「不存在的 id」必须走 1004 而不是 400——那是查不到资源，不是参数格式错。
 */
@RestController
@RequestMapping("/api/v1/admin/models")
@RequiredArgsConstructor
public class AdminModelController {

    private final AdminModelService modelService;

    /**
     * 模型目录列表（含 DISABLED / DEPRECATED，带能力矩阵）。
     *
     * <p>契约没有分页参数：{@code AdminModelList} 是 {@code items} 结构。
     */
    @GetMapping
    @RequirePermission(PermissionCode.MODEL_READ)
    public ApiResponse<AdminModelViews.AdminModelList> list(
            @RequestParam(required = false) String providerCode,
            @RequestParam(required = false) String modelType,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(modelService.list(providerCode, modelType, status));
    }

    /** 模型详情（按 id，含价格与能力矩阵）；不存在返 1004。 */
    @GetMapping("/{id}")
    @RequirePermission(PermissionCode.MODEL_READ)
    public ApiResponse<AdminModelViews.AdminModelView> get(@PathVariable Long id) {
        return ApiResponse.ok(modelService.get(id));
    }

    /**
     * 新建模型；{@code capabilities} 随请求全量写入 {@code model_capability}。
     */
    @PostMapping
    @RequirePermission(PermissionCode.MODEL_WRITE)
    public ResponseEntity<ApiResponse<AdminModelViews.AdminModelView>> create(
            @RequestBody AdminModelViews.ModelUpsertCommand command) {
        AdminModelViews.AdminModelView view = modelService.create(command, TenantContext.require().userId());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    /**
     * 局部更新模型；改价格只影响后续计量，不回算历史用量。
     */
    @PatchMapping("/{id}")
    @RequirePermission(PermissionCode.MODEL_WRITE)
    public ApiResponse<AdminModelViews.AdminModelView> patch(
            @PathVariable Long id,
            @RequestBody AdminModelViews.ModelUpsertCommand command) {
        return ApiResponse.ok(modelService.patch(id, command, TenantContext.require().userId()));
    }

    /**
     * 连通性测试：真的打一次上游（默认 {@code prompt="ping"}），每次都消耗供应商额度。
     *
     * <p><b>失败也是 200</b>：契约把 {@code ok/httpStatus/latencyMs/normalizedError/rawError}
     * 放在同一个 {@code ModelTestResult} 里，说明「连不上」是这个接口的正常答案。
     * 只有「模型不存在 / 供应商不存在 / 入参不合法」才抛错误码。
     *
     * <p>这里的返回类型不能写成 {@code ResponseEntity}：成功与失败都是 200，
     * 没有必要为了「表示失败」而改状态码——HTTP 200 表示「这次测试执行完毕」，
     * 测试结论在 body 的 {@code ok} 里。
     */
    @PostMapping("/{id}/test")
    @RequirePermission(PermissionCode.MODEL_WRITE)
    public ApiResponse<AdminModelViews.ModelTestResultView> test(
            @PathVariable Long id,
            @RequestBody(required = false) AdminModelViews.ModelTestCommand command) {
        return ApiResponse.ok(modelService.test(id, command, TenantContext.require().userId()));
    }
}
