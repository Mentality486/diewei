package com.diewei.application.chat;

import com.diewei.application.billing.QuotaService;
import com.diewei.common.enums.MessageStatus;
import com.diewei.domain.conversation.entity.Message;
import com.diewei.domain.conversation.mapper.MessageMapper;
import com.diewei.common.api.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * 回收「发起后无人接管」的助手消息。
 *
 * <p><b>为什么必须有它</b>：{@code POST /conversations/{id}/messages} 在
 * {@code stream=true} 时先预扣额度、再落一条 {@code PENDING} 的助手消息，真正的
 * 生成发生在客户端拿着票据另开一条 SSE 连接之后。只要客户端不连（页面关早了、
 * 断网、脚本只取票据不消费），这条消息永远停在 {@code PENDING}，
 * 而预扣的那笔额度永远不退——{@code available_amount} 被一点点吃光，
 * 用户看到的是「额度充足但发不出消息」。
 *
 * <p><b>为什么不放在 worker 模块</b>：worker 目前没有调度器
 * （全仓 {@code @Scheduled} 为空），而这块补偿必须在 API 侧就生效，
 * 否则一次异常请求要等到整个 worker 体系建好才不再漏额度。
 *
 * <p><b>多实例安全性</b>：抢占靠 {@code transitionStatus(PENDING → FAILED)} 的
 * 受影响行数——{@code WHERE status = 'PENDING'} 保证只有一个实例能改成功，
 * 没抢到的直接跳过，不会重复释放额度。
 */
@Component
public class StaleTurnReaper {

    private static final Logger log = LoggerFactory.getLogger(StaleTurnReaper.class);

    /** 单轮最多处理多少条，避免某次积压把调度线程占住。 */
    private static final int BATCH = 50;

    private final MessageMapper messageMapper;
    private final QuotaService quotaService;
    private final Clock clock;

    /**
     * 超过多久没被接管就算死。
     *
     * <p>默认 5 分钟与票据 TTL（{@code MessageService.TICKET_TTL}）一致：
     * 票据过期之后这条消息再也不可能被合法接管。取更大的值只会让额度被多占一会儿。
     */
    private final long staleMinutes;

    /**
     * STREAMING 卡死的判定阈值（分钟）。
     *
     * <p>必须大于 {@code ChatStreamService.MAX_CONNECTION_DURATION}（10 分钟），
     * 否则一条正常的长回答会在跑到一半时被这里判死。取 15 分钟：
     * 10 分钟连接上限 + 5 分钟余量（缓冲刷盘、事务提交）。
     */
    private final long staleStreamingMinutes;

    public StaleTurnReaper(MessageMapper messageMapper,
                           QuotaService quotaService,
                           Clock clock,
                           @Value("${diewei.chat.stale-pending-minutes:5}") long staleMinutes,
                           @Value("${diewei.chat.stale-streaming-minutes:15}") long staleStreamingMinutes) {
        this.messageMapper = messageMapper;
        this.quotaService = quotaService;
        this.clock = clock;
        this.staleMinutes = staleMinutes;
        this.staleStreamingMinutes = staleStreamingMinutes;
    }

    /** 每 60 秒扫一次；首次延迟 30 秒，避开启动期的连接池预热。 */
    @Scheduled(initialDelay = 30_000L, fixedDelay = 60_000L)
    public void reap() {
        Instant now = clock.instant();
        // ① 从未被接管的 PENDING：票据过期之后不可能再被合法接管
        reapBatch(messageMapper.listStalePending(now.minus(Duration.ofMinutes(staleMinutes)), BATCH),
                MessageStatus.PENDING.name(), staleMinutes);
        // ② 卡死的 STREAMING：进程被杀 / 线程被打断后不会再有流来收尾。
        //    阈值必须大于「连接上限 10 分钟 + 续传余量」，否则会误杀正在生成的长回答。
        reapBatch(messageMapper.listStaleStreaming(now.minus(Duration.ofMinutes(staleStreamingMinutes)), BATCH),
                MessageStatus.STREAMING.name(), staleStreamingMinutes);
    }

    private void reapBatch(List<Message> stale, String fromStatus, long thresholdMinutes) {
        if (stale.isEmpty()) {
            return;
        }
        int reaped = 0;
        for (Message message : stale) {
            if (reapOne(message, fromStatus)) {
                reaped++;
            }
        }
        log.info("回收卡在 {} 的助手消息 {} 条（阈值 {} 分钟）", fromStatus, reaped, thresholdMinutes);
    }

    private boolean reapOne(Message message, String fromStatus) {
        Instant now = clock.instant();
        Long tenantId = message.getTenantId();

        // 抢锁：只有把状态改成 FAILED 成功的那一方才继续释放额度
        int moved = messageMapper.transitionStatus(message.getId(), tenantId,
                fromStatus, MessageStatus.FAILED.name(), now);
        if (moved == 0) {
            return false;
        }
        // 记录原因：票据过期没被消费，这是最诚实的描述（不是上游超时）
        messageMapper.finish(message.getId(), tenantId, null, null, null, null, null,
                ErrorCode.STREAM_TICKET_EXPIRED.code(), null, now);

        String assistantKey = message.getIdempotencyKey();
        if (assistantKey != null && assistantKey.endsWith(":assistant")) {
            String userKey = "chat:"
                    + assistantKey.substring(0, assistantKey.length() - ":assistant".length());
            try {
                Long ownerUserId = messageMapper.ownerUserId(tenantId, message.getConversationId());
                long reserved = quotaService.reservedAmountOf(tenantId, userKey);
                if (ownerUserId != null && reserved > 0) {
                    quotaService.release(tenantId, ownerUserId, reserved, userKey,
                            "MESSAGE", message.getId());
                }
            } catch (RuntimeException e) {
                // 释放失败只告警：下一轮扫描不会再处理这条（已 FAILED），
                // 但账目可以从 quota_transaction 手工对账，不该让调度线程崩掉
                log.warn("回收时释放额度失败 messageId={}：{}", message.getId(), e.getMessage());
            }
        }
        return true;
    }
}
