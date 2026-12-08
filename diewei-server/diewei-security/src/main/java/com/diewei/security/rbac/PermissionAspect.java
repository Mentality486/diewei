package com.diewei.security.rbac;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.RequestIdHolder;
import com.diewei.common.context.TenantContext;
import com.diewei.common.context.TenantPrincipal;
import com.diewei.common.security.RequirePermission;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.mapper.AuditLogMapper;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.Set;

/**
 * {@code @RequirePermission} 的拦截实现（第 9 批）。
 *
 * <p><b>为什么整段逻辑落在 {@code diewei-security}：</b>切面要被 Spring 织进去，
 * 依赖的是 {@code spring-boot-starter-aop}。全仓只有 {@code diewei-security}
 * 与 {@code diewei-api} 引入了它；{@code diewei-application} 与 {@code diewei-admin}
 * 都没有。把切面写进那两个模块<b>不会有编译错误</b>——{@code @Aspect} 本身来自
 * 被其它依赖捎带进来的 {@code aspectjweaver}——但运行期没有 AOP 自动代理，
 * 切面<b>永远不执行且不报任何错</b>。症状是「权限校验代码看起来全对，
 * 但任何拿到管理员 token 的账号都能调到所有后台接口」。
 * 所以这个文件必须留在这里，不要为了「离业务更近」搬到 admin 模块。
 *
 * <p><b>为什么不拦公开端点：</b>切点只匹配<b>带注解</b>的方法或类。登录、刷新、
 * {@code GET /admin/me} 这几条按接口对照表本来就不加 {@code @RequirePermission}，
 * 因此它们天然不经过这里；不需要再维护一份「豁免路径」清单——
 * 豁免清单多一份就多一处会写错的地方。
 *
 * <p><b>为什么用 {@code TenantContext.require().userId()} 而不用 {@code tenantId()}：</b>
 * 管理员的 {@code app_user.tenant_id} 恒为 NULL（{@code ck_app_user_tenant} 约束），
 * {@code TenantPrincipal.tenantId()} 对管理员是 null，而 {@code TenantContext.tenantId()}
 * 遇到 null 会抛 {@code FORBIDDEN}（"当前身份不属于任何租户"）。切面若调它，
 * 每个后台请求都会 403，而且错误码是通用 403 不是 2002，排查时极易误导。
 *
 * <p><b>为什么拒绝审计在这里自己写而不是复用 {@code AdminAudit}：</b>
 * {@code AdminAudit} 在 {@code diewei-application}，而本模块只依赖
 * {@code common} 与 {@code domain}（pom 实测）。若反过来让 security 依赖 application，
 * 就形成 application ↔ security 的双向依赖，架构上的分层（security 是基础设施、
 * application 是编排）会被彻底打乱，且 {@code diewei-admin} 同时依赖两者会引出
 * bean 装配顺序问题。这里直接走 {@code AuditLogMapper}（domain 层）写一行，
 * 字段与 {@code AdminAudit} 保持同一套语义（{@code actorType=ADMIN}、
 * {@code tenantId=null}），差异只在「拒绝」这一种结果上。
 */
@Aspect
@Component
public class PermissionAspect {

    private static final Logger log = LoggerFactory.getLogger(PermissionAspect.class);

    /**
     * 拒绝审计的动作名。
     *
     * <p>写成常量是为了让「越权尝试」能在审计表里用一个 {@code action} 精确筛出来；
     * 若复用业务动作名（比如 {@code USER_WRITE}），拒绝记录会与成功记录混在一条流里，
     * 事后想统计「谁在撞权限」就得先按 {@code result} 分桶再按人聚合，成本高得多。
     */
    private static final String ACTION_DENIED = "ADMIN_PERMISSION_DENIED";

    /** 审计资源类型：拒绝发生在「接口」这一层，没有具体业务资源可指。 */
    private static final String RESOURCE_TYPE = "ADMIN_ENDPOINT";

    private final AdminPermissionCache permissionCache;
    private final AuditLogMapper auditLogMapper;

    public PermissionAspect(AdminPermissionCache permissionCache, AuditLogMapper auditLogMapper) {
        this.permissionCache = permissionCache;
        this.auditLogMapper = auditLogMapper;
    }

    /**
     * 环绕增强：先判权限，通过则放行。
     *
     * <p>切点同时覆盖「注解在方法上」与「注解在类上」两种写法：
     * {@code @annotation(...)} 只匹配方法级，{@code @within(...)} 匹配类级
     * （类级注解表示整个控制器共用一个权限码，例如未来的只读控制器）。
     * 只写 {@code @annotation} 的话，类级写法会静默失效——注解在、校验不在，
     * 这是比「编译报错」危险得多的一种错。
     *
     * <p>用 {@code @Around} 而不是 {@code @Before}：拒绝时要立即抛 2002，
     * 且需要拿到方法签名去写审计；{@code @Before} 拿不到「这一次调用最终是否放行」，
     * 也无法在放行路径上零成本（{@code @Around} 直接 {@code proceed}）。
     */
    @Around("@annotation(com.diewei.common.security.RequirePermission)"
            + " || @within(com.diewei.common.security.RequirePermission)")
    public Object check(ProceedingJoinPoint pjp) throws Throwable {
        MethodSignature signature = (MethodSignature) pjp.getSignature();
        RequirePermission required = resolveRequired(signature.getMethod(), pjp.getTarget().getClass());
        if (required == null) {
            // 兜底：注解可能挂在接口方法上而反射拿到的是实现类方法（两者不是同一个 Method）。
            // 宁可放行也不误拦——误拦会把一个正常运营操作变成 500/403，
            // 而漏拦会被下面的「无注解即无校验」约定暴露在下一次代码审查里。
            return pjp.proceed();
        }

        String permission = required.value();
        TenantPrincipal principal = TenantContext.require();
        if (!principal.isAdmin()) {
            // 端用户 token 打后台路径在过滤器层已被 aud 域隔离挡掉（2001），
            // 这里只是兜底：万一某个业务端点误加了 @RequirePermission，
            // 也要给出 2001 而不是把它当成「管理员但没权限」报成 2002。
            throw new BizException(ErrorCode.ADMIN_AUTH_REQUIRED,
                    "需要管理员身份才能访问该接口");
        }

        Long adminId = principal.userId();
        Set<String> granted = permissionCache.permissionsOf(adminId);
        if (granted.contains(permission)) {
            return pjp.proceed();
        }

        if (required.audit()) {
            recordDenied(adminId, permission, signature);
        }
        throw new BizException(ErrorCode.ADMIN_PERMISSION_DENIED,
                "缺少操作权限：" + permission);
    }

    /**
     * 找到真正生效的注解：方法级 → 类级 → 接口方法。
     *
     * <p>为什么需要三步：方法级是最常见写法；类级用于整个控制器共用权限码；
     * 接口方法这一层是为「端点声明在接口上」预留的——那时
     * {@code getMethod()} 拿到的是实现类方法，注解在接口方法上，直接读会是 null。
     */
    private static RequirePermission resolveRequired(Method method, Class<?> targetClass) {
        RequirePermission direct = method.getAnnotation(RequirePermission.class);
        if (direct != null) {
            return direct;
        }
        RequirePermission onClass = targetClass.getAnnotation(RequirePermission.class);
        if (onClass != null) {
            return onClass;
        }
        for (Class<?> iface : targetClass.getInterfaces()) {
            try {
                RequirePermission onIface = iface.getMethod(method.getName(), method.getParameterTypes())
                        .getAnnotation(RequirePermission.class);
                if (onIface != null) {
                    return onIface;
                }
            } catch (NoSuchMethodException ignored) {
                // 该接口上没有同名方法，继续找下一个；不是错误
            }
        }
        return null;
    }

    /**
     * 记一条「权限被拒」审计。
     *
     * <p><b>为什么拒绝也要留痕：</b>一次被拒可能是手滑，连续被拒就是「有人在撞权限」。
     * 若只在服务层写审计，被切面挡掉的请求根本进不了服务层，等于「越权尝试零记录」。
     *
     * <p><b>为什么这里吞掉异常：</b>审计是旁路。写审计失败（库抖动、字段超长）
     * 不该把一个「本来就该 403」的请求变成 500，更不该因此变成「放行」。
     * 顺序是「先写审计、再抛 2002」，异常被吞掉之后仍然抛 2002，业务结果不变。
     * 这是本类唯一允许吞异常的位置，且只吞审计写入的异常。
     *
     * <p>{@code tenant_id} 传 null、{@code actor_type} 用 {@link AuditLog#ACTOR_ADMIN}：
     * 管理员没有租户，审计表这一列对后台操作恒为 NULL，靠 {@code actor_id} 定位到人。
     * {@code actor_name} 留空：切面手上只有 id，管理员显示名在 application 层，
     * 为一个诊断性字段多查一次库里不划算——按 id 反查人名是事后的事。
     */
    private void recordDenied(Long adminId, String permission, MethodSignature signature) {
        try {
            AuditLog row = new AuditLog();
            row.setTenantId(null);
            row.setActorType(AuditLog.ACTOR_ADMIN);
            row.setActorId(adminId);
            row.setAction(ACTION_DENIED);
            row.setResourceType(RESOURCE_TYPE);
            row.setResult(AuditLog.RESULT_DENIED);
            row.setReason(truncate("缺少操作权限：" + permission, 512));
            String endpoint = truncate(
                    signature.getDeclaringType().getSimpleName() + "." + signature.getName(), 128);
            row.setDetail("{\"requiredPermission\":\"" + permission
                    + "\",\"endpoint\":\"" + endpoint + "\"}");
            row.setRequestId(RequestIdHolder.current());
            auditLogMapper.insert(row);
        } catch (RuntimeException e) {
            log.error("写权限拒绝审计失败 adminId={} permission={}：{}",
                    adminId, permission, e.toString());
        }
    }

    /** 截断到列宽，避免超长字符串把审计 INSERT 顶成异常（reason 512 / user_agent 512）。 */
    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }
}
