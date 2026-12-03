package com.diewei.api.user;

import com.diewei.api.common.Identity;
import com.diewei.api.user.dto.DeviceRegisterRequest;
import com.diewei.application.device.DeviceService;
import com.diewei.application.device.DeviceView;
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
 * 设备管理（API_SPEC §3.4，3 个端点）。
 *
 * <p>路径参数 {@code {id}} 是<b>设备记录 ID</b>（{@code user_device.id}），
 * 不是客户端指纹串。契约原文里的示例传的是记录 ID；
 * 用指纹串当路径参数会让形如 {@code /devices/550e8400-...} 的 URL 与数字 ID 混在一起，
 * 400 与 404 的边界立刻变得不可预测。
 */
@RestController
@RequestMapping("/api/v1/devices")
public class DeviceController {

    private final DeviceService deviceService;

    public DeviceController(DeviceService deviceService) {
        this.deviceService = deviceService;
    }

    /** 注册（或更新）设备。重复注册只刷新元数据与活跃时间，成功 201。 */
    @PostMapping
    public ResponseEntity<ApiResponse<DeviceView>> register(@Valid @RequestBody DeviceRegisterRequest request) {
        DeviceView view = deviceService.register(
                Identity.tenantId(), Identity.userId(),
                request.deviceId(), request.platform(),
                request.deviceModel(), request.osVersion(), request.appVersion(), request.pushToken(),
                Identity.deviceFingerprint());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    /** 当前用户未解绑的设备，最近活跃的在前。 */
    @GetMapping
    public ApiResponse<Map<String, List<DeviceView>>> list() {
        return ApiResponse.ok(Map.of("items",
                deviceService.list(Identity.tenantId(), Identity.userId(), Identity.deviceFingerprint())));
    }

    /**
     * 解绑设备：吊销该设备全部会话并清除推送令牌。幂等。
     *
     * <p>解绑自己正在用的设备是允许的（契约没有禁止），
     * 后果是下次请求就 401——这与「我在网页上解绑了这台手机」的预期一致。
     */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> unbind(@PathVariable("id") Long id) {
        deviceService.unbind(Identity.tenantId(), Identity.userId(), id);
        return ApiResponse.ok();
    }
}
