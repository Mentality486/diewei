package com.diewei.common.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 方法级权限校验。由 {@code AuthorizationFilter} / {@code PermissionAspect} 读取。
 *
 * <p>用法：
 * <pre>{@code
 * @RequirePermission(PermissionCode.USER_WRITE)
 * @PostMapping("/api/v1/admin/users/{id}/status")
 * public ApiResponse<Void> updateStatus(...) { ... }
 * }</pre>
 *
 * <p><b>{@code audit} 默认 true</b>：权限点几乎都对应敏感操作，默认审计比默认不审计安全。
 * 明确无审计价值的（如纯查询的重复校验）才显式关掉。
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RequirePermission {

    /** 权限码，取自 {@link PermissionCode}，格式 {@code domain:action}。 */
    String value();

    /** 是否写入 {@code audit_log}。 */
    boolean audit() default true;
}
