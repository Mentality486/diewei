package com.diewei.api.user;

import com.diewei.api.user.dto.ChangePasswordRequest;
import com.diewei.api.user.dto.ForgotPasswordRequest;
import com.diewei.api.user.dto.LoginRequest;
import com.diewei.api.user.dto.LoginResponse;
import com.diewei.api.user.dto.LogoutRequest;
import com.diewei.api.user.dto.RefreshRequest;
import com.diewei.api.user.dto.RegisterRequest;
import com.diewei.api.user.dto.ResendVerificationRequest;
import com.diewei.api.user.dto.ResetPasswordRequest;
import com.diewei.api.user.dto.TokenPair;
import com.diewei.api.user.dto.VerifyEmailRequest;
import com.diewei.api.common.Identity;
import com.diewei.application.auth.AuthService;
import com.diewei.application.auth.RegisterCommand;
import com.diewei.application.auth.RegisterView;
import com.diewei.application.auth.SessionView;
import com.diewei.common.api.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 认证接口（API_SPEC §3.1，13 个端点）。
 *
 * <p><b>controller 里不做任何业务判断</b>：只负责「DTO → 应用层入参」与「视图 → 契约结构」。
 * 所有规则（判重、锁定、轮换、限流）都在 {@code AuthService}，
 * 因为后台接口（阶段 6 第 9 批）会复用同一套规则，规则写在 controller 里就要复制一份。
 *
 * <p>哪些端点公开、哪些要登录，由 {@code AdminOrUserTokenFilter.PUBLIC_PATHS} 决定，
 * <b>不在这里用注解标注</b>：两处都声明必然漂移，而漂移的表现是「本该公开的接口 401」
 * 或更糟的「本该鉴权的接口裸奔」。
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    /** 注册。成功 201，不签发令牌，需先验证邮箱（契约 §3.1.1）。 */
    @PostMapping("/register")
    public ResponseEntity<ApiResponse<RegisterView>> register(@Valid @RequestBody RegisterRequest request) {
        RegisterView view = authService.register(new RegisterCommand(
                request.email(),
                request.password(),
                request.displayName(),
                request.deviceName(),
                request.platform(),
                // registered_channel：契约不传该字段时按 App 记录；
                // platform 是设备平台而不是注册渠道，两者语义不同，不互相推导
                null));
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    /** 校验邮箱验证码。重复验证已激活邮箱视为成功（幂等）。 */
    @PostMapping("/verify-email")
    public ApiResponse<Void> verifyEmail(@Valid @RequestBody VerifyEmailRequest request) {
        authService.verifyEmail(request.email(), request.code());
        return ApiResponse.ok();
    }

    /** 重发验证码。无论邮箱是否存在都返回成功（防枚举）。 */
    @PostMapping("/resend-verification")
    public ApiResponse<Void> resendVerification(@Valid @RequestBody ResendVerificationRequest request) {
        authService.resendVerification(request.email());
        return ApiResponse.ok();
    }

    /** 登录。 */
    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return ApiResponse.ok(LoginResponse.of(authService.login(
                request.email(),
                request.password(),
                request.deviceId(),
                request.deviceName(),
                request.platform())));
    }

    /** 刷新令牌（ROTATED 轮换：旧票立即失效，返回新的一对）。 */
    @PostMapping("/refresh")
    public ApiResponse<TokenPair> refresh(@Valid @RequestBody RefreshRequest request) {
        return ApiResponse.ok(TokenPair.of(
                authService.refresh(request.refreshToken(), request.deviceId())));
    }

    /** 退出登录。幂等。 */
    @PostMapping("/logout")
    public ApiResponse<Void> logout(@RequestBody(required = false) LogoutRequest request) {
        LogoutRequest body = request == null ? new LogoutRequest(null, null) : request;
        authService.logout(Identity.userId(), body.refreshToken(), body.allDevicesFlag());
        return ApiResponse.ok();
    }

    /** 申请重置密码。无论邮箱是否存在都返回成功（防枚举）。 */
    @PostMapping("/forgot-password")
    public ApiResponse<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        authService.forgotPassword(request.email());
        return ApiResponse.ok();
    }

    /** 用邮件里的令牌重置密码。成功后吊销该用户全部会话。 */
    @PostMapping("/reset-password")
    public ApiResponse<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        authService.resetPassword(request.token(), request.newPassword());
        return ApiResponse.ok();
    }

    /**
     * 修改密码（需登录）。
     *
     * <p>契约里这是 {@code PUT} 而不是 {@code POST}——写前端的人会照着契约调，
     * 这里改动词等于给客户端埋一个 405。
     */
    @PutMapping("/password")
    public ApiResponse<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        authService.changePassword(Identity.userId(), Identity.sessionId(),
                request.oldPassword(), request.newPassword());
        return ApiResponse.ok();
    }

    /** 当前用户全部有效会话，{@code current} 标记本次请求所用会话。 */
    @GetMapping("/sessions")
    public ApiResponse<Map<String, List<SessionView>>> listSessions() {
        // 契约的 SessionList 只有 items 一个字段，包一层对象而不是裸数组：
        // 裸数组将来加 nextCursor 就是破坏性变更
        return ApiResponse.ok(Map.of("items",
                authService.listSessions(Identity.userId(), Identity.sessionId())));
    }

    /** 吊销指定会话。不能吊销当前会话（请用登出）。幂等。 */
    @DeleteMapping("/sessions/{id}")
    public ApiResponse<Void> revokeSession(@PathVariable("id") Long id) {
        authService.revokeSession(Identity.userId(), Identity.sessionId(), id);
        return ApiResponse.ok();
    }

    /**
     * 吊销全部会话（含当前会话）。
     *
     * <p>契约（§3.1.13）规定调用后当前 access token 也不应再被使用，
     * 但 access token 是无状态的 JWT，服务端无法即时作废——
     * 它最长还能用 900 秒。这一点必须如实告知调用方，不能假装已经立刻失效。
     */
    @DeleteMapping("/sessions")
    public ApiResponse<Void> revokeAllSessions(@RequestParam(value = "allDevices", required = false) Boolean allDevices) {
        authService.logout(Identity.userId(), null, !Boolean.FALSE.equals(allDevices));
        return ApiResponse.ok();
    }
}
