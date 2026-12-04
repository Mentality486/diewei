package com.diewei.worker.job;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 任务分派器：按 {@code jobType} 找到处理器。
 *
 * <p><b>为什么在构造期建索引而不是每次遍历列表</b>：消费循环是每秒都在跑的代码，
 * 每条消息都过一遍 {@code List} 找类型，等于把一次 O(n) 放在热路径上。
 * 构造期建一张 {@code Map}，热路径只有一次哈希查找。
 *
 * <p><b>重复类型为什么直接失败而不是「后注册的覆盖先注册的」</b>：两个处理器抢占同
 * 一个 {@code job_type} 是明显的装配错误（复制粘贴改漏了 {@code jobType()}），
 * 静默覆盖会让其中一型的任务永远走错处理逻辑，而且症状是「偶发、部分失败」，
 * 极难定位。宁可启动期就炸掉——启动失败比跑错强。
 *
 * <p><b>没有处理器时为什么抛异常而不是 ack 掉</b>：消息能在队列里，说明有人按
 * {@code async_job.job_type} 的合法取值发了它。本消费者不认识，只有两种可能：
 * ①部署的是旧版本 worker；②该类型的处理器还没实现。两种情况下 ack 都等于
 * <b>丢任务</b>，且丢得悄无声息。抛出去由消费循环记日志并投死信，
 * 至少能在 {@code diewei:queue:jobs:dlq} 里找到它。
 */
@Component
public class JobDispatcher {

    private static final Logger log = LoggerFactory.getLogger(JobDispatcher.class);

    private final Map<String, JobHandler> handlers;

    public JobDispatcher(List<JobHandler> handlerList) {
        Map<String, JobHandler> map = new LinkedHashMap<>();
        for (JobHandler handler : handlerList) {
            String type = handler.jobType();
            if (type == null || type.isBlank()) {
                throw new IllegalStateException(
                        "处理器 " + handler.getClass().getName() + " 未声明 jobType()");
            }
            JobHandler previous = map.putIfAbsent(type, handler);
            if (previous != null) {
                throw new IllegalStateException("jobType=" + type + " 被两个处理器重复声明："
                        + previous.getClass().getName() + " 与 " + handler.getClass().getName());
            }
        }
        this.handlers = Map.copyOf(map);
        log.info("任务分派器就绪，已注册处理器：{}", this.handlers.keySet());
    }

    /** 已注册的任务类型（运维排查「这批死信是谁该处理的」时要用）。 */
    public java.util.Set<String> supportedTypes() {
        return handlers.keySet();
    }

    /**
     * 执行一条任务。
     *
     * @throws UnsupportedJobTypeException 本消费者不认识该类型
     * @throws Exception                   处理器自身的失败，原样上抛以保留堆栈
     */
    public void dispatch(JobEnvelope envelope) throws Exception {
        JobHandler handler = handlers.get(envelope.jobType());
        if (handler == null) {
            throw new UnsupportedJobTypeException(envelope.jobType(), supportedTypes());
        }
        handler.handle(envelope);
    }

    /** 本消费者不认识的任务类型。与「处理失败」分开，因为重试它没有意义。 */
    public static class UnsupportedJobTypeException extends RuntimeException {

        private final String jobType;

        public UnsupportedJobTypeException(String jobType, java.util.Set<String> supported) {
            super("未注册的 jobType=" + jobType + "，当前支持 " + supported);
            this.jobType = jobType;
        }

        public String jobType() {
            return jobType;
        }
    }
}
