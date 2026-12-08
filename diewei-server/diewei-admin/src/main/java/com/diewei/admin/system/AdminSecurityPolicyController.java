package com.diewei.admin.system;

import com.diewei.application.admin.system.AdminSecurityPolicyService;
import com.diewei.application.admin.system.AdminSystemViews;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.context.TenantContext;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台「安全策略」接口（第 9 批）。
 *
 * <p><b>为什么这个接口用 {@code config:read} / {@code config:write} 而不是
 * 单独的权限码</b>：安全策略在库里就是 {@code system_config} 的 {@code security.*}
 * 一组键，和系统配置是同一张表、同一套审计、同一类风险。为它单开一个权限码
 * 会让「谁能改配置」与「谁能改安全策略」分裂成两份授权，
 * 而实际运维里这两件事总是同一个角色在做。
 *
 * <p><b>读写共用一套字段映射</b>：契约的九个驼峰字段名与库里的
 * {@code security.xxx} 点分键名不是简单大小写转换（accessTokenTtlSeconds
 * 还要在秒与分钟之间换算），映射集中在 {@code AdminSystemViews}，
 * 读和写都走那一张表，避免出现「读 15、写 900」的分叉。
 */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminSecurityPolicyController {

    private final AdminSecurityPolicyService securityPolicyService;

    /**
     * 读安全策略（{@code GET /admin/security-policy}）。
     *
     * <p>库里缺行的策略项返回契约默认值（密码最小长度 10、锁定阈值 5 等），
     * 不返回 0 或 null——「没配」的正确读法是「用默认值」，而不是「关掉这项保护」。
     */
    @GetMapping("/security-policy")
    @RequirePermission(PermissionCode.CONFIG_READ)
    public ApiResponse<AdminSystemViews.SecurityPolicyView> get() {
        return ApiResponse.ok(securityPolicyService.get());
    }

    /**
     * 写安全策略（{@code PUT /admin/security-policy}，全量覆盖语义）。
     *
     * <p>只处理请求里出现的字段（null = 不改）。每条实际变化的键都写
     * {@code system_config_history} 与审计，原因必填（≥5 字符）。
     */
    @PutMapping("/security-policy")
    @RequirePermission(PermissionCode.CONFIG_WRITE)
    public ApiResponse<AdminSystemViews.SecurityPolicyView> update(
            @RequestBody(required = false) AdminSystemViews.SecurityPolicyCommand command) {
        if (command == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        return ApiResponse.ok(securityPolicyService.update(command, TenantContext.require().userId()));
    }
}
