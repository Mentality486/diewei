package com.diewei.api.apikey;

import com.diewei.api.apikey.dto.ApiKeyCreateRequest;
import com.diewei.api.common.Identity;
import com.diewei.application.chat.ApiKeyService;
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

import java.util.Map;

/**
 * 用户自带 Key（BYOK）接口（4 个端点）。
 *
 * <p><b>任何响应里都不会出现明文</b>：{@code ApiKeyDto.masked} 由
 * {@code key_last4} 拼出 {@code ****abcd}，库里存的是 AES-GCM 密文。
 * 连「解密后的前四位」都不给——真要回显前缀就得把明文前缀也存进库，
 * 那就等于在库里留了一段可用的密钥片段。
 */
@RestController
@RequestMapping("/api/v1/api-keys")
public class ApiKeyController {

    private final ApiKeyService apiKeyService;

    public ApiKeyController(ApiKeyService apiKeyService) {
        this.apiKeyService = apiKeyService;
    }

    /** 列出全部 Key（含已失效的，用户需要看到它们）。 */
    @GetMapping
    public ApiResponse<Map<String, Object>> list() {
        return ApiResponse.ok(Map.of("items",
                apiKeyService.list(Identity.tenantId(), Identity.userId())));
    }

    /** 新增 Key。成功 201。 */
    @PostMapping
    public ResponseEntity<ApiResponse<ApiKeyService.ApiKeyView>> create(
            @Valid @RequestBody ApiKeyCreateRequest request) {
        ApiKeyService.ApiKeyView view = apiKeyService.create(
                Identity.tenantId(), Identity.userId(),
                request.provider(), request.apiKey(), request.label(), request.baseUrl());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    /**
     * 删除 Key。
     *
     * <p>连带把引用它的 {@code agent_model_config} 降回平台凭据——
     * 否则那些 Agent 会带着一个指向已删 Key 的 BYOK 绑定，下次对话报 1609。
     */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        apiKeyService.delete(Identity.tenantId(), Identity.userId(), id);
        return ApiResponse.ok();
    }

    /**
     * 连通性测试。
     *
     * <p>打上游的 {@code /models}，不发对话请求：对话请求会真的计费，
     * 而「测试连接」这个动作用户可能会点很多次。
     */
    @PostMapping("/{id}/test")
    public ApiResponse<ApiKeyService.ApiKeyTestResult> test(@PathVariable Long id) {
        return ApiResponse.ok(apiKeyService.test(Identity.tenantId(), Identity.userId(), id));
    }
}
