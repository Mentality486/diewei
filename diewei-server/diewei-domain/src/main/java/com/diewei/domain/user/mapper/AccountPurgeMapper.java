package com.diewei.domain.user.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 账号注销的物理清除与脱敏（D-041、D-126）。
 *
 * <p><b>为什么是一堆手写 DELETE 而不是靠外键级联</b>：库上这些外键绝大多数是
 * {@code NO ACTION}（只有 {@code agent_memory} 的几个子表与
 * {@code knowledge_document}/{@code media_asset} 的子表是 {@code CASCADE}）。
 * 想让 {@code DELETE FROM app_user} 一次带走全部，就得给 40 多条外键补
 * {@code ON DELETE CASCADE}——那等于把「误删一行用户会静默抹掉他全部数据」
 * 变成库层默认行为。第 7 批删会话时踩过同款坑（D-114），结论是**级联是静默的，
 * 不许作为删除路径的正确性依赖**，顺序显式写出来才看得清漏了谁。
 *
 * <p><b>删除顺序 = 外键的拓扑序（子表先于父表）</b>。下面方法的排列顺序就是执行顺序，
 * 每一步都注释「为什么排在这里」。执行器按同一顺序调用。
 *
 * <p><b>三张事实表只脱敏不删</b>（{@code audit_log} / {@code model_usage} /
 * {@code quota_transaction}）：它们是合规审计与计费对账的依据，按 D-041 保留 3 年。
 * 脱敏要满足各自的 {@code ck_*_anonymized} 约束（把 {@code tenant_id/user_id} 置 0 等）。
 * 其中 {@code audit_log} 与 {@code quota_transaction} 挂了<b>追加型表触发器</b>
 * （禁止 UPDATE/DELETE），必须先用 {@code SET LOCAL diewei.allow_append_only_mutation = 'on'}
 * 显式开闸——这是库刻意留的后门，写在这里而不是靠超级用户绕。
 *
 * <p><b>全部方法都带 {@code tenant_id} 条件</b>：注销是「删这个人」，不是
 * 「删这张表里所有数据」。少写一个 {@code AND tenant_id = ?} 的后果是所有租户
 * 一起被清空，而这行代码在测试库里跑起来完全正常（只有一个租户）。
 */
@Mapper
public interface AccountPurgeMapper {

    /**
     * 开闸：允许对追加型表做 UPDATE（脱敏）。
     *
     * <p>{@code SET LOCAL} 只在当前事务内有效，事务结束自动恢复，
     * 不会影响同连接后续的其它写入。
     */
    @Update("SET LOCAL diewei.allow_append_only_mutation = 'on'")
    int allowAppendOnlyMutation();

    // ── 知识库：embedding → chunk → document → space ─────────────────────
    // embedding 引用 chunk 与 document，必须先删；space 是 document 的父表。

    @Update("DELETE FROM knowledge_embedding WHERE tenant_id = #{tenantId}")
    int purgeKnowledgeEmbeddings(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM knowledge_chunk WHERE tenant_id = #{tenantId}")
    int purgeKnowledgeChunks(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM knowledge_document WHERE tenant_id = #{tenantId}")
    int purgeKnowledgeDocuments(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM knowledge_space WHERE tenant_id = #{tenantId}")
    int purgeKnowledgeSpaces(@Param("tenantId") Long tenantId);

    // ── 媒体：分析/转写 → 资产 ─────────────────────────────────────────

    @Update("DELETE FROM media_analysis WHERE tenant_id = #{tenantId}")
    int purgeMediaAnalyses(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM audio_transcript WHERE tenant_id = #{tenantId}")
    int purgeAudioTranscripts(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM audio_processing_job WHERE tenant_id = #{tenantId}")
    int purgeAudioProcessingJobs(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM media_cleanup_task WHERE tenant_id = #{tenantId}")
    int purgeMediaCleanupTasks(@Param("tenantId") Long tenantId);

    // ── 消息：分段/媒体关联 → 消息（分区表按父表 DELETE 自动路由）────────

    @Update("DELETE FROM message_part WHERE tenant_id = #{tenantId}")
    int purgeMessageParts(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM message_media WHERE tenant_id = #{tenantId}")
    int purgeMessageMedia(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM channel_message_mapping WHERE tenant_id = #{tenantId}")
    int purgeChannelMessageMappings(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM message WHERE tenant_id = #{tenantId}")
    int purgeMessages(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM conversation_summary WHERE tenant_id = #{tenantId}")
    int purgeConversationSummaries(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM channel_session WHERE tenant_id = #{tenantId}")
    int purgeChannelSessions(@Param("tenantId") Long tenantId);

    // ── 记忆：来源/版本 → 确认/冲突/检索日志 → 记忆本体 ──────────────────

    @Update("DELETE FROM memory_source WHERE tenant_id = #{tenantId}")
    int purgeMemorySources(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM memory_version WHERE tenant_id = #{tenantId}")
    int purgeMemoryVersions(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM memory_confirmation WHERE tenant_id = #{tenantId}")
    int purgeMemoryConfirmations(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM memory_conflict WHERE tenant_id = #{tenantId}")
    int purgeMemoryConflicts(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM memory_retrieval_log WHERE tenant_id = #{tenantId}")
    int purgeMemoryRetrievalLogs(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM agent_memory WHERE tenant_id = #{tenantId}")
    int purgeAgentMemories(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM memory_deletion_task WHERE tenant_id = #{tenantId}")
    int purgeMemoryDeletionTasks(@Param("tenantId") Long tenantId);

    // ── 提醒与关键事件 ─────────────────────────────────────────────────

    @Update("DELETE FROM reminder_execution_log WHERE tenant_id = #{tenantId}")
    int purgeReminderExecutionLogs(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM reminder WHERE tenant_id = #{tenantId}")
    int purgeReminders(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM key_event WHERE tenant_id = #{tenantId}")
    int purgeKeyEvents(@Param("tenantId") Long tenantId);

    // ── Agent：人格版本 → 人格/设置/模型配置/成长档案 → conversation → agent ──
    // conversation 的 agent_id 与 message 的 conversation_id 都是 NO ACTION，
    // 所以 conversation 必须在 message 之后、agent 之前删。

    @Update("DELETE FROM agent_persona_version WHERE tenant_id = #{tenantId}")
    int purgePersonaVersions(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM agent_persona WHERE tenant_id = #{tenantId}")
    int purgePersonas(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM agent_setting WHERE tenant_id = #{tenantId}")
    int purgeAgentSettings(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM agent_model_config WHERE tenant_id = #{tenantId}")
    int purgeAgentModelConfigs(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM agent_growth_profile WHERE tenant_id = #{tenantId}")
    int purgeAgentGrowthProfiles(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM conversation WHERE tenant_id = #{tenantId}")
    int purgeConversations(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM agent WHERE tenant_id = #{tenantId}")
    int purgeAgents(@Param("tenantId") Long tenantId);

    // ── 媒体资产本体（此时 message_media / media_analysis 已空，ref 不再是屏障）──

    @Update("DELETE FROM media_asset WHERE tenant_id = #{tenantId}")
    int purgeMediaAssets(@Param("tenantId") Long tenantId);

    // ── 异步任务与邮件：先日志后任务 ────────────────────────────────────

    @Update("DELETE FROM job_execution_log WHERE tenant_id = #{tenantId}")
    int purgeJobExecutionLogs(@Param("tenantId") Long tenantId);

    /**
     * 删该租户的异步任务行，但<b>留下当前这条注销任务</b>。
     *
     * <p>为什么要 {@code keepJobId}（第 8 批 smoke_billing 抓出来的自噬）：
     * 注销是由一条 {@code DELETION} 任务驱动的，而执行器跑完还要回写这条任务的
     * 状态（{@code markSucceeded} / {@code findActiveByDedup}）。若把它一起删掉，
     * 回写就落在空处——冒烟里表现为「async_job 收敛为 SUCCEEDED 期望 SUCCEEDED 实际 空」，
     * 运维在后台看到的是一张没有执行记录的表。
     *
     * <p>写成 {@code (#{keepJobId} IS NULL OR id <> #{keepJobId})} 而不是分两个方法：
     * 调用方可能没有 jobId（例如手工触发的一次清理），一个方法覆盖两种情形少一处分叉。
     */
    @Update("""
            DELETE FROM async_job
             WHERE tenant_id = #{tenantId}
               AND (#{keepJobId} IS NULL OR id <> #{keepJobId})
            """)
    int purgeAsyncJobs(@Param("tenantId") Long tenantId, @Param("keepJobId") Long keepJobId);

    @Update("DELETE FROM mail_send_log WHERE tenant_id = #{tenantId}")
    int purgeMailSendLogs(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM channel_binding WHERE tenant_id = #{tenantId}")
    int purgeChannelBindings(@Param("tenantId") Long tenantId);

    // ── 账号本身：会话先于设备，设备先于用户 ────────────────────────────

    @Update("DELETE FROM speech_generation WHERE tenant_id = #{tenantId}")
    int purgeSpeechGenerations(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM user_session WHERE tenant_id = #{tenantId}")
    int purgeUserSessions(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM user_device WHERE tenant_id = #{tenantId}")
    int purgeUserDevices(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM user_api_key WHERE tenant_id = #{tenantId}")
    int purgeUserApiKeys(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM user_setting WHERE tenant_id = #{tenantId}")
    int purgeUserSettings(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM user_profile WHERE tenant_id = #{tenantId}")
    int purgeUserProfiles(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM user_role WHERE tenant_id = #{tenantId}")
    int purgeUserRoles(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM entitlement WHERE tenant_id = #{tenantId}")
    int purgeEntitlements(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM subscription WHERE tenant_id = #{tenantId}")
    int purgeSubscriptions(@Param("tenantId") Long tenantId);

    @Update("DELETE FROM quota_account WHERE tenant_id = #{tenantId}")
    int purgeQuotaAccounts(@Param("tenantId") Long tenantId);

    // ── 脱敏：三张事实表保留 3 年，把主体标识抹掉 ────────────────────────

    /**
     * 额度流水脱敏。
     *
     * <p>满足 {@code ck_quota_tx_anonymized}：{@code tenant_id=0 AND user_id=0
     * AND account_id=0 AND remark IS NULL AND ref_id IS NULL AND operator_id IS NULL}。
     * 注意 {@code amount} 与 {@code balance_after} <b>保留</b>——对账要的是数字，
     * 不是「谁花的」。
     *
     * <p><b>为什么必须同时重写 {@code idempotency_key}</b>：这张表的唯一索引是
     * {@code (tenant_id, idempotency_key)}。脱敏把 {@code tenant_id} 全压成 0 之后，
     * 两个不同租户的 {@code chat:<消息id>:settle} 会在 {@code tenant_id=0} 这一格里撞键——
     * <b>第一个账号注销成功，第二个账号注销时整个事务就抛
     * {@code duplicate key value violates unique constraint
     * "quota_transaction_p0_tenant_id_idempotency_key_idx"}</b>，注销永远做不完
     * （实测：第二轮冒烟 13 条断言连带失败，WorkerRuntime 里只剩这一条 DuplicateKeyException）。
     *
     * <p>而且这个键本身就带主体信息（{@code chat:bl-msg-1:settle} 能反查到具体消息），
     * 保留它等于脱敏脱了一半。所以改成 {@code anonymized:<行id>}：仍非空、仍唯一、
     * 但不再指向任何业务对象。
     */
    @Update("""
            UPDATE quota_transaction
               SET tenant_id = 0,
                   user_id = 0,
                   account_id = 0,
                   idempotency_key = 'anonymized:' || id,
                   remark = NULL,
                   ref_id = NULL,
                   operator_id = NULL,
                   subject_hash = NULL,
                   anonymized_at = now()
             WHERE tenant_id = #{tenantId}
               AND anonymized_at IS NULL
            """)
    int anonymizeQuotaTransactions(@Param("tenantId") Long tenantId);

    /**
     * 审计日志脱敏。
     *
     * <p>满足 {@code ck_audit_anonymized}：{@code tenant_id/actor_id/actor_name/reason/
     * ip_address/user_agent} 全置空、{@code detail='{}'}。{@code action} 与
     * {@code resource_type} 保留——审计价值在「发生过什么操作」，不在「谁做的」。
     */
    @Update("""
            UPDATE audit_log
               SET tenant_id = NULL,
                   actor_id = NULL,
                   actor_name = NULL,
                   reason = NULL,
                   detail = '{}'::jsonb,
                   ip_address = NULL,
                   user_agent = NULL,
                   subject_hash = NULL,
                   anonymized_at = now()
             WHERE tenant_id = #{tenantId}
               AND anonymized_at IS NULL
            """)
    int anonymizeAuditLogs(@Param("tenantId") Long tenantId);

    /**
     * 模型用量脱敏。
     *
     * <p>满足 {@code ck_model_usage_anonymized}：{@code tenant_id=0 AND user_id=0
     * AND agent_id/conversation_id/message_id} 全置 NULL。token 数与
     * {@code model_id} 保留——平台侧容量规划要用。
     */
    @Update("""
            UPDATE model_usage
               SET tenant_id = 0,
                   user_id = 0,
                   agent_id = NULL,
                   conversation_id = NULL,
                   message_id = NULL,
                   subject_hash = NULL,
                   anonymized_at = now()
             WHERE tenant_id = #{tenantId}
               AND anonymized_at IS NULL
            """)
    int anonymizeModelUsages(@Param("tenantId") Long tenantId);

    // ── 用户行与租户行 ─────────────────────────────────────────────────

    @Update("DELETE FROM app_user WHERE id = #{userId} AND tenant_id = #{tenantId}")
    int purgeAppUser(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /** 该租户还剩几个用户（决定是否连租户一起删）。 */
    @Select("SELECT count(*) FROM app_user WHERE tenant_id = #{tenantId}")
    int countUsersInTenant(@Param("tenantId") Long tenantId);

    /**
     * 删租户行。
     *
     * <p>只在「这个租户下已无任何用户」时调用——租户是计费与配额的隔离单位，
     * 一个租户里可能还有别的成员（V1.1 团队形态），那时必须留着。
     */
    @Update("DELETE FROM tenant WHERE id = #{tenantId}")
    int purgeTenant(@Param("tenantId") Long tenantId);
}
