package com.diewei.domain.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.system.entity.AsyncJob;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 异步任务访问。
 *
 * <p>本接口承担队列的「落库侧」职责：入队先写本表（{@link #insertIgnoreDuplicate}），
 * 再去 Redis Stream 叫醒消费者。顺序不能反——先 XADD 再落库时，
 * 如果落库失败，消费者拿到一条指向不存在任务的 id，只能进死信。
 *
 * <p><b>为什么每个 {@code @Select} 都要写 {@code payload::text}（端到端实测抓出来的）</b>：
 * 实体上的 {@code @TableField(typeHandler = JsonbStringTypeHandler.class)} <b>只对 MyBatis-Plus
 * 生成的语句生效</b>，手写 {@code @Select} 走的是自己的 ResultSet 映射：
 * {@code jsonb} 列由驱动返回 {@code PGobject}，`String` 转换器不认，于是<b>静默得到 null</b>
 * （不报错、不告警）。后果是 worker 读不到载荷 → 以为「不是我的任务」→ 直接跳过并 ack，
 * 任务永远停在 PENDING，而日志里只有一句「非记忆删除任务，跳过：scopeType=null」。
 * 用 {@code ::text} 让 PG 先把 jsonb 序列化回字符串，是唯一不依赖 typeHandler 的办法。
 */
@Mapper
public interface AsyncJobMapper extends BaseMapper<AsyncJob> {

    /** 全列 + jsonb 转文本。手写语句必须用它，理由见类注释。 */
    String COLUMNS = """
            id, tenant_id, job_type, dedup_key, payload::text AS payload, status, priority,
            attempts, max_attempts, scheduled_at, started_at, finished_at, error_message,
            stream_id, result::text AS result, created_at, updated_at, deleted_at
            """;

    /**
     * 入队：写一行 PENDING，撞上 {@code ux_async_job_dedup} 就什么都不做。
     *
     * <p>返回 {@code 1} 表示新任务；{@code 0} 表示已有同 {@code (job_type, dedup_key)} 的
     * PENDING/RUNNING/SUCCEEDED 任务，调用方应视为「已在队列里」，<b>不要</b>再 XADD。
     *
     * <p>用 {@code ON CONFLICT DO NOTHING} 而不是「先 SELECT 再 INSERT」：
     * 后者在并发下必然穿（两个请求同时查不到、再一起插），唯一索引报错后
     * 还要靠捕获异常来兜底；前者是原子的。
     *
     * <p><b>id 可能不回填</b>：{@code ON CONFLICT DO NOTHING} 冲突时没有 RETURNING 行，
     * 驱动回填 0 或 null。所以调用方判断「是否新任务」只能看返回值，不能看 id。
     *
     * <p>{@code CAST(#{payload} AS jsonb)}：手写 SQL 不经过实体的 typeHandler，
     * 直接把 String 绑到 jsonb 列会报
     * {@code column "payload" is of type jsonb but expression is of type character varying}。
     */
    @Insert("""
            INSERT INTO async_job (tenant_id, job_type, dedup_key, payload, status, priority,
                                   attempts, max_attempts, scheduled_at)
            VALUES (#{tenantId}, #{jobType}, #{dedupKey}, CAST(#{payload} AS jsonb), 'PENDING', #{priority},
                    0, #{maxAttempts}, now())
            ON CONFLICT (job_type, dedup_key) WHERE dedup_key IS NOT NULL
                AND status IN ('PENDING', 'RUNNING', 'SUCCEEDED')
            DO NOTHING
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insertIgnoreDuplicate(AsyncJob job);

    /** 按 id 取（任务处理入口用，不带租户：worker 只认 id）。 */
    @Select("SELECT " + COLUMNS + " FROM async_job WHERE id = #{id} AND deleted_at IS NULL")
    AsyncJob findById(@Param("id") Long id);

    /** 按去重键取当前未收尾的任务。 */
    @Select("""
            SELECT id, tenant_id, job_type, dedup_key, payload::text AS payload, status, priority,
                   attempts, max_attempts, scheduled_at, started_at, finished_at, error_message,
                   stream_id, result::text AS result, created_at, updated_at, deleted_at
              FROM async_job
             WHERE job_type = #{jobType} AND dedup_key = #{dedupKey}
               AND status IN ('PENDING', 'RUNNING') AND deleted_at IS NULL
             ORDER BY id DESC
             LIMIT 1
            """)
    AsyncJob findActiveByDedup(@Param("jobType") String jobType, @Param("dedupKey") String dedupKey);

    /**
     * 抢占：PENDING → RUNNING，同时 attempts+1。
     *
     * <p>返回 0 表示别人已抢到或任务已终态，调用方必须直接返回（不重复执行）。
     * {@code attempts} 在这里加而不是执行完再加：崩溃在「执行中」时也要算一次尝试，
     * 否则一个必崩的任务会被无限重试。
     */
    @Update("""
            UPDATE async_job
               SET status = 'RUNNING', started_at = now(), updated_at = now(),
                   attempts = attempts + 1
             WHERE id = #{id} AND status = 'PENDING'
            """)
    int claim(@Param("id") Long id);

    /**
     * 收尾（成功）。
     *
     * <p>{@code CAST(#{result} AS jsonb)}：理由同 {@link #insertIgnoreDuplicate}。
     */
    @Update("""
            UPDATE async_job
               SET status = 'SUCCEEDED', finished_at = now(), updated_at = now(),
                   error_message = NULL, result = CAST(#{result} AS jsonb)
             WHERE id = #{id}
            """)
    int markSucceeded(@Param("id") Long id, @Param("result") String result);

    /** 收尾（失败）。 */
    @Update("""
            UPDATE async_job
               SET status = 'FAILED', finished_at = now(), updated_at = now(), error_message = #{error}
             WHERE id = #{id}
            """)
    int markFailed(@Param("id") Long id, @Param("error") String error);

    /**
     * 进入执行：{@code PENDING|RUNNING → RUNNING}，同时 attempts+1。
     *
     * <p><b>为什么不像 {@link #claim} 那样只认 PENDING</b>：消息失败后不 ack，
     * 会留在 PEL 里等重投；此时行可能已是 RUNNING。若只认 PENDING，
     * 重投那一次抢占返回 0、任务再也跑不起来。用 {@code IN ('PENDING','RUNNING')}
     * 让「首次执行」与「重投」走同一条路。
     *
     * <p>{@code started_at} 用 {@code COALESCE} 保留首次开始时间：
     * 重投覆盖它会让人误判「这个任务刚跑了 1 秒」。
     *
     * <p>返回 0 = 任务已终态（不该再执行）；调用方应跳过并 ack。
     */
    @Update("""
            UPDATE async_job
               SET status = 'RUNNING', started_at = COALESCE(started_at, now()),
                   updated_at = now(), attempts = attempts + 1
             WHERE id = #{id} AND status IN ('PENDING', 'RUNNING')
            """)
    int markRunning(@Param("id") Long id);

    /**
     * 幂等收尾：把「在跑」的任务置成功，不管它此前是 PENDING 还是 RUNNING。
     *
     * <p>与 {@link #markSucceeded} 的区别是不要求调用方先 claim：
     * 运行时统一收尾时无法假设 handler 一定抢过（有的 handler 不碰状态机）。
     */
    @Update("""
            UPDATE async_job
               SET status = 'SUCCEEDED', finished_at = now(), updated_at = now(),
                   error_message = NULL, result = CAST(#{result} AS jsonb)
             WHERE id = #{id} AND status IN ('PENDING', 'RUNNING')
            """)
    int markSucceededFromAny(@Param("id") Long id, @Param("result") String result);

    /**
     * 收尾（可重试的失败）：把状态退回 {@code PENDING} 让重投还能重新抢占。
     *
     * <p><b>为什么需要它与 {@link #markFailed} 并存</b>：消息处理失败时不 ack，
     * 会留在 PEL 里等重投；但重投要能重新进入执行就要求行不是终态。
     * 若失败就直接写 {@code FAILED}，下一轮抢占失败，任务<b>永远卡住且不再执行</b>
     * ——重投机制形同虚设。只有 attempts 已达 {@code max_attempts} 才写 {@code FAILED}。
     *
     * <p>返回 1 = 已退回 PENDING 可重试；0 = attempts 已用尽（调用方应写 FAILED）。
     */
    @Update("""
            UPDATE async_job
               SET status = 'PENDING', updated_at = now(), error_message = #{error}
             WHERE id = #{id} AND status IN ('PENDING', 'RUNNING') AND attempts < max_attempts
            """)
    int markRetry(@Param("id") Long id, @Param("error") String error);

    /** 死信收尾：次数用尽，等人工介入。 */
    @Update("""
            UPDATE async_job
               SET status = 'DEAD_LETTER', finished_at = now(), updated_at = now(),
                   error_message = #{error}
             WHERE id = #{id} AND status IN ('PENDING', 'RUNNING')
            """)
    int markDeadLetter(@Param("id") Long id, @Param("error") String error);
}
