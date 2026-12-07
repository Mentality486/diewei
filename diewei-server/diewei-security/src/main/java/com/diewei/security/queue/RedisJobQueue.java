package com.diewei.security.queue;

import com.diewei.common.context.TenantContext;
import com.diewei.common.context.TenantPrincipal;
import com.diewei.common.enums.JobType;
import com.diewei.common.port.JobQueue;
import com.diewei.domain.system.entity.AsyncJob;
import com.diewei.domain.system.mapper.AsyncJobMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;

/**
 * {@link JobQueue} 的 Redis Stream 实现。
 *
 * <p><b>为什么落库与投递是两步、且顺序固定</b>：{@code async_job} 是任务的
 * 真相源（可查询、可重试、可审计），Redis Stream 只是「叫醒」的信号。
 * 先落库再 XADD，一致的情况是「库里有一行、流里有一条」；落库成功但 XADD 失败时，
 * 那一行仍是 PENDING，可由 {@code ix_async_job_pending} 扫回来重投；
 * 反过来先 XADD 再落库失败，消费者拿到的 id 在库里不存在，只能进死信。
 *
 * <p><b>为什么 XADD 失败不抛</b>：调用点都在业务事务内（例如消息结算后入队记忆抽取），
 * 此时业务数据已经是对的，把「叫不醒消费者」升级成「整笔对话失败」是拿主链路去赌旁路。
 * 落库已成功、行在 PENDING、补偿扫得到；但必须 {@code log.error} 并带 jobId——
 * 静默失败会让「记忆一直没抽出来」变成无法排查的玄学。
 *
 * <p><b>为什么载荷里既放 {@code jobId} 又放 {@code jobType}</b>：消费者只需要
 * {@code jobId} 就能回库取全部真相（{@link com.diewei.worker.job.JobEnvelope#jobId()}），
 * {@code jobType} 是 {@code StreamConsumer.toEnvelope} 必需的字段；
 * {@code tenantId} 只是让日志可读。
 */
@Component
public class RedisJobQueue implements JobQueue {

    private static final Logger log = LoggerFactory.getLogger(RedisJobQueue.class);

    /** 默认优先级：与 {@code async_job.priority} 的列默认值一致，5 表示不插队。 */
    private static final int DEFAULT_PRIORITY = 5;

    /** 默认最大尝试次数：与 {@code async_job.max_attempts} 的列默认值一致。 */
    private static final int DEFAULT_MAX_ATTEMPTS = 3;

    private final AsyncJobMapper jobMapper;
    private final StringRedisTemplate redis;

    public RedisJobQueue(AsyncJobMapper jobMapper, StringRedisTemplate redis) {
        this.jobMapper = jobMapper;
        this.redis = redis;
    }

    @Override
    public boolean enqueue(JobType type, String dedupKey, String payloadJson,
                           int priority, int maxAttempts) {
        return enqueue(type, currentTenantIdOrNull(), dedupKey, payloadJson, priority, maxAttempts);
    }

    @Override
    public boolean enqueue(JobType type, Long tenantId, String dedupKey, String payloadJson,
                           int priority, int maxAttempts) {
        String payload = (payloadJson == null || payloadJson.isBlank()) ? "{}" : payloadJson;
        AsyncJob job = new AsyncJob();
        // 定时任务线程没有 TenantContext，调用方可以显式传租户（见 JobQueue 重载的注释）。
        job.setTenantId(tenantId != null ? tenantId : currentTenantIdOrNull());
        job.setJobType(type.name());
        job.setDedupKey(dedupKey);
        job.setPayload(payload);
        job.setStatus(AsyncJob.STATUS_PENDING);
        job.setPriority(priority <= 0 ? DEFAULT_PRIORITY : priority);
        job.setAttempts(0);
        job.setMaxAttempts(maxAttempts <= 0 ? DEFAULT_MAX_ATTEMPTS : maxAttempts);

        int inserted = jobMapper.insertIgnoreDuplicate(job);
        if (inserted == 0) {
            // 撞 ux_async_job_dedup：同键任务已在 PENDING/RUNNING/SUCCEEDED，不重复投递。
            log.debug("任务已存在，跳过入队 type={} dedupKey={}", type.name(), dedupKey);
            return false;
        }

        // 必须在事务提交之后再 XADD，理由见类注释与 D-091。
        afterCommit(() -> publish(type, job.getId(), job.getTenantId()));
        return true;
    }

    /**
     * 在事务提交后执行（无事务时立即执行）。
     *
     * <p><b>为什么不能当场 XADD</b>：调用点几乎都在 {@code @Transactional} 业务方法内，
     * 而 {@code insertIgnoreDuplicate} 插入的 {@code async_job} 行在提交前对其他连接不可见。
     * worker 是独立连接的进程，一旦它在提交前被叫醒，回库查就是「查不到」，
     * 于是拿不到载荷、把任务当成「不认识的任务」跳过并 ACK——消息永久丢失、行永远停在 PENDING
     * （实测 job 26/27：handler 日志与行 {@code created_at} 只差 16~18ms）。
     *
     * <p>用 {@link TransactionSynchronizationManager} 而不是 {@code @TransactionalEventListener}：
     * 后者需要事件发布者、额外的事件类与监听器，而这里只有一个动作要做。
     *
     * <p>回调内仍必须 try/catch：{@code afterCommit} 抛出的异常不会回滚业务事务，
     * 但会打断同一批的其它同步回调，且对调用方毫无意义（业务已经提交成功）。
     */
    private void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    /** 投递「叫醒」信号；失败只记日志，行仍是 PENDING 可由补偿扫回。 */
    private void publish(JobType type, Long jobId, Long tenantId) {
        try {
            Map<String, String> fields = Map.of(
                    "jobType", type.name(),
                    "jobId", String.valueOf(jobId),
                    "tenantId", String.valueOf(tenantId)
            );
            redis.opsForStream().add(type.streamName(), fields);
        } catch (RuntimeException e) {
            // 落库已成功、行仍是 PENDING、补偿扫得到；不抛以免拖垮业务主链路。
            log.error("任务已落库但投递失败，等待补偿重投 type={} jobId={}：{}",
                    type.name(), jobId, e.toString());
        }
    }

    /**
     * 取当前租户，无上下文时返回 {@code null}。
     *
     * <p>刻意不调用 {@code TenantContext.require()}：入队可能发生在事务提交回调、
     * 定时任务等没有 HTTP 请求的场景，此时抛 1002 会让业务逻辑莫名失败。
     * {@code async_job.tenant_id} 可空（V5:75），null 表示「平台内部任务」。
     */
    private Long currentTenantIdOrNull() {
        TenantPrincipal principal = TenantContext.peek();
        return principal == null ? null : principal.tenantId();
    }
}
