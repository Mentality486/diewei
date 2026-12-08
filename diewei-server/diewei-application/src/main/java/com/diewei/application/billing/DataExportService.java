package com.diewei.application.billing;

import com.diewei.application.chat.JsonSupport;
import com.diewei.common.port.StorageGateway;
import com.diewei.domain.export.mapper.DataExportMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 生成用户数据导出包（{@code EXPORT} 任务的业务实现）。
 *
 * <p><b>职责边界</b>：本类只「取数据、序列化、写对象存储、返回结果元信息」。
 * 任务状态机归 worker 运行时（{@code WorkerRuntime}），handler 只调本类。
 *
 * <p><b>包内容（AC-AUTH-16）</b>：用户资料、设置、Agent、记忆、会话与消息、知识文档清单、
 * 媒体清单。**不含**密码哈希、TOTP 密钥、其它用户的任何数据；媒体与知识文档只导出
 * 元信息清单（对象内容不走导出包，避免把大对象塞进一次内存操作——这既是成本边界也是隐私边界）。
 *
 * <p><b>产物保留 7 天</b>：{@code expiresAt} 写进结果，过期后 {@code GET} 状态接口会回
 * {@code EXPIRED} 且不再签发下载链接。对象本身不做物理删除（本环境对象存储无生命周期规则），
 * 过期只是「不再提供入口」——如需真正回收，由后续 {@code MEDIA_CLEANUP} 类任务扩展。
 *
 * <p><b>为什么要写对象存储而不是直接返回大 JSON</b>：导出包可能几十 MB，塞进 HTTP 响应
 * 要走后端中转 + nginx 缓冲；用 {@link StorageGateway#putObject} 归档、让用户走预签名
 * 下载，与媒体/知识库文档同一条路径（D-101 的键规则精神）。
 */
@Service
public class DataExportService {

    private static final Logger log = LoggerFactory.getLogger(DataExportService.class);

    /** 导出包保留时长。契约口径：生成后 7 天可下载。 */
    static final Duration EXPORT_TTL = Duration.ofDays(7);

    /** 导出包 schema 版本，便于将来格式演进时用户/工具识别。 */
    static final String SCHEMA = "diewei-export-v1";

    private final DataExportMapper exportMapper;
    private final StorageGateway storageGateway;

    public DataExportService(DataExportMapper exportMapper, StorageGateway storageGateway) {
        this.exportMapper = exportMapper;
        this.storageGateway = storageGateway;
    }

    /**
     * 生成导出包并写入对象存储。
     *
     * @return 结果 JSON（{@code objectKey/sizeBytes/generatedAt/expiresAt}），由 handler 存入
     *         {@code async_job.result}，状态接口再据此签发下载链接
     */
    public String generate(long tenantId, long userId, long jobId) {
        Instant now = Instant.now();

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schema", SCHEMA);
        root.put("generatedAt", now.toString());
        root.put("tenantId", tenantId);
        root.put("userId", userId);
        root.put("profile", exportMapper.selectProfile(tenantId, userId));
        root.put("settings", exportMapper.selectSettings(tenantId, userId));
        root.put("agents", exportMapper.selectAgents(tenantId, userId));
        root.put("memories", exportMapper.selectMemories(tenantId, userId));
        root.put("conversations", exportMapper.selectConversations(tenantId, userId));
        root.put("messages", exportMapper.selectMessages(tenantId, userId));
        root.put("knowledgeDocuments", exportMapper.selectKnowledgeDocuments(tenantId, userId));
        root.put("mediaAssets", exportMapper.selectMediaAssets(tenantId, userId));

        byte[] bytes;
        try {
            bytes = JsonSupport.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(root);
        } catch (Exception e) {
            throw new IllegalStateException("导出包序列化失败 userId=" + userId, e);
        }

        String objectKey = tenantId + "/exports/" + userId + "/" + jobId + "-" + now.toEpochMilli() + ".json";
        storageGateway.putObject(objectKey, bytes, "application/json");

        Instant expiresAt = now.plus(EXPORT_TTL);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("objectKey", objectKey);
        result.put("sizeBytes", (long) bytes.length);
        result.put("generatedAt", now.toString());
        result.put("expiresAt", expiresAt.toString());

        log.info("数据导出包已生成 userId={} jobId={} size={}B", userId, jobId, bytes.length);
        return JsonSupport.toJson(result);
    }
}
