package com.diewei.application.media;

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
 * 媒体域的审计落点。
 *
 * <p>与 {@link com.diewei.application.knowledge.KnowledgeAudit} 同一取舍：
 * 审计是旁路，{@code catch RuntimeException} 只记 error 日志——主链路已经改完库
 * 之后再抛异常，只会让调用方以为失败而重试，制造重复写入。
 *
 * <p><b>resourceType 用两个值</b>：媒体资产（{@code media_asset}）与语音合成
 * （{@code speech_generation}）。后者虽然最终也产出一个媒体，但触发点是「用户
 * 对某条消息点了朗读」，后台排查时要按消息维度而不是媒体维度看。
 *
 * <p><b>detail 里绝不能放预签名 URL 的完整形式</b>：{@code X-Amz-Signature}
 * 就是一次性凭证。要记对象位置就记 {@code key} 或剥掉查询串的地址。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MediaAudit {

    /** 媒体资产。 */
    public static final String RESOURCE_MEDIA = "media_asset";
    /** 语音合成。 */
    public static final String RESOURCE_SPEECH = "speech_generation";

    private final AuditLogMapper auditLogMapper;

    /**
     * 记一条成功审计。
     *
     * @param resourceType {@link #RESOURCE_MEDIA} 或 {@link #RESOURCE_SPEECH}
     * @param action       动作码，形如 {@code media.presign} / {@code media.delete}
     * @param resourceId   主资源 id
     * @param detail       结构化明细（**不得含签名 URL 的查询串**）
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
            log.error("写媒体审计失败 action={} resourceId={}：{}", action, resourceId, e.toString());
        }
    }

    /**
     * 媒体不存在的统一出口。
     *
     * <p>跨租户与跨用户一律走这里（404，不 403）：媒体是用户私有资源，
     * 403 会泄露「这个 id 存在但不属于你」——拿 id 逐个试就能枚举出
     * 别人上传过多少东西、什么时候传的（AGENTS §9.2）。
     */
    public static BizException mediaNotFound() {
        return new BizException(ErrorCode.MEDIA_NOT_FOUND, "媒体不存在或不属于当前账号");
    }

    /** 媒体已过期的统一出口（410，与「不存在」区分：客户端应清理本地缓存而不是提示重新上传）。 */
    public static BizException mediaExpired() {
        return new BizException(ErrorCode.MEDIA_EXPIRED, "媒体已过期并被清理，请重新上传");
    }
}
