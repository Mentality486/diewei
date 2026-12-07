package com.diewei.application.billing;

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
 * 计费与账号域的审计落点。
 *
 * <p>与 {@code MediaAudit}/{@code KnowledgeAudit} 同一取舍：{@code catch RuntimeException}
 * 只记 error 日志。审计是旁路，主链路已经改完库之后再抛异常只会让调用方以为失败
 * 而重试，制造第二笔订阅变更或第二个注销申请。
 *
 * <p><b>哪些动作必须进审计</b>（AGENTS §9.6 列的敏感操作里，本域占了三条）：
 * 订阅变更（涉及钱）、取消续费、注销申请/撤销（涉及数据存亡）。
 * 额度调整是运营侧动作，不在这里——它由后台接口记，操作者是 ADMIN。
 *
 * <p><b>detail 里放什么</b>：只放「变更前后」与「为什么」，不放密码、
 * 不放邮箱全文、不放申请原因原文。注销审计要能在事后回答「谁在什么时候
 * 申请了注销、是否撤销过」，而不是复述用户写的话。
 *
 * <p><b>为什么需要 {@link #recordIndependent}</b>（第 8 批 smoke_billing 抓出来的缺陷）：
 * 「被拒绝的变更也要留痕」这条要求与「失败要抛异常」在同一条路上会打架——
 * 审计写在同一事务里，抛出 1706 后事务回滚，<b>审计行跟着一起消失</b>。
 * 冒烟里「但意向进了审计 期望 1 实际 0」就是这个。与第 7 批 D-111
 * （失败状态必须 {@code REQUIRES_NEW}）是同一类问题的两种表现。
 * <b>不能把整个方法改成非事务</b>：那样成功路径上「改订阅 + 写审计」就不再原子。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BillingAudit {

    /** 订阅。 */
    public static final String RESOURCE_SUBSCRIPTION = "subscription";
    /** 账号注销申请。 */
    public static final String RESOURCE_ACCOUNT_DELETION = "account_deletion_request";

    private final AuditLogMapper auditLogMapper;
    private final PlatformTransactionManager transactionManager;

    /**
     * 记一条成功审计。
     *
     * @param resourceType {@link #RESOURCE_SUBSCRIPTION} 或 {@link #RESOURCE_ACCOUNT_DELETION}
     * @param action       动作码，形如 {@code subscription.change} / {@code account.deletion-request}
     * @param resourceId   主资源 id（订阅 id 或注销申请 id）
     * @param detail       结构化明细（**不得含密码、邮箱全文**）
     */
    public void record(Long tenantId,
                       Long userId,
                       String resourceType,
                       String action,
                       Long resourceId,
                       Map<String, Object> detail) {
        record(tenantId, userId, resourceType, action, resourceId, AuditLog.RESULT_SUCCESS, detail);
    }

    /** 带结果的审计（用于「被拒绝」这类也要留痕的场景）。 */
    public void record(Long tenantId,
                       Long userId,
                       String resourceType,
                       String action,
                       Long resourceId,
                       String result,
                       Map<String, Object> detail) {
        try {
            auditLogMapper.insert(entry(tenantId, userId, AuditLog.ACTOR_USER, resourceType,
                    action, resourceId, result, detail));
        } catch (RuntimeException e) {
            log.error("写计费审计失败 action={} resourceId={}：{}", action, resourceId, e.toString());
        }
    }

    /**
     * 在<b>独立事务</b>里记审计：调用方随后抛异常回滚，这条审计仍会留下。
     *
     * <p>用于「拒绝了这次操作」的留痕（付费档变更被拒、注销被拒）。
     * 独立事务不能凭空得到：{@code REQUIRES_NEW} 会挂起外层事务、开一条新的物理事务，
     * 提交后即使外层回滚也已落库。用 {@link TransactionTemplate} 而非自调用注解，
     * 是因为同一 Bean 内的方法调用不走代理——那个坑在第 7 批已经踩过一次（D-111）。
     */
    public void recordIndependent(Long tenantId,
                                  Long userId,
                                  String resourceType,
                                  String action,
                                  Long resourceId,
                                  String result,
                                  Map<String, Object> detail) {
        AuditLog row = entry(tenantId, userId, AuditLog.ACTOR_USER, resourceType,
                action, resourceId, result, detail);
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            template.executeWithoutResult(status -> auditLogMapper.insert(row));
        } catch (RuntimeException e) {
            log.error("写计费审计失败（独立事务） action={} resourceId={}：{}",
                    action, resourceId, e.toString());
        }
    }

    /**
     * 记一条<b>脱敏形态</b>的审计：主体字段全空，只留「发生了什么」。
     *
     * <p>专供注销执行完成这类「主体已经不存在」的事件。若仍带着 {@code tenant_id} 写，
     * 就会在刚被脱敏的 {@code audit_log} 里留下一行指向已删租户的记录——冒烟断言
     * 「审计被脱敏且 detail 清空 期望 0 实际 1」抓的就是这个。
     *
     * <p>不设 {@code anonymized_at}：那一列表达的是「原本有主体、后来被抹掉」，
     * 而这条从来就没有主体。设成 NULL 也不违反 {@code ck_audit_anonymized}
     * （该约束的第一支就是 {@code anonymized_at IS NULL}）。
     */
    public void recordAnonymized(String action, String resourceType, Long resourceId,
                                 Map<String, Object> detail) {
        try {
            auditLogMapper.insert(entry(null, null, AuditLog.ACTOR_SYSTEM, resourceType,
                    action, resourceId, AuditLog.RESULT_SUCCESS, detail));
        } catch (RuntimeException e) {
            log.error("写脱敏审计失败 action={} resourceId={}：{}", action, resourceId, e.toString());
        }
    }

    private static AuditLog entry(Long tenantId,
                                  Long userId,
                                  String actorType,
                                  String resourceType,
                                  String action,
                                  Long resourceId,
                                  String result,
                                  Map<String, Object> detail) {
        AuditLog entry = new AuditLog();
        entry.setTenantId(tenantId);
        entry.setActorType(actorType);
        entry.setActorId(userId);
        entry.setAction(action);
        entry.setResourceType(resourceType);
        entry.setResourceId(resourceId);
        entry.setResult(result);
        entry.setDetail(JsonSupport.toJson(detail));
        entry.setRequestId(RequestIdHolder.current());
        return entry;
    }
}
