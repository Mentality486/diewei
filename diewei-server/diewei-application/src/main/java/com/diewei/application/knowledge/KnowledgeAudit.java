package com.diewei.application.knowledge;

import com.diewei.application.chat.JsonSupport;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.RequestIdHolder;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.mapper.AuditLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 知识库域的审计落点。
 *
 * <p>与 {@link com.diewei.application.memory.MemoryAudit} 同一取舍：审计是旁路，
 * 主链路已经改完库之后再抛异常，只会让调用方以为操作失败而重试，反而制造重复写入。
 * 所以 {@code catch RuntimeException} 只记 error 日志。
 *
 * <p><b>resourceType 用两个值而不是一个</b>：空间（{@code knowledge_space}）与
 * 文档（{@code knowledge_document}）是两类生命周期完全不同的资源——空间可以被
 * 整个删掉，文档会异步经历解析与索引。后台按 {@code resource_type} 检索时，
 * 混成一个值就没法只查「文档发生了什么」。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KnowledgeAudit {

    /** 知识空间。 */
    public static final String RESOURCE_SPACE = "knowledge_space";
    /** 知识文档。 */
    public static final String RESOURCE_DOCUMENT = "knowledge_document";

    private final AuditLogMapper auditLogMapper;

    /**
     * 记一条成功审计。
     *
     * @param resourceType {@link #RESOURCE_SPACE} 或 {@link #RESOURCE_DOCUMENT}
     * @param action       动作码，形如 {@code knowledge.space.create} / {@code knowledge.document.presign}
     * @param resourceId   主资源 id
     * @param detail       结构化明细，序列化后进 {@code audit_log.detail}（jsonb）
     */
    public void record(Long tenantId,
                       Long userId,
                       String resourceType,
                       String action,
                       Long resourceId,
                       Map<String, Object> detail) {
        try {
            AuditLog entry = new AuditLog();
            entry.setTenantId(tenantId);
            entry.setActorType(AuditLog.ACTOR_USER);
            entry.setActorId(userId);
            entry.setAction(action);
            entry.setResourceType(resourceType);
            entry.setResourceId(resourceId);
            entry.setResult(AuditLog.RESULT_SUCCESS);
            entry.setDetail(JsonSupport.toJson(detail));
            entry.setRequestId(RequestIdHolder.current());
            auditLogMapper.insert(entry);
        } catch (RuntimeException e) {
            log.error("写知识库审计失败 action={} resourceId={}：{}", action, resourceId, e.toString());
        }
    }

    /**
     * 空间不存在的统一出口。
     *
     * <p>跨租户访问一律走这里（404 而不是 403）：403 会泄露「这个 id 存在但不是你的」，
     * 拿 id 逐个试就能枚举出别人有哪些空间（AGENTS §9.2）。
     */
    public static BizException spaceNotFound() {
        return new BizException(ErrorCode.SPACE_NOT_FOUND, "知识空间不存在或不属于当前账号");
    }

    /** 文档不存在的统一出口，口径同上。 */
    public static BizException documentNotFound() {
        return new BizException(ErrorCode.DOCUMENT_NOT_FOUND, "文档不存在或不属于当前账号");
    }
}
