package com.diewei.api.model;

import com.diewei.api.common.Identity;
import com.diewei.application.agent.ModelListView;
import com.diewei.application.agent.ModelService;
import com.diewei.common.api.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 模型目录接口（契约 {@code GET /api/v1/models}）。
 *
 * <p><b>为什么不放在 {@code AgentController}</b>：模型目录是平台级资源，
 * 与具体 Agent 无关（虽然它服务于「给 Agent 换模型」这个场景）。
 * 放进 {@code /agents} 前缀下会让「模型」看起来像 Agent 的子资源，
 * 将来做「全局可用模型」与「Agent 私有绑定」两套视图时路径会打架。
 *
 * <p>契约只给这个端点列了 {@code 1002}（未认证）一个错误码，但它仍需要一个
 * 已登录用户：{@code credentialMode} 要看「这个用户有没有 BYOK Key」，
 * 匿名请求无法回答。
 */
@RestController
@RequestMapping("/api/v1/models")
public class ModelController {

    private final ModelService modelService;

    public ModelController(ModelService modelService) {
        this.modelService = modelService;
    }

    /**
     * 列出可用模型。
     *
     * <p>{@code modelType} 可选；不传返回全部类型。契约给的是单值而非数组：
     * 客户端切换对话模型时只关心 CHAT，配 ASR 时只关心 ASR，
     * 一次只想看一类，多值过滤属于「先加着，没人用」的功能。
     */
    @GetMapping
    public ApiResponse<ModelListView> list(@RequestParam(required = false) String modelType) {
        return ApiResponse.ok(modelService.listModels(
                Identity.tenantId(), Identity.userId(), modelType));
    }
}
