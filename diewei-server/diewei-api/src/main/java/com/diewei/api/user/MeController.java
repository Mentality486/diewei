package com.diewei.api.user;

import com.diewei.api.common.Identity;
import com.diewei.application.me.MeService;
import com.diewei.application.me.MeView;
import com.diewei.application.me.ProfilePatch;
import com.diewei.application.me.ProfileView;
import com.diewei.application.me.SettingPatch;
import com.diewei.application.me.SettingView;
import com.diewei.common.api.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 账号资料与设置（API_SPEC §3.2，4 个端点）。
 *
 * <p>请求体直接复用应用层的 {@code ProfilePatch}/{@code SettingPatch}，
 * 不再在 api 层造一套同构 DTO：PATCH 的三态语义（缺席 / 显式 null / 有值）
 * 全靠 {@code PatchField} 的 Jackson 反序列化器实现，复制一份就要连带复制那个反序列化器，
 * 而两份一旦不同步，表现是「某个字段传 null 时被静默忽略」——最难查的一类 bug。
 *
 * <p>响应体用应用层视图而不另造 DTO，理由相同但更弱一些（视图是只读的，
 * 复制不会产生行为差异）；这里图的是「接口字段与应用层字段一一对应」这一点能被 ArchUnit 与 review 盯住。
 */
@RestController
@RequestMapping("/api/v1/me")
public class MeController {

    private final MeService meService;

    public MeController(MeService meService) {
        this.meService = meService;
    }

    /** 一次返回账号、资料、设置、额度摘要、订阅。 */
    @GetMapping
    public ApiResponse<MeView> me() {
        return ApiResponse.ok(meService.me(Identity.tenantId(), Identity.userId()));
    }

    /**
     * 更新资料。只传要改的字段；显式 {@code null} 表示清空。
     *
     * <p>空补丁（一个字段都没传）在这里直接放行到 service 后仍会白跑一次 UPDATE，
     * 但不会报错——契约没有声明「空补丁必须 400」，多加一条限制反而会让
     * 客户端的「保存」按钮在用户没改任何东西时弹错。
     *
     * <p><b>没有 {@code GET /me/profile} 端点</b>：契约（`tools/api/api_endpoints.py`）
     * 的资料段只有 4 个端点，读资料走 {@code GET /me}（已含 profile）。
     * 第 1 批曾多加一个 GET，属实现自行扩张契约，已按「代码对齐契约」删除。
     */
    @PatchMapping("/profile")
    public ApiResponse<ProfileView> updateProfile(@RequestBody ProfilePatch patch) {
        return ApiResponse.ok(meService.updateProfile(Identity.tenantId(), Identity.userId(), patch));
    }

    /** 读设置。 */
    @GetMapping("/settings")
    public ApiResponse<SettingView> settings() {
        return ApiResponse.ok(meService.settings(Identity.userId()));
    }

    /** 更新设置。 */
    @PatchMapping("/settings")
    public ApiResponse<SettingView> updateSettings(@RequestBody SettingPatch patch) {
        return ApiResponse.ok(meService.updateSettings(Identity.tenantId(), Identity.userId(), patch));
    }
}
