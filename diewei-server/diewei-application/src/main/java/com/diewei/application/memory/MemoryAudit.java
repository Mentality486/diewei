package com.diewei.application.memory;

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
 * 记忆域的审计落点。
 *
 * <p>为什么单独一个类而不是每个服务各写一份 {@code private void audit(...)}：
 * 记忆域有四个服务（记忆本体 / 确认 / 删除 / 冲突），审计字段一旦各写一遍，
 * 迟早出现「同一个动作两种 action 名」。共用一份能保证 {@code audit_log} 里
 * 的 {@code resource_type} 与 {@code action} 词表唯一。
 *
 * <p>审计失败不阻断用户请求（与 {@code ApiKeyService#audit} 同一取舍）：审计是旁路，
 * 主链路已经改完了库，此时抛异常只会让调用方以为操作失败而重试，反而制造重复写入。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryAudit {

    /** 记忆类资源的统一 resourceType，便于后台按资源类型检索。 */
    public static final String RESOURCE_TYPE = "agent_memory";

    private final AuditLogMapper auditLogMapper;

    /**
     * 记一条成功审计。
     *
     * @param action     动作码，形如 {@code memory.create} / {@code memory.confirm}
     * @param resourceId 主资源 id（记忆 id 或删除任务 id）
     * @param detail     结构化明细，序列化后进 {@code audit_log.detail}（jsonb）
     */
    public void record(Long tenantId, Long userId, String action, Long resourceId, Map<String, Object> detail) {
        try {
            AuditLog entry = new AuditLog();
            entry.setTenantId(tenantId);
            entry.setActorType(AuditLog.ACTOR_USER);
            entry.setActorId(userId);
            entry.setAction(action);
            entry.setResourceType(RESOURCE_TYPE);
            entry.setResourceId(resourceId);
            entry.setResult(AuditLog.RESULT_SUCCESS);
            entry.setDetail(JsonSupport.toJson(detail));
            entry.setRequestId(RequestIdHolder.current());
            auditLogMapper.insert(entry);
        } catch (RuntimeException e) {
            log.error("写记忆审计失败 action={} resourceId={}：{}", action, resourceId, e.toString());
        }
    }

    /** 越权/不存在的统一出口：一律 1401，不区分「没这条」与「不是你的」。 */
    public static BizException notFound() {
        return new BizException(ErrorCode.MEMORY_NOT_FOUND, "记忆不存在或不属于当前账号");
    }
}
