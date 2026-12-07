package com.diewei.worker.job.handler;

import com.diewei.application.billing.AccountPurgeService;
import com.diewei.application.chat.JsonSupport;
import com.diewei.common.enums.JobType;
import com.diewei.domain.memory.entity.AgentMemory;
import com.diewei.domain.memory.entity.MemoryDeletionTask;
import com.diewei.domain.memory.mapper.AgentMemoryMapper;
import com.diewei.domain.memory.mapper.MemoryDeletionTaskMapper;
import com.diewei.domain.memory.mapper.MemorySourceMapper;
import com.diewei.domain.system.entity.AsyncJob;
import com.diewei.domain.system.mapper.AsyncJobMapper;
import com.diewei.domain.user.entity.DataDeletionRequest;
import com.diewei.domain.user.mapper.DataDeletionRequestMapper;
import com.diewei.worker.job.JobEnvelope;
import com.diewei.worker.job.JobHandler;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 执行记忆删除任务（{@code DELETION}，{@code payload.scopeType} 区分范围）。
 *
 * <p><b>为什么删除要异步</b>：单条删除只要一次 UPDATE，但按消息区间删除可能涉及
 * 几十条记忆 ×（记忆 + 来源 + 向量 + 确认 + 冲突），还要算三个计数。
 * 同步做会让按钮转十几秒，中途失败又没有干净的中间状态——用户看到「删了一半」，
 * 再点一次又不知道会不会重复删。异步 + 任务表能给出明确进度与终态。
 *
 * <p><b>为什么用 {@code DELETION} 而不是新造 {@code MEMORY_DELETE}</b>：
 * {@code ck_async_job_type}（V5:91）只有十个取值，新造类型要新建迁移 V11；
 * 而「删一批数据」与「账号注销删除」在语义上是同一件事，
 * 处理器按 {@code payload.scopeType} 分派即可（{@code FULL_ACCOUNT} 留给第 8 批）。
 *
 * <p><b>幂等</b>：
 * <ul>
 *   <li>{@code claim(id)} 把 {@code PENDING→RUNNING}，返回 0 说明已被别的消费者抢走或已终态，
 *       直接返回——重投两次不会重复扣减计数。</li>
 *   <li>逐条删除本身幂等：已 {@code deleted_at} 的行 {@code softDeleteById} 返回 0，
 *       向量已清则 {@code clearEmbedding} 返回 0。</li>
 * </ul>
 *
 * <p><b>为什么不真的物理删消息</b>：契约明确「原聊天记录不删」（粒度差异见 API_SPEC §13.1）。
 * 删记忆只影响 Agent 的上下文，不该顺手抹掉用户的历史对话。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryDeletionJobHandler implements JobHandler {

    private final AsyncJobMapper jobMapper;
    private final MemoryDeletionTaskMapper taskMapper;
    private final AgentMemoryMapper memoryMapper;
    private final MemorySourceMapper sourceMapper;
    private final DataDeletionRequestMapper deletionRequestMapper;
    private final AccountPurgeService purgeService;

    @Override
    public String jobType() {
        return JobType.DELETION.name();
    }

    @Override
    public void handle(JobEnvelope envelope) throws Exception {
        // 载荷真相源是 async_job.payload；Stream 字段只有
        // jobType/jobId/tenantId（见 RedisJobQueue）。第一版从 Stream 读 payload
        // 永远 null → 每条删除任务都被判「非记忆删除」静默跳过，
        // 结果库里任务永远 PENDING、记忆永远没删（端到端实测抓出来的）。
        Long jobId = envelope.jobId();
        AsyncJob job = jobId == null ? null : jobMapper.findById(jobId);
        if (job != null && job.isTerminal()) {
            log.debug("任务已是终态，跳过 jobId={} status={}", jobId, job.getStatus());
            return;
        }

        JsonNode payload = readPayload(job, envelope);
        String scopeType = text(payload, "scopeType");
        if (scopeType == null) {
            scopeType = envelope.fields().get("scopeType");
        }
        if (!MemoryDeletionTask.SCOPE_SINGLE_MEMORY.equals(scopeType)
                && !MemoryDeletionTask.SCOPE_MESSAGE_RANGE.equals(scopeType)) {
            if (DataDeletionRequest.SCOPE_FULL_ACCOUNT.equals(scopeType)) {
                // 账号注销复用同一个处理器（D-095 的口径：job_type 只有十个取值，
                // 「删一批数据」在语义上是同一件事，按 scopeType 分派）。
                // 不能另注册一个 JobHandler：JobDispatcher 构造期会因重复 jobType 启动失败。
                handleFullAccount(envelope, payload);
                return;
            }
            // 其它未知范围：不抛异常，反复重投只会得到同样一条 warn。
            log.info("非记忆删除任务，跳过：{} scopeType={}", envelope.describe(), scopeType);
            return;
        }

        Long taskId = optionalLong(payload, "taskId");
        if (taskId == null) {
            // JobEnvelope.recordId 是 Stream 消息 id（形如 1796399635795-0），不是任务 id，
            // 不能拿来兜底；任务 id 必须来自载荷。
            throw new IllegalArgumentException(
                    "DELETION(MEMORY) 载荷缺少 taskId：" + envelope.describe());
        }
        MemoryDeletionTask task = taskMapper.findById(taskId);
        if (task == null) {
            log.info("删除任务不存在，跳过 taskId={}", taskId);
            return;
        }
        if (task.isSettled()) {
            log.debug("删除任务已终态，跳过 taskId={} status={}", taskId, task.getStatus());
            return;
        }
        if (taskMapper.claim(taskId) == 0) {
            // 被别的消费者抢到（或已终态）：正常返回，不重试
            log.info("删除任务已被处理，跳过 taskId={}", taskId);
            return;
        }

        try {
            int[] counts = execute(task);
            taskMapper.markSucceeded(taskId, counts[0], counts[1], counts[2]);
            settleJob(taskId, true, null);
            log.info("删除任务完成 taskId={} scope={} memories={} messages={} vectors={}",
                    taskId, scopeType, counts[0], counts[1], counts[2]);
        } catch (RuntimeException e) {
            // 记失败再抛出：让分派器按重试策略走（attempts 到上限进死信）。
            // 不吞——「删除失败但界面显示成功」是最不能接受的失败形态。
            taskMapper.markFailed(taskId, truncate(e.toString()));
            settleJob(taskId, false, truncate(e.toString()));
            log.error("删除任务失败 taskId={}：{}", taskId, e.getMessage(), e);
            throw e;
        }
    }

    /**
     * 真正干活。
     *
     * @return {@code [记忆数, 消息数, 向量数]}
     */
    private int[] execute(MemoryDeletionTask task) {
        return MemoryDeletionTask.SCOPE_SINGLE_MEMORY.equals(task.getScopeType())
                ? deleteSingle(task)
                : deleteRange(task);
    }

    private int[] deleteSingle(MemoryDeletionTask task) {
        Long memoryId = task.getTargetId();
        if (memoryId == null) {
            throw new IllegalArgumentException("SINGLE_MEMORY 任务缺少 targetId：taskId=" + task.getId());
        }
        AgentMemory memory = memoryMapper.findOwned(memoryId, task.getTenantId());
        if (memory == null) {
            // 已经没了：任务成功结束，计数全 0
            return new int[] {0, 0, 0};
        }
        int vectorCount = memoryMapper.clearEmbedding(memoryId, task.getTenantId());
        int memoryCount = memoryMapper.softDeleteById(memoryId, task.getTenantId());
        sourceMapper.softDeleteByMemories(task.getTenantId(), List.of(memoryId));
        return new int[] {memoryCount, 0, vectorCount};
    }

    private int[] deleteRange(MemoryDeletionTask task) {
        Long from = task.getRangeFromSeq();
        Long to = task.getRangeToSeq();
        if (from == null || to == null) {
            throw new IllegalArgumentException("MESSAGE_RANGE 任务缺少区间：taskId=" + task.getId());
        }
        List<AgentMemory> memories = memoryMapper.listByMessageRange(
                task.getTenantId(), task.getAgentId(), from, to);
        if (memories.isEmpty()) {
            // 区间内没有抽取过记忆：仍然要报出「删了几条消息」，
            // 否则用户看到 0/0/0 会以为任务没跑
            long messages = memoryMapper.countMessagesInRange(
                    task.getTenantId(), task.getAgentId(), from, to);
            return new int[] {0, (int) messages, 0};
        }
        int memoryCount = 0;
        int vectorCount = 0;
        List<Long> ids = new ArrayList<>(memories.size());
        for (AgentMemory memory : memories) {
            vectorCount += memoryMapper.clearEmbedding(memory.getId(), task.getTenantId());
            memoryCount += memoryMapper.softDeleteById(memory.getId(), task.getTenantId());
            ids.add(memory.getId());
        }
        sourceMapper.softDeleteByMemories(task.getTenantId(), ids);
        long messages = memoryMapper.countMessagesInRange(
                task.getTenantId(), task.getAgentId(), from, to);
        return new int[] {memoryCount, (int) messages, vectorCount};
    }

    /**
     * 同步 {@code async_job} 的状态。
     *
     * <p>{@code async_job} 与 {@code memory_deletion_task} 是两张表，各自有状态机。
     * 只更新任务表会让 {@code ux_async_job_dedup}（覆盖 PENDING/RUNNING/SUCCEEDED）
     * 一直认为「这个任务还在跑」，用户再次点删除会永远命中「已有进行中任务」。
     */
    private void settleJob(Long taskId, boolean success, String error) {
        Long jobId = findJobId(taskId);
        if (jobId == null) {
            return;
        }
        try {
            if (success) {
                jobMapper.markSucceeded(jobId, "{\"taskId\":" + taskId + "}");
            } else {
                jobMapper.markFailed(jobId, error);
            }
        } catch (RuntimeException e) {
            // 任务表已经是真相（用户读的是它），这里失败只影响去重键的释放
            log.warn("更新 async_job 状态失败 taskId={}：{}", taskId, e.toString());
        }
    }

    /** 按去重键回查 {@code async_job.id}（入队时的键是 {@code memory-deletion:{taskId}}）。 */
    private Long findJobId(Long taskId) {
        AsyncJob job = jobMapper.findActiveByDedup(JobType.DELETION.name(), "memory-deletion:" + taskId);
        return job == null ? null : job.getId();
    }

    /**
     * 账号注销的执行分支（{@code scopeType=FULL_ACCOUNT}）。
     *
     * <p><b>状态机在两张表上</b>：{@code data_deletion_request.status} 是用户读的真相
     * （COOLING→RUNNING→SUCCEEDED/FAILED），{@code async_job.status} 只负责这一条消息的
     * 投递生命周期。两者都要推进，否则 {@code ux_async_job_dedup} 会认为「还在跑」。
     *
     * <p><b>为什么失败不回退 PENDING</b>：删到一半崩溃时库里是「事务回滚后的完整旧状态」
     * （清除是一个事务），所以重试是安全的；但「失败」这个事实必须留痕——
     * 自动回退会让用户以为注销取消了，而实际上下一次扫描会再删一遍。
     *
     * <p><b>为什么找不到申请就直接成功返回</b>：申请可能已被撤销（CANCELLED）或
     * 被人工删掉了。此时任务无事可做，报失败只会无限重投。
     */
    private void handleFullAccount(JobEnvelope envelope, com.fasterxml.jackson.databind.JsonNode payload) {
        Long requestId = optionalLong(payload, "requestId");
        if (requestId == null) {
            throw new IllegalArgumentException(
                    "DELETION(FULL_ACCOUNT) 载荷缺少 requestId：" + envelope.describe());
        }
        DataDeletionRequest request = deletionRequestMapper.findById(requestId);
        if (request == null) {
            log.info("注销申请不存在，跳过 requestId={}", requestId);
            return;
        }
        if (!DataDeletionRequest.STATUS_SCHEDULED.equals(request.getStatus())
                && !DataDeletionRequest.STATUS_RUNNING.equals(request.getStatus())) {
            // CANCELLED / SUCCEEDED / FAILED：不该再执行
            log.info("注销申请状态 {} 不需执行，跳过 requestId={}", request.getStatus(), requestId);
            return;
        }
        if (DataDeletionRequest.STATUS_SCHEDULED.equals(request.getStatus())
                && deletionRequestMapper.claim(requestId) == 0) {
            log.info("注销申请已被抢占，跳过 requestId={}", requestId);
            return;
        }

        try {
            Map<String, Object> counts = purgeService.purge(request, envelope.jobId());
            purgeService.finish(request, counts);
            settleAccountJob(requestId, true, null);
            log.warn("账号注销执行完成 requestId={} tenantId={} userId={}",
                    requestId, request.getTenantId(), request.getUserId());
        } catch (RuntimeException e) {
            purgeService.fail(requestId, truncate(e.toString()));
            settleAccountJob(requestId, false, truncate(e.toString()));
            log.error("账号注销执行失败 requestId={}：{}", requestId, e.getMessage(), e);
            throw e;
        }
    }

    /** 按去重键回查并收敛 {@code async_job}（键是 {@code account-deletion:{requestId}}）。 */
    private void settleAccountJob(Long requestId, boolean success, String error) {
        AsyncJob job = jobMapper.findActiveByDedup(
                JobType.DELETION.name(), "account-deletion:" + requestId);
        if (job == null) {
            return;
        }
        try {
            if (success) {
                jobMapper.markSucceeded(job.getId(), "{\"requestId\":" + requestId + "}");
            } else {
                jobMapper.markFailed(job.getId(), error);
            }
        } catch (RuntimeException e) {
            log.warn("更新 async_job 状态失败 requestId={}：{}", requestId, e.toString());
        }
    }

    /** 先取库里的 payload，缺了再退回 Stream 字段里的 payload 副本（兼容手工 XADD）。 */
    private static JsonNode readPayload(AsyncJob job, JobEnvelope envelope) {
        JsonNode node = job == null ? null : JsonSupport.readTree(job.getPayload());
        if (node == null) {
            node = JsonSupport.readTree(envelope.fields().get("payload"));
        }
        return node == null ? JsonSupport.readTree("{}") : node;
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static Long optionalLong(JsonNode node, String field) {
        String raw = text(node, field);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String truncate(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= 500 ? text : text.substring(0, 500);
    }
}
