package com.diewei.domain.export.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 数据导出的只读查询（{@code EXPORT} 任务用）。
 *
 * <p><b>为什么单独一个 Mapper 而不是复用各域 Mapper</b>：导出要一次性把用户跨域的数据
 * 汇总成一份 JSON，涉及 6 张表；逐个借用各域 Mapper 会同时踩两个坑——①{@code Message}
 * 是 {@code tenant_id} HASH 16 分区表，{@code MessageMapper}/{@code ConversationMapper}
 * 是手写 SQL、不继承 {@code BaseMapper}，没有现成的「按用户取全部消息」；
 * ②导出只读、只取必要列（且**绝不取 password_hash / totp_secret**），用一份专用 SQL
 * 比在各域实体上加一堆导出专用方法更清晰，也不会污染业务 Mapper。
 *
 * <p><b>所有查询都带 {@code tenant_id} 且按用户过滤</b>（跨用户等同不存在）。消息因是
 * 分区表，条件里 {@code tenant_id} 也是分区裁剪键，缺了会扫 16 个分区。
 *
 * <p><b>时间列统一 {@code ::text}</b>：手写 {@code @Select} 不经过实体的 typeHandler，
 * 直接返回 {@code java.sql.Timestamp} 交 Jackson 会序列化成数字时间戳；转文本得到
 * 可读的 ISO 近似串，导出包因人而读，可读性优先。各表都做 LIMIT 上限，避免单次导出
 * 把整库拉进堆内存（超大用户会被截断——这是有意的成本边界，不是遗漏）。
 */
@Mapper
public interface DataExportMapper {

    /** 用户资料（不含密码哈希、TOTP 密钥）。 */
    @Select("""
            SELECT id, email, display_name, status, email_verified, created_at::text AS created_at
              FROM app_user
             WHERE id = #{userId} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    Map<String, Object> selectProfile(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /** 用户设置。 */
    @Select("""
            SELECT theme_mode, font_scale, language, notification_enabled, stream_enabled,
                   auto_play_tts, memory_auto_save, memory_confirm_threshold,
                   context_message_limit, default_model_id, created_at::text AS created_at
              FROM user_setting
             WHERE tenant_id = #{tenantId} AND user_id = #{userId} AND deleted_at IS NULL
            """)
    Map<String, Object> selectSettings(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /** Agent 列表。 */
    @Select("""
            SELECT id, name, short_intro, status, is_default, total_messages,
                   last_active_at::text AS last_active_at, created_at::text AS created_at
              FROM agent
             WHERE tenant_id = #{tenantId} AND user_id = #{userId} AND deleted_at IS NULL
             ORDER BY id
             LIMIT 200
            """)
    List<Map<String, Object>> selectAgents(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /** 该用户所有 Agent 下的结构化记忆。 */
    @Select("""
            SELECT m.id, m.agent_id, m.memory_type, m.memory_key, m.memory_content, m.confidence,
                   m.layer_type, m.fact_status, m.confirmation_status, m.is_locked, m.is_sensitive,
                   m.reinforce_count, m.version_no, m.created_at::text AS created_at
              FROM agent_memory m
              JOIN agent a ON a.id = m.agent_id AND a.tenant_id = m.tenant_id
             WHERE m.tenant_id = #{tenantId} AND a.user_id = #{userId}
               AND a.deleted_at IS NULL AND m.deleted_at IS NULL AND m.fact_status <> 'DELETED'
             ORDER BY m.id
             LIMIT 5000
            """)
    List<Map<String, Object>> selectMemories(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /** 会话列表。 */
    @Select("""
            SELECT id, agent_id, title, message_count, status,
                   created_at::text AS created_at, last_message_at::text AS last_message_at
              FROM conversation
             WHERE tenant_id = #{tenantId} AND user_id = #{userId} AND deleted_at IS NULL
             ORDER BY id
             LIMIT 2000
            """)
    List<Map<String, Object>> selectConversations(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /** 会话内全部消息（按会话切分用 conversation_id + seq 排序）。 */
    @Select("""
            SELECT ms.id, ms.conversation_id, ms.agent_id, ms.seq, ms.role, ms.content,
                   ms.content_format, ms.prompt_tokens, ms.completion_tokens, ms.created_at::text AS created_at
              FROM message ms
              JOIN conversation c ON c.id = ms.conversation_id AND c.tenant_id = ms.tenant_id
             WHERE ms.tenant_id = #{tenantId} AND c.user_id = #{userId}
               AND ms.deleted_at IS NULL AND c.deleted_at IS NULL
             ORDER BY ms.conversation_id, ms.seq
             LIMIT 20000
            """)
    List<Map<String, Object>> selectMessages(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /** 知识库文档清单（经 空间→Agent 归属到用户；不含切片正文）。 */
    @Select("""
            SELECT d.id, d.space_id, d.file_name, d.file_ext, d.mime_type, d.file_size, d.status,
                   d.chunk_count, d.token_count, d.created_at::text AS created_at
              FROM knowledge_document d
              JOIN knowledge_space ks ON ks.id = d.space_id AND ks.tenant_id = d.tenant_id
              JOIN agent a ON a.id = ks.agent_id AND a.tenant_id = d.tenant_id
             WHERE d.tenant_id = #{tenantId} AND a.user_id = #{userId}
               AND d.deleted_at IS NULL AND ks.deleted_at IS NULL AND a.deleted_at IS NULL
             ORDER BY d.id
             LIMIT 5000
            """)
    List<Map<String, Object>> selectKnowledgeDocuments(@Param("tenantId") Long tenantId,
                                                       @Param("userId") Long userId);

    /** 媒体清单（元信息，不含对象内容）。 */
    @Select("""
            SELECT id, media_type, file_name, mime_type, file_size, status, ref_count,
                   created_at::text AS created_at
              FROM media_asset
             WHERE tenant_id = #{tenantId} AND user_id = #{userId} AND deleted_at IS NULL
             ORDER BY id
             LIMIT 2000
            """)
    List<Map<String, Object>> selectMediaAssets(@Param("tenantId") Long tenantId, @Param("userId") Long userId);
}
