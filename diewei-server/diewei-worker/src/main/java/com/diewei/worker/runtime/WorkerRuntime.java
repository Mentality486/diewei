package com.diewei.worker.runtime;

import com.diewei.common.enums.JobType;
import com.diewei.worker.config.WorkerProperties;
import com.diewei.worker.job.JobDispatcher;
import com.diewei.worker.job.JobEnvelope;
import com.diewei.worker.job.StreamConsumer;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * worker 运行时：为每个 {@link JobType} 起一个消费循环。
 *
 * <p><b>为什么每个类型一个循环、而不是一个循环轮询所有 stream</b>：
 * 各类型的并发度不同（{@code JobType.concurrency()}，来自 MODULE_DESIGN §9.1），
 * 一个循环里混跑会让「文档解析卡住」拖死「记忆抽取」。分类型分线程，
 * 慢类型只堵自己的循环。
 *
 * <p><b>为什么用平台线程而不是虚拟线程（这条是被实测推翻的设计）</b>：
 * 最初这里用 {@code Thread.ofVirtual()}，代价是<b>进程会立刻退出</b>——
 * {@code web-application-type: none} 下 Spring Boot 的 {@code main()} 跑完就返回，
 * 此时 JVM 只在「还有非守护线程存活」时才继续运行，而虚拟线程<b>全部是守护线程</b>，
 * 于是 {@code Started DieweiApplication} 与 {@code worker 已停止} 只隔了 36ms
 * （实测 15:09:02.098 → 15:09:02.134）。
 *
 * <p>虚拟线程的收益在「大量阻塞型任务」，而这里只有 21 个常驻循环，
 * 每个生命周期与进程等长——它恰恰是虚拟线程不适用的场景。
 * 用平台线程（非守护）既解决进程存活，也让 {@code block-ms} 的阻塞
 * 落在真实的载体线程上，不再依赖虚拟线程的挂起/恢复机制。
 *
 * <p><b>为什么阻塞读的超时比空闲重连退避短得多</b>：{@code block-ms} 默认 2s，
 * 是「等新消息」的正常等待，不是错误；而连接断开后的退避从 200ms 起指数增长到
 * {@code max-backoff}（默认 30s）。把两者混成一个数字，会导致要么空转打满 CPU，
 * 要么断线后 30s 才发现。
 *
 * <p><b>为什么必须有心跳键</b>：worker 不监听任何端口（{@code web-application-type: none}），
 * Docker 的 {@code HEALTHCHECK} 无法用 HTTP 探活。没有心跳时，容器里
 * 「进程活着但消费循环全死了」和「一切正常」在外部看起来完全一样。
 * 心跳键写 Redis，compose 用 {@code redis-cli EXISTS} 判活。
 *
 * <p><b>为什么门禁在 {@code diewei.runtime.role=worker} 上（这条是被端到端实测抓出来的）</b>：
 * 本类原先只有无条件的 {@code @Component}，而 {@code diewei-boot} 的
 * {@code @SpringBootApplication(scanBasePackages = "com.diewei")} 会扫到 worker 模块，
 * 于是<b>每个 api 实例也起了 21 个消费循环</b>，与真正的 worker 抢同一条 Stream。
 * 症状极具迷惑性：api 与 worker 各自 ack 一半消息，任一方 handler 陈旧就把消息投进死信，
 * 从日志看像是「handler 没注册」，实际是同一队列被两拨进程分食。
 * {@code application-api.yml} 里早写好了 {@code diewei.runtime.role: api}，
 * 但此前<b>从未被任何 Java 代码读取</b>，属于死配置——本注解把它变成真正的开关。
 */
@Component
@ConditionalOnProperty(name = "diewei.runtime.role", havingValue = "worker")
public class WorkerRuntime {

    private static final Logger log = LoggerFactory.getLogger(WorkerRuntime.class);

    /** 心跳键名。compose 的 healthcheck 读它。 */
    static final String HEARTBEAT_KEY = "diewei:worker:heartbeat";

    /** 心跳 TTL：必须明显大于心跳间隔，否则正常运行时键也会过期。 */
    private static final Duration HEARTBEAT_TTL = Duration.ofSeconds(90);

    /** 心跳间隔。 */
    private static final Duration HEARTBEAT_INTERVAL = Duration.ofSeconds(30);

    /**
     * PEL 回收的扫描间隔。
     *
     * <p>取 30s 而不是「每轮都扫」：{@code claimStale} 是两次 Redis 往返
     * （XPENDING + XCLAIM），而 21 个消费循环都在跑，每轮都扫等于给 Redis
     * 加 21 × 每秒数次的额外命令，只为盯一件「本来就是异常」的事。
     */
    private static final long CLAIM_INTERVAL_MS = 30_000L;

    /**
     * 判定「该回收」的最小空闲时长。
     *
     * <p>必须明显大于单条任务的正常处理时间，否则会把「正在跑」的消息
     * 从自己手里抢回来重跑。worker 的 handler 里最长的是抽取（一次上游调用，
     * 本机 40ms、公网可能 30s 级），2 分钟是给公网留的余量。
     */
    private static final Duration CLAIM_MIN_IDLE = Duration.ofMinutes(2);

    /**
     * 本地心跳文件。容器 healthcheck 读它。
     *
     * <p><b>为什么还要一个本地文件、不能只写 Redis</b>：运行时镜像里<b>没有 redis-cli</b>
     * （只有 curl，实测 {@code command -v redis-cli} 为空），Docker 的 {@code HEALTHCHECK}
     * 无法用 {@code redis-cli EXISTS} 判活。而 worker 不监听端口又不能用 HTTP 探活，
     * 所以唯一不引入新依赖的办法是「进程自己盖章、外部看章的时间戳」。
     *
     * <p>这个文件只证明「心跳线程还在跑」，与 Redis 心跳是一对冗余信号：
     * Redis 键给运维看（多个 worker 实例都能被读到），文件给容器编排看。
     */
    private static final java.nio.file.Path HEARTBEAT_FILE =
            java.nio.file.Path.of("/tmp/diewei-worker.alive");

    private final WorkerProperties properties;
    private final StreamConsumer consumer;
    private final JobDispatcher dispatcher;
    private final org.springframework.data.redis.core.StringRedisTemplate redis;
    private final com.diewei.domain.system.mapper.AsyncJobMapper jobMapper;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final java.util.List<Thread> loops = new java.util.concurrent.CopyOnWriteArrayList<>();

    public WorkerRuntime(WorkerProperties properties, StreamConsumer consumer,
                         JobDispatcher dispatcher,
                         org.springframework.data.redis.core.StringRedisTemplate redis,
                         com.diewei.domain.system.mapper.AsyncJobMapper jobMapper) {
        this.properties = properties;
        this.consumer = consumer;
        this.dispatcher = dispatcher;
        this.redis = redis;
        this.jobMapper = jobMapper;
    }

    @PostConstruct
    void start() {
        running.set(true);
        // 先把心跳章盖上：compose 的 start_period 之内容器也应尽快变 healthy，
        // 不能等第一个 30s 周期。
        touchHeartbeatFile();
        log.info("worker 启动：consumer={} group={} 类型数={}",
                properties.getConsumerName(), properties.getConsumerGroup(),
                JobType.values().length);

        Thread heartbeat = Thread.ofPlatform()
                .name("worker-heartbeat")
                .daemon(false)
                .start(this::heartbeatLoop);
        loops.add(heartbeat);

        for (JobType type : JobType.values()) {
            for (int i = 0; i < type.concurrency(); i++) {
                String name = "worker-" + type.name() + "-" + i;
                Thread loop = Thread.ofPlatform()
                        .name(name)
                        .daemon(false)
                        .start(() -> consumeLoop(type));
                loops.add(loop);
            }
        }
        log.info("worker 消费循环已全部启动，共 {} 个（含心跳）", loops.size());
    }

    @PreDestroy
    void stop() {
        log.info("worker 收到关闭信号，等待消费循环退出…");
        running.set(false);
        for (Thread loop : loops) {
            loop.interrupt();
        }
        for (Thread loop : loops) {
            try {
                loop.join(Duration.ofSeconds(5));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        try {
            redis.delete(HEARTBEAT_KEY);
        } catch (Exception e) {
            log.debug("清理心跳键失败", e);
        }
        try {
            java.nio.file.Files.deleteIfExists(HEARTBEAT_FILE);
        } catch (Exception e) {
            log.debug("清理心跳文件失败", e);
        }
        log.info("worker 已停止");
    }

    // ==================== 心跳 ====================

    private void heartbeatLoop() {
        while (running.get()) {
            try {
                redis.opsForValue().set(HEARTBEAT_KEY,
                        properties.getConsumerName() + "@" + System.currentTimeMillis(),
                        HEARTBEAT_TTL);
            } catch (Exception e) {
                // 心跳失败不致命：游标可能只是短暂断连，循环自己会重连。
                // 但必须 warn——持续失败意味着 healthcheck 会把容器判死。
                log.warn("心跳写入失败", e);
            }
            touchHeartbeatFile();
            if (!sleep(HEARTBEAT_INTERVAL)) {
                return;
            }
        }
    }

    /**
     * 更新本地心跳文件的时间戳。
     *
     * <p>刻意用「覆盖写当前时间」而不是「touch」：容器里 touch 的 mtime 精度与
     * 文件系统相关，而写入内容后 healthcheck 可以直接按字节读时间戳做算术，
     * 不必依赖外部工具的 mmin 语义（busybox find 与 GNU find 对它并不一致）。
     */
    private void touchHeartbeatFile() {
        try {
            java.nio.file.Files.writeString(HEARTBEAT_FILE,
                    Long.toString(System.currentTimeMillis()));
        } catch (Exception e) {
            log.warn("心跳文件写入失败：{}", HEARTBEAT_FILE, e);
        }
    }

    // ==================== 消费循环 ====================

    private void consumeLoop(JobType type) {
        String streamKey = type.streamName();
        String threadName = Thread.currentThread().getName();
        long backoffMs = 200;
        boolean groupReady = false;
        long nextClaimAt = 0L;

        while (running.get()) {
            try {
                if (!groupReady) {
                    consumer.ensureGroup(streamKey);
                    groupReady = true;
                    backoffMs = 200;
                }

                // 先回收 PEL 里的孤儿消息，再读新消息。
                //
                // 为什么必须做（此前这段代码根本不存在，「失败留在 PEL 等重投」是句假话）：
                // handleOne 的失败路径不 ack，消息就留在 PEL 里；但 read() 用
                // ReadOffset.lastConsumed() 只读「未投递过的新消息」，
                // 永远不会把 PEL 里的旧条目再拿出来。没有 claimStale 时，
                // 一次失败 = 这条消息永久卡死（行停在 PENDING，日志里再没有任何痕迹）。
                if (System.currentTimeMillis() >= nextClaimAt) {
                    nextClaimAt = System.currentTimeMillis() + CLAIM_INTERVAL_MS;
                    List<MapRecord<String, Object, Object>> stale =
                            consumer.claimStale(streamKey, CLAIM_MIN_IDLE);
                    for (MapRecord<String, Object, Object> record : stale) {
                        if (!running.get()) {
                            return;
                        }
                        log.info("[{}] 回收 PEL 孤儿消息 id={}", threadName, record.getId());
                        handleOne(streamKey, record);
                    }
                }

                List<MapRecord<String, Object, Object>> records = consumer.read(streamKey);
                if (records.isEmpty()) {
                    continue;
                }

                for (MapRecord<String, Object, Object> record : records) {
                    if (!running.get()) {
                        // 正在关闭：不 ack，把消息留在 PEL 里由别的实例 claim 走
                        return;
                    }
                    handleOne(streamKey, record);
                }
                backoffMs = 200;
            } catch (Exception e) {
                if (!running.get()) {
                    return;
                }
                // 连不上 Redis / 建组失败：退避后重试。不在这里退出循环，
                // 否则一次网络抖动会让这个消费能力永久消失（进程还在、容器还「健康」）。
                //
                // 日志必须带异常对象而不是 e.toString()：Redis 的真实错误
                // （NOGROUP / WRONGTYPE / 命令超时）全在 cause 链里，
                // 只打 toString() 会丢掉「Error in execution」背后的那一句人话。
                log.warn("[{}] 消费循环异常，{}ms 后重试", threadName, backoffMs, e);
                if (!sleep(Duration.ofMillis(backoffMs))) {
                    return;
                }
                backoffMs = Math.min(backoffMs * 2, properties.getMaxBackoff().toMillis());
                // 重连后必须重新建组：Redis 重启会丢掉组定义
                groupReady = false;
            }
        }
    }

    private void handleOne(String streamKey, MapRecord<String, Object, Object> record) {
        JobEnvelope envelope = StreamConsumer.toEnvelope(streamKey, record);
        try {
            openJob(envelope);
            dispatcher.dispatch(envelope);
            closeJobAsSucceeded(envelope);
            consumer.ack(streamKey, envelope.recordId());
            log.debug("任务成功 {}", envelope.describe());
        } catch (JobDispatcher.UnsupportedJobTypeException e) {
            // 不认识的类型：重试没有意义，直接进死信并 ack，避免它永远堵在 PEL 里
            log.error("未注册的任务类型，投死信：{}", envelope.describe());
            consumer.deadLetter(envelope, e);
            consumer.ack(streamKey, envelope.recordId());
            // 对应的 async_job 也要收尾，否则它会永远 PENDING，
            // 既让去重索引永久占位，也让用户看到「任务一直在排队」。
            closeJobAsDeadLetter(envelope, e);
        } catch (Exception e) {
            onFailure(streamKey, envelope, e);
        }
    }

    /**
     * 处理失败：决定「重投一次」还是「判死」。
     *
     * <p><b>为什么重投是「ack + 重新 XADD」而不是「不 ack 留在 PEL」</b>：
     * 不 ack 看起来更省事，但重投要等到 {@code claimStale}（{@link #CLAIM_MIN_IDLE}
     * 默认 2 分钟）才有下一次机会，而大多数失败是上游抖一下。用航脏的
     * 「ack 掉再发一条」换来秒级重试，代价是这条消息换了新 id——但 {@code async_job.id}
     * 不变（载荷里的 jobId 也没变），状态的唯一真相仍是那一行，
     * 所以换 id 对业务无影响。
     *
     * <p><b>为什么死信只在次数用尽时才写</b>：DLQ 的语义是「需要人工介入」。
     * 第一版每次失败都写死信，把「还会自动重试的失败」也堆进去，
     * 排障时看到 DLQ 有内容就以为出大事了——真正该处理的死信反而被淹没
     * （冒烟脚本 {@code 抽取失败没有进死信} 这条断言也因此误报）。
     */
    private void onFailure(String streamKey, JobEnvelope envelope, Exception cause) {
        log.error("任务处理失败：{}", envelope.describe(), cause);
        boolean retryable = retryOrFailJob(envelope, cause);
        // 无论重投还是判死，这条消息都必须 ack：不 ack 会让它留在 PEL 里，
        // 与下面那条新消息一起被消费两遍。
        consumer.ack(streamKey, envelope.recordId());
        if (!retryable) {
            consumer.deadLetter(envelope, cause);
            return;
        }
        republish(streamKey, envelope);
    }

    /**
     * 按原字段重新投递一条消息。
     *
     * <p>失败只记 error：行仍是 PENDING（{@code markRetry} 刚写的），
     * 由补偿扫描兜底；这里再抛只会让外层把它当成「这条消息处理失败」，
     * 而消息已经被 ack 掉了，抛了也没有接收方。
     */
    private void republish(String streamKey, JobEnvelope envelope) {
        try {
            consumer.publish(streamKey, envelope.fields());
        } catch (RuntimeException e) {
            log.error("重投失败，任务留在 PENDING 等补偿 type={} jobId={}：{}",
                    envelope.jobType(), envelope.jobId(), e.toString());
        }
    }


    /**
     * 把任务状态推到终态（成功）。<b>状态机由运行时统一维护，不由 handler 各自维护。</b>
     *
     * <p>为什么必须由运行时做（端到端实测抓出来的）：{@code MemoryExtractJobHandler}
     * 与 {@code MemoryEmbeddingJobHandler} 只调了业务服务、根本没碰 {@code async_job}，
     * 于是任务永远 {@code PENDING}、{@code attempts} 恒为 0，
     * 前端轮询永远看到「排队中」。而 handler 各自维护又必然出现「有的 handler 记得、有的忘」，
     * 所以放在这一处：<b>handler 只负责业务，收尾是运行时的事</b>。
     */
    private void closeJobAsSucceeded(JobEnvelope envelope) {
        Long jobId = envelope.jobId();
        if (jobId == null) {
            return;
        }
        try {
            jobMapper.markSucceededFromAny(jobId, null);
        } catch (RuntimeException e) {
            // 收尾失败不能反过来把成功的业务判成失败：业务副作用已落库，
            // 状态没写进去只是让补偿扫描再跑一次（业务侧幂等）。
            log.warn("任务成功但状态收尾失败 jobId={}：{}", jobId, e.toString());
        }
    }

    private void closeJobAsDeadLetter(JobEnvelope envelope, Throwable error) {
        Long jobId = envelope.jobId();
        if (jobId == null) {
            return;
        }
        try {
            jobMapper.markDeadLetter(jobId, truncate(error));
        } catch (RuntimeException e) {
            log.warn("写死信状态失败 jobId={}：{}", jobId, e.toString());
        }
    }

    /**
     * 失败后决定「还能重试」还是「该判死」。
     *
     * <p>关键点：{@code markRetry} 把行退回 PENDING 且 attempts 未用尽，
     * 这样重投时还能被 {@code markRunning} 抢到；若直接写 FAILED，
     * 重投的抢占返回 0，任务就永远卡住（重投形同虚设）。
     *
     * @return {@code true} 表示还能重试（行已退回 PENDING，调用方应重投）；
     *         {@code false} 表示已判死或无法判定，调用方应写死信
     */
    private boolean retryOrFailJob(JobEnvelope envelope, Exception cause) {
        Long jobId = envelope.jobId();
        if (jobId == null) {
            // 没有 jobId 就没有行可维护，重投也无从追踪 → 直接进死信
            return false;
        }
        try {
            int retry = jobMapper.markRetry(jobId, truncate(cause));
            if (retry > 0) {
                return true;
            }
            jobMapper.markFailed(jobId, truncate(cause));
            log.warn("任务重试次数用尽，标记 FAILED jobId={}", jobId);
            return false;
        } catch (RuntimeException e) {
            log.warn("写任务失败状态失败 jobId={}：{}", jobId, e.toString());
            // 状态写不进去时不再重投：否则同一条消息会被无限重发，
            // 而每次都在这里失败。宁可进死信让人看见。
            return false;
        }
    }

    /** 在 handler 执行前把任务标 RUNNING（让 attempts 正常累计、前端能显示进度）。 */
    private void openJob(JobEnvelope envelope) {
        Long jobId = envelope.jobId();
        if (jobId == null) {
            return;
        }
        try {
            jobMapper.markRunning(jobId);
        } catch (RuntimeException e) {
            log.warn("标记任务执行中失败 jobId={}：{}", jobId, e.toString());
        }
    }

    private static String truncate(Throwable error) {
        String text = error == null ? null : error.toString();
        if (text == null) {
            return null;
        }
        return text.length() <= 500 ? text : text.substring(0, 500);
    }

    private boolean sleep(Duration duration) {
        try {
            Thread.sleep(duration);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** 是否仍在运行（测试与健康检查用）。 */
    public boolean isRunning() {
        return running.get();
    }
}
