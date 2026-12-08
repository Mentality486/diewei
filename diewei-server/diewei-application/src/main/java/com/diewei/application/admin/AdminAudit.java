package com.diewei.application.admin;

import com.diewei.application.chat.JsonSupport;
import com.diewei.common.api.RequestIdHolder;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.mapper.AuditLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;

/**
 * 后台操作的审计落点（第 9 批）。
 *
 * <p><b>为什么单独建一个类而不是复用 {@code BillingAudit}</b>：两者写的
 * {@code actor_type} 根本不同——{@code BillingAudit} 是 {@code USER}（用户自己动自己的数据），
 * 这里是 {@code ADMIN}（管理员动别人的数据）。审计表里 {@code actor_type} 是
 * 查询的主过滤条件之一（{@code GET /admin/audit-logs?actorType=ADMIN}），
 * 混在一个类里靠参数区分，第一次有人漏传就会把管理员操作记成普通用户操作，
 * 而那正是事后追责时最不能错的一列。
 *
 * <p><b>管理员审计的 {@code tenant_id} 恒为 {@code null}</b>：管理员身份不属于任何租户
 * （{@code app_user.ck_app_user_tenant} 强制 ADMIN 时 {@code tenant_id} 为 NULL）。
 * 被操作对象所属的租户属于「明细」，放进 {@code detail} 里，不能塞进
 * {@code tenant_id}——那一列在普通用户审计里表示「这是谁的数据」，
 * 在这里若填被操作者的租户，按租户过滤审计日志时会把管理员的操作
 * 混进那个租户自己的操作流里。
 *
 * <p><b>失败只记日志不抛异常</b>（与 {@code BillingAudit} 同一取舍）：
 * 主链路（改角色、停用账号）已经把库改完了，此时因为审计写失败而抛异常，
 * 调用方会以为操作没成功并重试，结果是「角色改了两次」或
 * 「账号被封了两次」——审计是旁路，不能让旁路决定主链路的成败。
 * 代价是接受「极少数情况下审计缺一条」，用 {@code log.error} 留下可追查的痕迹。
 *
 * <p><b>{@link #recordIndependent} 存在的理由</b>：拒绝也要留痕的场景
 * （缺权限、自改自、最后一个超管不能动）必然是「先写审计、再抛异常」。
 * 若审计与业务在同一个事务里，抛异常时事务回滚会把审计行一起带走，
 * 「拒绝了但没记录」——而拒绝记录恰恰是权限审计最需要的那部分。
 * 这与第 7 批「失败状态必须 REQUIRES_NEW」、第 8 批「拒绝审计被自身事务回滚」
 * 是同一类缺陷，只是这次提前按正确形态写。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminAudit {

    private final AuditLogMapper auditLogMapper;
    private final PlatformTransactionManager transactionManager;

    /**
     * 记一条后台操作审计（与业务同事务）。
     *
     * @param tenantId      被操作对象所属租户；管理员自身事件传 {@code null}
     * @param requestUserId 发起操作的管理员 id
     * @param actorName     管理员展示名（可空，用于审计页免 join 直接展示）
     * @param action        动作码，形如 {@code admin.role-change} / {@code quota.adjust}
     * @param resourceType  资源类型，形如 {@code admin_user} / {@code quota_account}
     * @param resourceId    主资源 id
     * @param result        {@link AuditLog#RESULT_SUCCESS} / {@link AuditLog#RESULT_FAILURE} /
     *                      {@link AuditLog#RESULT_DENIED}
     * @param reason        人类可读的原因（危险操作必填原因，契约要求 ≥5 字符）
     * @param detail        结构化明细（**不得含密码、TOTP 密钥、密钥全文**）
     */
    public void record(Long tenantId,
                       Long requestUserId,
                       String actorName,
                       String action,
                       String resourceType,
                       Long resourceId,
                       String result,
                       String reason,
                       Map<String, Object> detail) {
        try {
            auditLogMapper.insert(entry(tenantId, requestUserId, actorName, action,
                    resourceType, resourceId, result, reason, detail));
        } catch (RuntimeException e) {
            log.error("写后台审计失败 action={} resourceType={} resourceId={}：{}",
                    action, resourceType, resourceId, e.toString());
        }
    }

    /**
     * 在<b>独立事务</b>里记审计：调用方随后抛异常回滚，这条审计仍然留下。
     *
     * <p>用于三类「先留痕再拒绝」：缺少权限码（2002）、管理员不能改自己（2006）、
     * 不能停用最后一个超管（2007）。三者都是「请求被拒绝」，
     * 但拒绝的原因本身就是最重要的审计信息。
     *
     * <p>用 {@link TransactionTemplate} 而不是在另一个 Bean 上加
     * {@code @Transactional(propagation = REQUIRES_NEW)}：同一 Bean 内部的方法调用
     * 不走 Spring 代理，注解会静默失效（第 7 批踩过，现象是「状态没更新也没报错」）。
     * {@code TransactionTemplate} 是显式开启的物理事务，不受自调用影响。
     */
    public void recordIndependent(Long tenantId,
                                  Long requestUserId,
                                  String actorName,
                                  String action,
                                  String resourceType,
                                  Long resourceId,
                                  String result,
                                  String reason,
                                  Map<String, Object> detail) {
        AuditLog row = entry(tenantId, requestUserId, actorName, action,
                resourceType, resourceId, result, reason, detail);
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            template.executeWithoutResult(status -> auditLogMapper.insert(row));
        } catch (RuntimeException e) {
            log.error("写后台审计失败（独立事务） action={} resourceType={} resourceId={}：{}",
                    action, resourceType, resourceId, e.toString());
        }
    }

    /**
     * 组一条 {@code audit_log} 行。
     *
     * <p>{@code actorType} 固定 {@link AuditLog#ACTOR_ADMIN}；{@code actorName} 只在非空时写，
     * 空串会写进 {@code actor_name} 让审计页显示一个空白单元格，
     * 不如留 NULL 让前端显示「（未知）」。
     *
     * <p>{@code reason} 与 {@code detail} 不做任何加工直接落库：
     * 脱敏是调用方的责任（它才知道哪些字段敏感），且审计行本身是只读证据，
     * 在写入口做「智能处理」会让事后核对无法复现当时写进去的内容。
     */
    private static AuditLog entry(Long tenantId,
                                  Long requestUserId,
                                  String actorName,
                                  String action,
                                  String resourceType,
                                  Long resourceId,
                                  String result,
                                  String reason,
                                  Map<String, Object> detail) {
        AuditLog entry = new AuditLog();
        entry.setTenantId(tenantId);
        entry.setActorType(AuditLog.ACTOR_ADMIN);
        entry.setActorId(requestUserId);
        if (actorName != null && !actorName.isBlank()) {
            entry.setActorName(actorName);
        }
        entry.setAction(action);
        entry.setResourceType(resourceType);
        entry.setResourceId(resourceId);
        entry.setResult(result);
        entry.setReason(reason);
        entry.setDetail(JsonSupport.toJson(detail));
        entry.setRequestId(RequestIdHolder.current());
        return entry;
    }
}
