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
 */
@Component
public class WorkerRuntime {

    private static final Logger log = LoggerFactory.getLogger(WorkerRuntime.class);

    /** 心跳键名。compose 的 healthcheck 读它。 */
    static final String HEARTBEAT_KEY = "diewei:worker:heartbeat";

    /** 心跳 TTL：必须明显大于心跳间隔，否则正常运行时键也会过期。 */
    private static final Duration HEARTBEAT_TTL = Duration.ofSeconds(90);

    /** 心跳间隔。 */
    private static final Duration HEARTBEAT_INTERVAL = Duration.ofSeconds(30);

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

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final java.util.List<Thread> loops = new java.util.concurrent.CopyOnWriteArrayList<>();

    public WorkerRuntime(WorkerProperties properties, StreamConsumer consumer,
                         JobDispatcher dispatcher,
                         org.springframework.data.redis.core.StringRedisTemplate redis) {
        this.properties = properties;
        this.consumer = consumer;
        this.dispatcher = dispatcher;
        this.redis = redis;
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

        while (running.get()) {
            try {
                if (!groupReady) {
                    consumer.ensureGroup(streamKey);
                    groupReady = true;
                    backoffMs = 200;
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
            dispatcher.dispatch(envelope);
            consumer.ack(streamKey, envelope.recordId());
            log.debug("任务成功 {}", envelope.describe());
        } catch (JobDispatcher.UnsupportedJobTypeException e) {
            // 不认识的类型：重试没有意义，直接进死信并 ack，避免它永远堵在 PEL 里
            log.error("未注册的任务类型，投死信：{}", envelope.describe());
            consumer.deadLetter(envelope, e);
            consumer.ack(streamKey, envelope.recordId());
        } catch (Exception e) {
            // 处理失败：不 ack，留在 PEL 里等 XAUTOCLAIM 重投（与「消费组重投」语义一致）。
            // 同时写一条死信便于排障，但消息本身不丢。
            log.error("任务处理失败，保留在 PEL 等待重投：{}", envelope.describe(), e);
            consumer.deadLetter(envelope, e);
        }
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
