package com.diewei.api.agent;

import com.diewei.api.common.Identity;
import com.diewei.api.agent.dto.AgentCreateRequest;
import com.diewei.api.agent.dto.AgentSettingUpdateRequest;
import com.diewei.api.agent.dto.AgentUpdateRequest;
import com.diewei.api.agent.dto.PersonaUpdateRequest;
import com.diewei.application.agent.AgentCreateCommand;
import com.diewei.application.agent.AgentListView;
import com.diewei.application.agent.AgentService;
import com.diewei.application.agent.AgentUpdateCommand;
import com.diewei.application.agent.AgentView;
import com.diewei.api.agent.dto.ModelSwitchRequest;
import com.diewei.application.agent.GrowthView;
import com.diewei.application.agent.AgentSettingCommand;
import com.diewei.application.agent.AgentSettingService;
import com.diewei.application.agent.AgentSettingView;
import com.diewei.application.agent.ModelConfigListView;
import com.diewei.application.agent.ModelConfigView;
import com.diewei.application.agent.ModelService;
import com.diewei.application.agent.ModelSwitchCommand;
import com.diewei.application.agent.ModelSwitchView;
import com.diewei.application.agent.PersonaService;
import com.diewei.application.agent.PersonaUpdateCommand;
import com.diewei.application.agent.PersonaVersionListView;
import com.diewei.application.agent.PersonaView;
import com.diewei.common.api.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Agent 与人格接口（API_SPEC §4.1，本批 10 个端点）。
 *
 * <p><b>没有 {@code POST /api/v1/personas/generate}</b>：该端点依赖
 * {@code ModelGateway} 的真实上游实现，而本批尚未落地（见验收报告缺口）。
 * 契约把它列为 Agent 域端点，路径却是 {@code /personas/generate}（无 agentId，
 * 因为草稿不落库），所以它本来也不属于这个 controller 的资源路径下。
 *
 * <p>controller 只做「DTO → 应用层入参」与「返回应用层视图」，不含业务判断。
 * 这样后台（阶段 6 第 9 批）复用同一套服务时，规则不会出现第二份实现。
 */
@RestController
@RequestMapping("/api/v1/agents")
public class AgentController {

    private final AgentService agentService;

    private final PersonaService personaService;

    private final ModelService modelService;

    private final AgentSettingService settingService;

    public AgentController(AgentService agentService, PersonaService personaService,
                           ModelService modelService, AgentSettingService settingService) {
        this.agentService = agentService;
        this.personaService = personaService;
        this.modelService = modelService;
        this.settingService = settingService;
    }

    /** 列出 Agent。{@code status} 可选（ACTIVE / ARCHIVED），不传返回全部非 DELETED。 */
    @GetMapping
    public ApiResponse<AgentListView> list(@RequestParam(required = false) String status) {
        return ApiResponse.ok(agentService.list(Identity.tenantId(), Identity.userId(), status));
    }

    /** 创建 Agent。六张表同事务写入，成功 201。 */
    @PostMapping
    public ResponseEntity<ApiResponse<AgentView>> create(@Valid @RequestBody AgentCreateRequest request) {
        AgentView view = agentService.create(
                Identity.tenantId(),
                Identity.userId(),
                new AgentCreateCommand(
                        request.name(),
                        request.identityText(),
                        request.personalityTraits(),
                        request.greetingText(),
                        request.avatarMediaId()));
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    @GetMapping("/{id}")
    public ApiResponse<AgentView> get(@PathVariable Long id) {
        return ApiResponse.ok(agentService.get(Identity.tenantId(), Identity.userId(), id));
    }

    /** 改名字 / 头像 / 简介。人格走 PUT /agents/{id}/persona。 */
    @PatchMapping("/{id}")
    public ApiResponse<AgentView> update(@PathVariable Long id,
                                         @Valid @RequestBody AgentUpdateRequest request) {
        return ApiResponse.ok(agentService.update(
                Identity.tenantId(),
                Identity.userId(),
                id,
                new AgentUpdateCommand(request.name(), request.avatarMediaId(), request.shortIntro())));
    }

    /** 软删，不可恢复。 */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        agentService.delete(Identity.tenantId(), Identity.userId(), id);
        return ApiResponse.ok();
    }

    /** 归档：保留数据、禁止对话与改人格，可恢复。 */
    @PostMapping("/{id}/archive")
    public ApiResponse<AgentView> archive(@PathVariable Long id) {
        return ApiResponse.ok(agentService.archive(Identity.tenantId(), Identity.userId(), id));
    }

    /** 恢复归档。会重新占用 {@code agent_limit} 名额。 */
    @PostMapping("/{id}/restore")
    public ApiResponse<AgentView> restore(@PathVariable Long id) {
        return ApiResponse.ok(agentService.restore(Identity.tenantId(), Identity.userId(), id));
    }

    @GetMapping("/{id}/persona")
    public ApiResponse<PersonaView> getPersona(@PathVariable Long id) {
        return ApiResponse.ok(personaService.get(Identity.tenantId(), Identity.userId(), id));
    }

    /** 改人格：先快照旧值再更新，版本号 +1。带 {@code versionNo} 时为乐观锁。 */
    @PutMapping("/{id}/persona")
    public ApiResponse<PersonaView> updatePersona(@PathVariable Long id,
                                                  @Valid @RequestBody PersonaUpdateRequest request) {
        return ApiResponse.ok(personaService.update(
                Identity.tenantId(),
                Identity.userId(),
                id,
                new PersonaUpdateCommand(
                        request.versionNo(),
                        request.identityText(),
                        request.personalityTraits(),
                        request.backgroundStory(),
                        request.speakingStyle(),
                        request.behaviorRules(),
                        request.greetingText())));
    }

    /** 人格历史版本，倒序游标分页。 */
    @GetMapping("/{id}/persona/versions")
    public ApiResponse<PersonaVersionListView> listPersonaVersions(
            @PathVariable Long id,
            @RequestParam(required = false) Integer cursor,
            @RequestParam(required = false) Integer limit) {
        return ApiResponse.ok(personaService.listVersions(
                Identity.tenantId(), Identity.userId(), id, cursor, limit));
    }

    /** 回滚到指定版本：把旧快照写成<b>新版本</b>，历史不截断。契约标不幂等。 */
    @PostMapping("/{id}/persona/versions/{versionNo}/rollback")
    public ApiResponse<PersonaView> rollbackPersona(@PathVariable Long id,
                                                    @PathVariable Integer versionNo) {
        return ApiResponse.ok(personaService.rollback(
                Identity.tenantId(), Identity.userId(), id, versionNo));
    }

    /** 成长档案。首次对话前返回 1207。 */
    @GetMapping("/{id}/growth")
    public ApiResponse<GrowthView> growth(@PathVariable Long id) {
        return ApiResponse.ok(agentService.growth(Identity.tenantId(), Identity.userId(), id));
    }

    /**
     * 运行参数（agent_setting 的 7 个可调项）。
     *
     * <p>创建 Agent 时已写默认行，故这里不会 404；越权仍返回 1202。
     */
    @GetMapping("/{id}/settings")
    public ApiResponse<AgentSettingView> getSettings(@PathVariable Long id) {
        return ApiResponse.ok(settingService.get(Identity.tenantId(), Identity.userId(), id));
    }

    /**
     * 局部更新运行参数：只提交要改的字段。
     *
     * <p>归档状态下改这些参数没有意义（下一次对话都发不出去），返回 1203。
     * 各字段取值域越界一律 1001，不落到库上的 CHECK。
     */
    @PatchMapping("/{id}/settings")
    public ApiResponse<AgentSettingView> updateSettings(
            @PathVariable Long id,
            @Valid @RequestBody AgentSettingUpdateRequest request) {
        return ApiResponse.ok(settingService.update(
                Identity.tenantId(),
                Identity.userId(),
                id,
                new AgentSettingCommand(
                        request.temperature(),
                        request.maxOutputTokens(),
                        request.historyMessageLimit(),
                        request.memoryEnabled(),
                        request.knowledgeEnabled(),
                        request.autoTtsEnabled(),
                        request.extraPrompt())));
    }

    /** 全部用途的模型绑定（CHAT / EMBEDDING / SUMMARY / MEMORY_EXTRACT / ASR / TTS）。 */
    @GetMapping("/{id}/model-configs")
    public ApiResponse<ModelConfigListView> listModelConfigs(@PathVariable Long id) {
        return ApiResponse.ok(modelService.listConfigs(
                Identity.tenantId(), Identity.userId(), id));
    }

    /**
     * 改辅助用途的模型绑定。
     *
     * <p>{@code purpose} 走路径参数而不是请求体：契约如此，且它同时是
     * 幂等键的一半（{@code (agentId, purpose)} upsert）。
     * CHAT 传到这里会被 {@code ModelService} 拒成 1001，提示改用
     * {@code PATCH /agents/{id}/model}——那个入口带 1605 能力校验。
     */
    @PatchMapping("/{id}/model-configs/{purpose}")
    public ApiResponse<ModelConfigView> switchModelConfig(
            @PathVariable Long id,
            @PathVariable String purpose,
            @Valid @RequestBody ModelSwitchRequest request) {
        return ApiResponse.ok(modelService.switchPurpose(
                Identity.tenantId(),
                Identity.userId(),
                id,
                purpose,
                new ModelSwitchCommand(
                        request.modelCode(),
                        request.credentialMode(),
                        request.userApiKeyId(),
                        request.temperature())));
    }

    /**
     * 切换对话模型。
     *
     * <p>可能返回 1605（历史会话含图片但新模型不支持视觉）。
     * 契约标「下一条消息生效」，响应里的 {@code effectiveFrom} 固定
     * {@code NEXT_MESSAGE}，历史消息不会被重算。
     */
    @PatchMapping("/{id}/model")
    public ApiResponse<ModelSwitchView> switchModel(
            @PathVariable Long id,
            @Valid @RequestBody ModelSwitchRequest request) {
        return ApiResponse.ok(modelService.switchChatModel(
                Identity.tenantId(),
                Identity.userId(),
                id,
                new ModelSwitchCommand(
                        request.modelCode(),
                        request.credentialMode(),
                        request.userApiKeyId(),
                        request.temperature())));
    }
}
