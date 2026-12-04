package com.diewei.worker.job;

import java.util.Map;

/**
 * 一条待执行的异步任务：从 Redis Stream 里读出来的原始记录。
 *
 * <p><b>为什么是 {@code Map<String,String>} 而不是解析成强类型对象</b>：
 * 任务类型十种，载荷结构各不相同，而 {@code diewei-worker} 只负责「取出来、交给人处理」。
 * 在这里统一解析会逼本模块认识十种载荷的字段名——那是各业务批次的领域知识
 * （记忆抽取的载荷、文档解析的载荷毫无共同点）。保留原始字段，让
 * {@link JobHandler} 自己解析自己那一型，边界最干净。
 *
 * <p><b>{@code jobType} 单独拎出来</b>：它是分派键，任何类型都必须有；
 * 缺了它这条消息就是坏消息，应在读出来时立刻判死，而不是等某个 handler
 * 发现字段不对再抛异常（那时已经进过一次 PEL，重投还会再走一遍）。
 *
 * @param jobType    任务类型（对应 {@code async_job.job_type} 的取值）
 * @param recordId   Stream 内的消息 id（ACK / claim 都要它）
 * @param streamKey  来源 Stream 键名
 * @param fields     原始字段（字符串到字符串，Redis Stream 的原生形态）
 */
public record JobEnvelope(
        String jobType,
        String recordId,
        String streamKey,
        Map<String, String> fields
) {

    /** 规范化：字段集合永不为 null，handler 不必判空。 */
    public JobEnvelope {
        fields = fields == null ? Map.of() : Map.copyOf(fields);
    }

    /** {@code async_job.id}，缺省为 null（并非所有消息都由本服务的 {@code async_job} 表产生）。 */
    public Long jobId() {
        String raw = fields.get("jobId");
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            // 载荷里的 jobId 不是数字：这是坏消息，交给 handler 按「类型不合法」处理。
            // 此处不抛异常——抛出会让整批消息的循环中断，一条坏消息拖累其余好消息。
            return null;
        }
    }

    /** 供日志使用的一行摘要（不含载荷正文，避免把用户内容打进日志）。 */
    public String describe() {
        return "jobType=" + jobType + " recordId=" + recordId + " jobId=" + jobId();
    }
}
