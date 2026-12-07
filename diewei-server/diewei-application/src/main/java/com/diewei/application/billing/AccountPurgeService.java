package com.diewei.application.billing;

import com.diewei.domain.user.entity.DataDeletionRequest;
import com.diewei.domain.user.mapper.AccountPurgeMapper;
import com.diewei.domain.user.mapper.DataDeletionRequestMapper;
import com.diewei.domain.user.mapper.AppUserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 注销的执行体：把一个人的业务数据物理删除、把三张事实表脱敏、删掉账号与租户行。
 *
 * <p><b>为什么整个清除是一个事务</b>：删到一半崩溃时，「哪些表已删、哪些没删」这种
 * 中间态是没法对外解释的——用户看到的是「账号还在但聊天记录没了」。一个事务要么全成、
 * 要么全回滚，重试时从头再删一遍（DELETE 天然幂等）。代价是长事务持锁几秒到几十秒，
 * 但注销是低频操作且针对单个租户，不会与正常流量冲突。
 *
 * <p><b>{@code step_status} 记录的是「上一次跑到哪」而不是「跳过已完成的步骤」</b>：
 * 因为事务回滚后库里的数据是完整的旧状态，跳过就等于漏删。它存在的意义只有两个——
 * 失败时运维能看出卡在哪一类表，以及成功时留下「删了多少行」的凭据。
 *
 * <p><b>为什么先 {@code allowAppendOnlyMutation}</b>：{@code audit_log} /
 * {@code quota_transaction}（以及 {@code memory_version} / {@code agent_persona_version}）
 * 上挂了「禁止 UPDATE/DELETE」的触发器。它们的删除/脱敏必须显式开闸，
 * 这是库刻意留的口子（{@code diewei.allow_append_only_mutation}），
 * 目的是让「谁改了追加型表」这件事在代码里看得见。
 */
@Service
public class AccountPurgeService {

    private static final Logger log = LoggerFactory.getLogger(AccountPurgeService.class);

    private final AccountPurgeMapper purgeMapper;
    private final DataDeletionRequestMapper requestMapper;
    private final AppUserMapper appUserMapper;
    private final BillingAudit audit;

    public AccountPurgeService(AccountPurgeMapper purgeMapper,
                               DataDeletionRequestMapper requestMapper,
                               AppUserMapper appUserMapper,
                               BillingAudit audit) {
        this.purgeMapper = purgeMapper;
        this.requestMapper = requestMapper;
        this.appUserMapper = appUserMapper;
        this.audit = audit;
    }

    /**
     * 执行清除。
     *
     * @param request   已被执行器 {@code claim} 成 RUNNING 的申请
     * @param keepJobId 当前这条注销任务的 {@code async_job.id}；会被排除在删除之外，
     *                  否则执行器跑完无法回写自己的状态（冒烟里表现为「任务行凭空消失」）
     * @return 各表删除行数（写进 {@code step_status}，便于事后核对）
     */
    @Transactional
    public Map<String, Object> purge(DataDeletionRequest request, Long keepJobId) {
        Long tenantId = request.getTenantId();
        Long userId = request.getUserId();
        if (tenantId == null || userId == null) {
            // 之前已经被 SET NULL 过一次（重复执行）。此时按 tenantId 删会误删别人的数据，
            // 只能认定「已处理完」——这是唯一安全的判断。
            throw new IllegalStateException(
                    "注销申请 " + request.getId() + " 的 tenantId/userId 已被置空，无法按主体清除");
        }

        Map<String, Object> counts = new LinkedHashMap<>();
        purgeMapper.allowAppendOnlyMutation();

        // 顺序 = AccountPurgeMapper 里的方法顺序 = 外键拓扑序（子表先于父表）。
        // 每一步都记账：失败时 step_status 停在最后成功的键上，运维一眼能看出卡在哪。
        counts.put("knowledgeEmbeddings", purgeMapper.purgeKnowledgeEmbeddings(tenantId));
        counts.put("knowledgeChunks", purgeMapper.purgeKnowledgeChunks(tenantId));
        counts.put("knowledgeDocuments", purgeMapper.purgeKnowledgeDocuments(tenantId));
        counts.put("knowledgeSpaces", purgeMapper.purgeKnowledgeSpaces(tenantId));
        checkpoint(request.getId(), counts, "knowledge");

        counts.put("mediaAnalyses", purgeMapper.purgeMediaAnalyses(tenantId));
        counts.put("audioTranscripts", purgeMapper.purgeAudioTranscripts(tenantId));
        counts.put("audioProcessingJobs", purgeMapper.purgeAudioProcessingJobs(tenantId));
        counts.put("mediaCleanupTasks", purgeMapper.purgeMediaCleanupTasks(tenantId));
        counts.put("messageParts", purgeMapper.purgeMessageParts(tenantId));
        counts.put("messageMedia", purgeMapper.purgeMessageMedia(tenantId));
        counts.put("channelMessageMappings", purgeMapper.purgeChannelMessageMappings(tenantId));
        counts.put("messages", purgeMapper.purgeMessages(tenantId));
        counts.put("conversationSummaries", purgeMapper.purgeConversationSummaries(tenantId));
        counts.put("channelSessions", purgeMapper.purgeChannelSessions(tenantId));
        checkpoint(request.getId(), counts, "mediaAndMessages");

        counts.put("memorySources", purgeMapper.purgeMemorySources(tenantId));
        counts.put("memoryVersions", purgeMapper.purgeMemoryVersions(tenantId));
        counts.put("memoryConfirmations", purgeMapper.purgeMemoryConfirmations(tenantId));
        counts.put("memoryConflicts", purgeMapper.purgeMemoryConflicts(tenantId));
        counts.put("memoryRetrievalLogs", purgeMapper.purgeMemoryRetrievalLogs(tenantId));
        counts.put("agentMemories", purgeMapper.purgeAgentMemories(tenantId));
        counts.put("memoryDeletionTasks", purgeMapper.purgeMemoryDeletionTasks(tenantId));
        counts.put("reminderExecutionLogs", purgeMapper.purgeReminderExecutionLogs(tenantId));
        counts.put("reminders", purgeMapper.purgeReminders(tenantId));
        counts.put("keyEvents", purgeMapper.purgeKeyEvents(tenantId));
        checkpoint(request.getId(), counts, "memory");

        counts.put("personaVersions", purgeMapper.purgePersonaVersions(tenantId));
        counts.put("personas", purgeMapper.purgePersonas(tenantId));
        counts.put("agentSettings", purgeMapper.purgeAgentSettings(tenantId));
        counts.put("agentModelConfigs", purgeMapper.purgeAgentModelConfigs(tenantId));
        counts.put("agentGrowthProfiles", purgeMapper.purgeAgentGrowthProfiles(tenantId));
        counts.put("conversations", purgeMapper.purgeConversations(tenantId));
        counts.put("agents", purgeMapper.purgeAgents(tenantId));
        counts.put("mediaAssets", purgeMapper.purgeMediaAssets(tenantId));
        counts.put("jobExecutionLogs", purgeMapper.purgeJobExecutionLogs(tenantId));
        counts.put("asyncJobs", purgeMapper.purgeAsyncJobs(tenantId, keepJobId));
        counts.put("mailSendLogs", purgeMapper.purgeMailSendLogs(tenantId));
        counts.put("channelBindings", purgeMapper.purgeChannelBindings(tenantId));
        checkpoint(request.getId(), counts, "agentAndMedia");

        counts.put("speechGenerations", purgeMapper.purgeSpeechGenerations(tenantId));
        counts.put("userSessions", purgeMapper.purgeUserSessions(tenantId));
        counts.put("userDevices", purgeMapper.purgeUserDevices(tenantId));
        counts.put("userApiKeys", purgeMapper.purgeUserApiKeys(tenantId));
        counts.put("userSettings", purgeMapper.purgeUserSettings(tenantId));
        counts.put("userProfiles", purgeMapper.purgeUserProfiles(tenantId));
        counts.put("userRoles", purgeMapper.purgeUserRoles(tenantId));
        counts.put("entitlements", purgeMapper.purgeEntitlements(tenantId));
        counts.put("subscriptions", purgeMapper.purgeSubscriptions(tenantId));
        counts.put("quotaAccounts", purgeMapper.purgeQuotaAccounts(tenantId));
        checkpoint(request.getId(), counts, "accountScoped");

        // 脱敏放在删用户行之前：这三张表的 tenant_id 是 NOT NULL，置 0 后不再指向真实租户。
        counts.put("anonymizedQuotaTx", purgeMapper.anonymizeQuotaTransactions(tenantId));
        counts.put("anonymizedAuditLogs", purgeMapper.anonymizeAuditLogs(tenantId));
        counts.put("anonymizedModelUsage", purgeMapper.anonymizeModelUsages(tenantId));
        checkpoint(request.getId(), counts, "anonymized");

        counts.put("appUser", purgeMapper.purgeAppUser(tenantId, userId));
        int remaining = purgeMapper.countUsersInTenant(tenantId);
        counts.put("usersLeftInTenant", remaining);
        if (remaining == 0) {
            // 租户只剩这一个用户：连租户行一起删。tenant 0 行也要留着就是脏数据，
            // 而 tenant 是配额与隔离单位，留着会让「注册同名租户」撞唯一索引。
            counts.put("tenant", purgeMapper.purgeTenant(tenantId));
        }

        // 这条审计必须写「脱敏形态」（tenant_id/user 全空）。
        // 上面刚 anonymizeAuditLogs 抹掉了该租户的全部审计，若这里再带 tenant_id 写一行，
        // 等于在刚擦干净的墙上留个手印——冒烟断言「审计被脱敏且 detail 清空 期望 0 实际 1」。
        audit.recordAnonymized("deletion_executed", BillingAudit.RESOURCE_ACCOUNT_DELETION,
                request.getId(), Map.copyOf(counts));
        log.warn("账号数据已物理清除 requestId={} tenantId={} userId={} 行数={}",
                request.getId(), tenantId, userId, counts);
        return counts;
    }

    /** 收尾：申请置 SUCCEEDED，并把行数写进 {@code step_status}。 */
    @Transactional
    public void finish(DataDeletionRequest request, Map<String, Object> counts) {
        requestMapper.updateStepStatus(request.getId(), toJson(counts));
        requestMapper.markSucceeded(request.getId(), Instant.now());
    }

    /** 失败：申请置 FAILED 并记错误（不回退 PENDING，见 mapper 注释）。 */
    @Transactional
    public void fail(Long requestId, String error) {
        requestMapper.markFailed(requestId, error, Instant.now());
    }

    /** 断点：把当前进度写进 {@code step_status}（观测用，不参与跳过判定）。 */
    private void checkpoint(Long requestId, Map<String, Object> counts, String stage) {
        Map<String, Object> snapshot = new LinkedHashMap<>(counts);
        snapshot.put("stage", stage);
        requestMapper.updateStepStatus(requestId, toJson(snapshot));
    }

    private static String toJson(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append('"').append(e.getKey()).append("\":");
            Object v = e.getValue();
            if (v instanceof Number) {
                sb.append(v);
            } else {
                sb.append('"').append(escape(String.valueOf(v))).append('"');
            }
        }
        return sb.append('}').toString();
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
