package com.diewei.worker.job;

import com.diewei.worker.config.WorkerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Redis Stream 消费端：建组、读、确认、投死信。
 *
 * <p><b>为什么消费组名与 consumer 名都从配置来</b>：多实例部署时每实例一个
 * consumer 名（同一组内负载均衡），而组名必须全实例一致——写死组名会让
 * 「灰度时新旧版本分开消费」做不到，写死 consumer 名会让多实例变成
 * 「同一个 consumer 抢自己的 PEL」。
 *
 * <p><b>为什么 {@code createGroup} 要吞 {@code BUSYGROUP}</b>：组已存在时
 * Redis 返回 {@code BUSYGROUP Consumer Group name already exists}，这不是错误。
 * 它是每次启动都会正常发生的路径——第一个实例建组，后来的都撞这个。
 * 若不吞，第二个实例就起不来。
 *
 * <p><b>为什么用 {@code ReadOffset.lastConsumed()} 而不是 {@code ">"}</b>：
 * Spring Data 里 {@code ">"} 在 {@link StreamReadOptions} 里是
 * {@link ReadOffset#lastConsumed()} 的语义（只读新消息），本类正是要这个。
 * 已投递未确认的消息由 {@code claimStale} 单独捞回，两件事分开更好排障。
 */
@Component
@ConditionalOnProperty(name = "diewei.runtime.role", havingValue = "worker")
public class StreamConsumer {

    private static final Logger log = LoggerFactory.getLogger(StreamConsumer.class);

    /** Redis 在组已存在时返回的错误前缀。 */
    private static final String BUSYGROUP = "BUSYGROUP";

    private final StringRedisTemplate redis;
    private final WorkerProperties properties;
    private final JobDispatcher dispatcher;

    public StreamConsumer(StringRedisTemplate redis, WorkerProperties properties,
                          JobDispatcher dispatcher) {
        this.redis = redis;
        this.properties = properties;
        this.dispatcher = dispatcher;
    }

    /** 建组（幂等）。 */
    public void ensureGroup(String streamKey) {
        try {
            redis.opsForStream().createGroup(streamKey, ReadOffset.from("0"),
                    properties.getConsumerGroup());
            log.info("已创建消费者组 group={} stream={}", properties.getConsumerGroup(), streamKey);
        } catch (Exception e) {
            if (isBusyGroup(e)) {
                log.debug("消费者组已存在 group={} stream={}", properties.getConsumerGroup(), streamKey);
                return;
            }
            // 别的异常不吞：连不上 Redis 时这里抛出去，由外层退避重连
            throw e;
        }
    }

    /**
     * 判断异常链里是否有 {@code BUSYGROUP}。
     *
     * <p><b>为什么不能只看 {@code e.getMessage()}</b>：Spring Data 把 Redis 的错误
     * 包成 {@code RedisSystemException("Error in execution")}，真正的原因
     * （{@code io.lettuce.core.RedisBusyException: BUSYGROUP Consumer Group name already exists}）
     * 在 {@code getCause()} 里。只看外层消息会让「组已存在」这种正常路径被当成故障，
     * 表现出来就是每次重启后每个消费循环都要退避重试好几轮才恢复——
     * 实测 21 个循环全部刷 WARN，看起来像 Redis 崩了，实际只是组已存在。
     */
    private static boolean isBusyGroup(Throwable error) {
        Throwable current = error;
        int hops = 0;
        while (current != null && hops++ < 10) {
            String message = current.getMessage();
            if (message != null && message.contains(BUSYGROUP)) {
                return true;
            }
            if (current.getClass().getSimpleName().contains("RedisBusyException")) {
                return true;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return false;
    }

    /**
     * 读一批新消息。
     *
     * @return 消息列表；空表示这一轮没有新消息
     */
    public List<MapRecord<String, Object, Object>> read(String streamKey) {
        StreamReadOptions options = StreamReadOptions.empty()
                .count(properties.getBatchSize())
                .block(properties.getBlockMs());
        List<MapRecord<String, Object, Object>> records = redis.opsForStream()
                .read(Consumer.from(properties.getConsumerGroup(), properties.getConsumerName()),
                        options,
                        StreamOffset.create(streamKey, ReadOffset.lastConsumed()));
        return records == null ? Collections.emptyList() : records;
    }

    /** 确认一条消息（从 PEL 移除）。 */
    public void ack(String streamKey, String recordId) {
        redis.opsForStream().acknowledge(streamKey, properties.getConsumerGroup(), recordId);
    }

    /**
     * 把一条消息按原字段重新写回同一个流（失败重投用）。
     *
     * <p>刻意不复用 {@link #deadLetter}：死信是另一个 key、并会附加
     * {@code failedReason} 等字段，混用会让 DLQ 里出现「其实还会重试」的消息。
     *
     * @throws RuntimeException 写失败时原样抛出，由调用方决定记日志还是兜底
     */
    public void publish(String streamKey, Map<String, String> fields) {
        redis.opsForStream().add(streamKey, fields);
    }

    /** 投死信：保留原始字段并附上失败原因。 */
    public void deadLetter(JobEnvelope envelope, Throwable error) {
        Map<String, String> fields = new java.util.LinkedHashMap<>(envelope.fields());
        fields.put("failedJobType", envelope.jobType());
        fields.put("failedRecordId", envelope.recordId());
        fields.put("failedReason", describe(error));
        try {
            redis.opsForStream().add(properties.getDeadLetterKey(), fields);
        } catch (Exception e) {
            // 死信投递失败不能再抛（否则外层会以为「处理失败可重试」，而实际
            // 原消息也已经被 ack 掉了，会形成无限循环）。只记 error 级日志。
            log.error("死信投递失败 stream={} jobType={} recordId={}",
                    properties.getDeadLetterKey(), envelope.jobType(), envelope.recordId(), e);
        }
    }

    /**
     * 捞回「已投递但长时间未确认」的消息（消费者崩溃留下的 PEL 条目）。
     *
     * <p><b>为什么分两步（{@code pending} 查 + {@code claim} 领）</b>：Spring Data
     * 的 {@code claim(key, group, consumer, minIdle, RecordId...)} 只接受<b>具体 id 列表</b>，
     * 没有 {@code XAUTOCLAIM key group consumer min-idle 0-0} 那种「从 0-0 扫起来」的重载
     * （{@code ReadOffset} 不是 {@code RecordId}，编译不过）。所以先用 PEL 查询拿到
     * 空闲超标的 id，再按 id 领取。两步之间可能有别的实例抢先领走，
     * 那时 {@code claim} 返回空——这正是期望行为（同一个任务不该被两个实例跑）。
     *
     * @param minIdle 最小空闲时长
     * @return 被重新领取的记录
     */
    public List<MapRecord<String, Object, Object>> claimStale(String streamKey, Duration minIdle) {
        try {
            // pending(key, group, Range, count)：没有「按 minIdle 过滤」的重载，
            // 只能取全量 PEL 再自己按 elapsed 筛。批大小取 batchSize 的两倍，
            // 免得队首几条刚开始跑的记录占满窗口、把真正该回收的挤出去。
            //
            // 刻意用「按组查」而不是「按消费者名查」：consumerName 默认带 HOSTNAME
            // （容器 id 前缀），重启一次就换名字，按名字查等于只认自己这一世的孤儿，
            // 上一个容器崩掉时留下的消息永远没人回收。按组查 + claim 改名才是完整闭环。
            PendingMessages pending = redis.opsForStream().pending(streamKey,
                    properties.getConsumerGroup(),
                    org.springframework.data.domain.Range.unbounded(),
                    Math.max(1L, properties.getBatchSize() * 2L));
            if (pending == null || pending.isEmpty()) {
                return Collections.emptyList();
            }
            List<RecordId> ids = new java.util.ArrayList<>(pending.size());
            for (PendingMessage message : pending) {
                if (message.getElapsedTimeSinceLastDelivery().compareTo(minIdle) >= 0) {
                    ids.add(message.getId());
                }
            }
            if (ids.isEmpty()) {
                return Collections.emptyList();
            }
            List<MapRecord<String, Object, Object>> claimed = redis.opsForStream()
                    .claim(streamKey, properties.getConsumerGroup(), properties.getConsumerName(),
                            minIdle, ids.toArray(new RecordId[0]));
            return claimed == null ? Collections.emptyList() : claimed;
        } catch (Exception e) {
            log.warn("回收 PEL 失败 stream={}", streamKey, e);
            return Collections.emptyList();
        }
    }

    /** 一条记录转成信封。{@code jobType} 从字段里取，取不到会给 {@code "__unknown__"}。 */
    public static JobEnvelope toEnvelope(String streamKey, MapRecord<String, Object, Object> record) {
        Map<String, String> fields = new java.util.LinkedHashMap<>();
        record.getValue().forEach((k, v) -> fields.put(String.valueOf(k), v == null ? "" : String.valueOf(v)));
        String jobType = fields.getOrDefault("jobType", "__unknown__");
        RecordId id = record.getId();
        return new JobEnvelope(jobType, id == null ? "" : id.getValue(), streamKey, fields);
    }

    private static String describe(Throwable error) {
        if (error == null) {
            return "unknown";
        }
        String message = error.getMessage();
        String text = error.getClass().getSimpleName() + ": " + (message == null ? "" : message);
        return text.length() > 500 ? text.substring(0, 500) + "…" : text;
    }
}
