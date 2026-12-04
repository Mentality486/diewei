package com.diewei.worker.job;

/**
 * 任务处理器：每种 {@code job_type} 一个实现。
 *
 * <p><b>为什么是接口而不是一个大的 switch</b>：第 7 批会接入文档解析与媒体清理，
 * 第 11 批还有导出与删除。若分派写在循环里，每加一型都要改消费循环——
 * 而消费循环是本模块唯一「改错了会全线停摆」的代码。让 Spring 收集所有实现，
 * 新增一型只是新增一个 {@code @Component} 类。
 *
 * <p><b>为什么不定义返回值</b>：处理成功就正常返回，失败就抛异常。
 * 用一个「成功/失败枚举」当返回值会诱使实现「吞掉异常然后返回失败」，
 * 那样堆栈就丢了，死信里只剩一句「失败了」。抛异常能保留堆栈，
 * 由 {@link JobDispatcher} 统一决定重试还是进死信。
 *
 * <p><b>幂等要求</b>：同一条消息可能被投递两次（消费者崩溃后 XAUTOCLAIM 重投）。
 * 实现必须做到「跑两遍与跑一遍结果相同」——例如按 {@code async_job.id} 先查状态，
 * 已经是终态就直接返回。
 */
public interface JobHandler {

    /**
     * 该处理器负责的任务类型，取值与 {@code async_job.job_type} 的 CHECK 约束一致。
     */
    String jobType();

    /**
     * 执行一条任务。
     *
     * @param envelope 原始消息
     * @throws Exception 任意失败。由分派器决定重试或进死信，实现不必自己兜底
     */
    void handle(JobEnvelope envelope) throws Exception;
}
