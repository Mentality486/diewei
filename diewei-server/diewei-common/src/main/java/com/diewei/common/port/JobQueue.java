package com.diewei.common.port;

import com.diewei.common.enums.JobType;

/**
 * 异步任务入队端口。
 *
 * <p><b>为什么需要这个端口</b>：第 6 批之前全仓只有「消费」没有「生产」——
 * {@code StreamConsumer} 会读流、会投死信，但没有任何业务代码往流里写过东西
 * （{@code opsForStream().add} 全仓仅出现在死信一处）。记忆抽取、删除任务这些
 * 异步场景第一次需要「业务事务提交后叫醒 worker」，于是把入队抽成一个端口。
 *
 * <p><b>为什么端口放在 common、实现放在 security</b>：{@code application} 模块
 * 只依赖 {@code common/domain/gateway}，没有 spring-data-redis；而
 * {@code security} 模块恰好同时依赖 {@code common} 与 {@code domain}（能拿
 * {@code AsyncJobMapper}），且有 Redis。把接口放 common 让 application 能注入，
 * 把实现放 security 让 Redis 依赖下沉，两边都不必新增模块依赖（D-061 的老账）。
 *
 * <p><b>为什么入参是 {@link JobType} 而不是字符串</b>：{@code streamName()} 与
 * {@code job_type} 的 CHECK 约束在同一处定义（{@code JobType} 枚举），
 * 传字符串就等于允许写出一个「库里存得下、但没人消费」的任务类型。
 */
public interface JobQueue {

    /**
     * 入队一个任务。
     *
     * <p><b>实现契约</b>：
     * <ol>
     *   <li>先写 {@code async_job}（PENDING），撞
     *       {@code ux_async_job_dedup} 时不重复插入；</li>
     *   <li>只有第 1 步真的插入成功才 {@code XADD} 到 {@code type.streamName()}；
     *       顺序不能反——先 XADD 再落库失败时，消费者会拿到一个指向不存在任务的 id，
     *       只能进死信；</li>
     *   <li><b>XADD 必须推迟到当前事务提交之后</b>（D-091）：调用点几乎都在
     *       {@code @Transactional} 内，提交前的行对 worker 的独立连接不可见。
     *       提前叫醒的后果不是「重试一次」，而是 worker 查不到行 → 拿不到载荷 →
     *       当成不认识的任务跳过并 ACK → 消息永久丢失、行永远 PENDING；</li>
     *   <li><b>不吞异常</b>（AGENTS §5 禁令 8）：入队失败必须让调用方看见，
     *       由调用方决定「回滚业务事务」还是「降级为同步/只记日志」。</li>
     * </ol>
     *
     * @param type       任务类型，决定落库的 {@code job_type} 与投递的 Stream
     * @param dedupKey   去重键；{@code null} 表示不做去重（允许排队多个同样的活）
     * @param payloadJson 载荷 JSON 文本；{@code null} 视为 {@code "{}"}
     * @param priority   优先级（1 最高，5 为默认）
     * @param maxAttempts 最大尝试次数
     * @return {@code true} 表示本次真的入队；{@code false} 表示已有同键任务在进行中
     *         （此时不应重复处理，但也不算失败）
     */
    boolean enqueue(JobType type, String dedupKey, String payloadJson, int priority, int maxAttempts);

    /**
     * 入队一个任务，并显式指定归属租户。
     *
     * <p><b>为什么需要这一版</b>：{@code async_job.tenant_id} 默认取自
     * {@code TenantContext}，而定时任务（注销到期扫描、媒体过期清理）跑在
     * {@code @Scheduled} 线程里，<b>没有 HTTP 请求也就没有租户上下文</b>，
     * 落库时 {@code tenant_id} 会是 {@code null}。这不是"平台内部任务"该有的样子：
     * 它删的是某个具体租户的数据，事后按租户查任务、按租户对账、按租户做审计
     * 全都查不到（实测：{@code account-deletion:3} 任务执行成功但
     * {@code tenant_id} 为空，冒烟按租户查就断言不到）。
     *
     * <p>默认实现忽略 {@code tenantId} 直接委托——只有 Redis 实现会用它落库，
     * 其它实现（测试替身）保持原行为即可。
     *
     * @param type        任务类型
     * @param tenantId    归属租户；{@code null} 表示确实无租户的平台任务
     * @param dedupKey    去重键
     * @param payloadJson 载荷 JSON 文本
     * @param priority    优先级（1 最高，5 为默认）
     * @param maxAttempts 最大尝试次数
     * @return 同 {@link #enqueue(JobType, String, String, int, int)}
     */
    default boolean enqueue(JobType type, Long tenantId, String dedupKey, String payloadJson,
                            int priority, int maxAttempts) {
        return enqueue(type, dedupKey, payloadJson, priority, maxAttempts);
    }
}
