package com.diewei.application.billing;

import com.diewei.common.enums.JobType;
import com.diewei.domain.user.entity.DataDeletionRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 注销到期的每日扫描：把冷静期已满的申请投递成 {@code JobType.DELETION} 任务。
 *
 * <p><b>为什么扫描与执行分开</b>：删除一个账号要跑四十多张表、几分钟，不能在任何
 * HTTP 请求的线程里做；而「谁该被删」这件事又必须有一个确定的真相源。
 * 扫描器只负责把 {@code data_deletion_request} 里到期的行翻成任务，
 * 执行器（{@code MemoryDeletionJobHandler} 的 {@code FULL_ACCOUNT} 分支）
 * 只负责按 {@code taskId} 把活干完。这样任务重投、进程重启、执行到一半崩掉，
 * 都可以靠 {@code async_job} 的重试与 {@code step_status} 断点续跑兜住。
 *
 * <p><b>为什么用 {@code markScheduled} 而不是直接置 RUNNING</b>：见
 * {@code DataDeletionRequestMapper#markScheduled} 的注释——排期与执行之间隔着一次
 * 「写 async_job + XADD」，如果直接置 RUNNING 而投递失败，任务会永远停在 RUNNING
 * 且没人重试；置 SCHEDULED 之后即使投递失败，下一轮扫描还能再捞到它。
 *
 * <p><b>去重键用 {@code account-deletion:{requestId}}</b>：同一个申请被反复扫描时
 * {@code async_job} 的唯一索引会挡住重复插入（{@code JobQueue.enqueue} 返回 false），
 * 所以扫描频率高一点是安全的。注意 D-109 的教训：去重键必须能让「重跑」通过，
 * 这里靠的是「一个申请只该被执行一次」，不需要代号——撤销后不会再被扫到。
 *
 * <p><b>为什么每 10 分钟扫一次而不是每天</b>：契约说「每日 DeletionSweepJob」，
 * 但那是产品承诺的<b>最迟</b>延迟。用户的 {@code execute_at} 精确到秒，
 * 每 10 分钟扫一次让「7 天整」到「7 天零 10 分」之间的误差可接受，
 * 而漏扫一天会让用户以为注销没生效。扫描本身的成本是一次走
 * {@code ix_deletion_due} 部分索引的查询，几毫秒。
 */
@Component
public class AccountDeletionSweeper {

    private static final Logger log = LoggerFactory.getLogger(AccountDeletionSweeper.class);

    /** 去重键前缀；与执行器回查 {@code async_job} 时用同一份拼法。 */
    static final String DEDUP_PREFIX = "account-deletion:";

    private final AccountDeletionService deletionService;
    private final com.diewei.common.port.JobQueue jobQueue;

    public AccountDeletionSweeper(AccountDeletionService deletionService,
                                  com.diewei.common.port.JobQueue jobQueue) {
        this.deletionService = deletionService;
        this.jobQueue = jobQueue;
    }

    @Scheduled(initialDelay = 120_000L, fixedDelay = 600_000L)
    public void sweep() {
        List<DataDeletionRequest> due;
        try {
            due = deletionService.listDue(AccountDeletionService.SWEEP_BATCH);
        } catch (RuntimeException e) {
            // 扫描失败不能影响进程：下一次再来。
            log.error("注销到期扫描失败：{}", e.toString());
            return;
        }
        if (due.isEmpty()) {
            return;
        }
        for (DataDeletionRequest request : due) {
            try {
                dispatch(request);
            } catch (RuntimeException e) {
                // 单条失败不影响其它条；申请仍是 SCHEDULED，下一轮会再投。
                log.error("投递注销任务失败 requestId={}：{}", request.getId(), e.toString());
            }
        }
    }

    private void dispatch(DataDeletionRequest request) {
        if (!deletionService.markScheduled(request.getId())) {
            return;
        }
        String payload = "{\"requestId\":" + request.getId()
                + ",\"scopeType\":\"" + DataDeletionRequest.SCOPE_FULL_ACCOUNT + "\""
                + ",\"tenantId\":" + request.getTenantId()
                + ",\"userId\":" + request.getUserId() + "}";
        boolean queued = jobQueue.enqueue(JobType.DELETION, request.getTenantId(),
                DEDUP_PREFIX + request.getId(), payload, 3, 3);
        log.info("注销任务已投递 requestId={} tenantId={} userId={} queued={}",
                request.getId(), request.getTenantId(), request.getUserId(), queued);
    }
}
