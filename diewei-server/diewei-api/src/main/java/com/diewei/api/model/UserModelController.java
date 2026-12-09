package com.diewei.api.model;

import com.diewei.api.common.Identity;
import com.diewei.api.model.dto.UserModelCreateRequest;
import com.diewei.application.agent.UserModelService;
import com.diewei.common.api.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 用户的「自定义模型」接口（契约 {@code /api/v1/me/models}，D-168）。
 *
 * <p>与 {@link ModelController}（{@code GET /api/v1/models}，平台目录）分开：
 * 这里是「用户给自己配的模型」的读写，路径放在 {@code /me} 下，语义是
 * 「我的模型」，与后台模型管理互不相干。
 */
@RestController
@RequestMapping("/api/v1/me/models")
public class UserModelController {

    private final UserModelService userModelService;

    public UserModelController(UserModelService userModelService) {
        this.userModelService = userModelService;
    }

    /** 列出可见模型：平台模型 + 我的自定义模型。 */
    @GetMapping
    public ApiResponse<Map<String, Object>> list() {
        List<UserModelService.UserModelView> items = userModelService.list(Identity.userId());
        return ApiResponse.ok(Map.of("items", items));
    }

    /** 新建自定义模型。成功 201。 */
    @PostMapping
    public ResponseEntity<ApiResponse<UserModelService.UserModelView>> create(
            @Valid @RequestBody UserModelCreateRequest request) {
        UserModelService.UserModelView view = userModelService.create(
                Identity.tenantId(), Identity.userId(),
                request.code(), request.displayName(), request.modelType(), request.upstreamName());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    /** 删除自己的自定义模型（被 Agent 绑定时拒绝）。 */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        userModelService.delete(Identity.tenantId(), Identity.userId(), id);
        return ApiResponse.ok();
    }
}
