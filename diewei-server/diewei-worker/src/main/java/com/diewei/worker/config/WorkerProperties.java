package com.diewei.worker.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * worker 运行时参数（{@code diewei.worker.*}，见 {@code application-worker.yml}）。
 *
 * <p><b>为什么每个字段都给默认值</b>：worker 的启动参数全部来自环境变量，
 * 少一个变量就让容器起不来，在编排层表现为「CrashLoopBackOff」而不是一条
 * 能读懂的错误。默认值取的是「单实例也安全」的值，容量调优再靠 env 覆盖。
 *
 * <p><b>为什么 {@code consumerName} 默认带 {@code HOSTNAME}</b>：Redis Stream
 * 的消费组里，消费者名字就是「谁挂了」的唯一线索。若所有实例共用同一个名字，
 * 一台实例崩溃后 PEL（待确认列表）会堆在共享名字下，运维看到「consumer-1
 * 积压 2000 条」却无法判断是哪一个容器。容器里 {@code HOSTNAME} 是容器 id 前缀，
 * 天然唯一。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "diewei.worker")
public class WorkerProperties {

    /** 任务队列（Redis Stream）的键名。 */
    private String streamKey = "diewei:queue:jobs";

    /** 消费组名。同组内是「竞争消费」：一条消息只会投给一个实例。 */
    private String consumerGroup = "diewei-worker";

    /** 消费者名，每实例唯一。 */
    private String consumerName = "worker";

    /** 单次 XREADGROUP 的阻塞时长。 */
    private Duration blockMs = Duration.ofMillis(2000);

    /** 单次最多取多少条。取太多会让单批处理时间过长，进而让 {@code blockMs} 失去意义。 */
    private int batchSize = 16;

    /** 死信队列键名。 */
    private String deadLetterKey = "diewei:queue:jobs:dlq";

    /**
     * Redis 暂不可用时的重连退避上限。
     *
     * <p>必须有上限（AGENTS.md §5 禁令 8「不做无退避的无限重试」）：Redis
     * 重启或网络抖动时，紧循环重连会把 CPU 和日志同时打满，还会让「Redis 恢复后
     * 自动回来」这件事变得难以观察。指数退避到 30 秒封顶，既能快速恢复，
     * 又不会把日志刷成一片。
     */
    private Duration maxBackoff = Duration.ofSeconds(30);
}
