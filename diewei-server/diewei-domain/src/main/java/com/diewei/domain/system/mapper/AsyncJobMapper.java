package com.diewei.domain.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.system.entity.AsyncJob;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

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

    /**
     * 后台分页（按状态/类型筛选，倒序）。
     *
     * <p><b>为什么这里可以 SELECT 全列（含 payload）</b>：后台看得见任务的载荷键名
     * 是排障必需的（「这条 DELETION 到底在删什么」），但 {@code AdminJobService}
     * 只把<b>键名</b>交给 DTO，值一律不出口——所以 SQL 读得到不等于响应体里有。
     * 这一点与 {@code KnowledgeStorageMapper} 不同：那里是正文，连读都不该读。
     *
     * <p>用 OFFSET 分页而不是游标：后台列表要「共 N 条、第 3/12 页」，
     * 且数据量级只有几万行，深翻页的代价可以接受。
     *
     * <p><b>{@code jobTypes} 是列表而不是单值</b>：契约的「文档处理任务」页要的是
     * {@code DOCUMENT_PARSE + EMBEDDING} 两类（原文「async_job 中 DOC_PARSE /
     * DOC_EMBED 的子集」），而库里这两者共用一个 {@code EMBEDDING} 值。
     * 用单值筛选就只能查一半，前台再过滤又破坏分页总数。
     *
     * <p><b>{@code userId} 走 jsonb 提取</b>：{@code async_job} 没有 user_id 列，
     * 用户维度只存在于 payload 里。{@code payload ->> 'userId'} 取出的是文本，
     * 所以右侧要 {@code CAST(... AS text)}，否则 PG 会报类型不匹配
     * （{@code operator does not exist: text = bigint}）。
     *
     * <p><b>{@code SELECT} 后面的空格必须写在文本块外面</b>：文本块会剥离每行尾随空格，
     * 所以写成 {@code SELECT """ + COLUMNS} 会拼出 {@code SELECTid, tenant_id, ...}
     * ——编译期完全正常，运行到这里才由 PG 报 {@code syntax error at or near "SELECTid"}。
     * 这里把 {@code "SELECT "} 作为普通字符串与文本块拼接，空格才不会被吃掉。
     * （第 9 批静态自检发现：该写法此前已编译进 jar，而冒烟脚本只断言
     * 「用户 token 访问被拒」，把 500 也算成了通过，所以一直没暴露。）
     */
    @Select("<script>"
            + "SELECT " + COLUMNS
            + """
              FROM async_job
             WHERE deleted_at IS NULL
            <if test="jobTypes != null and jobTypes.size() > 0">
              AND job_type IN
              <foreach collection="jobTypes" item="t" open="(" separator="," close=")">#{t}</foreach>
            </if>
            <if test="status != null"> AND status = #{status} </if>
            <if test="tenantId != null"> AND tenant_id = #{tenantId} </if>
            <if test="userId != null"> AND payload ->> 'userId' = CAST(#{userId} AS text) </if>
            <if test="from != null"> AND created_at &gt;= #{from} </if>
            <if test="to != null"> AND created_at &lt;= #{to} </if>
             ORDER BY id DESC
             LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AsyncJob> listPage(@Param("jobTypes") List<String> jobTypes,
                            @Param("status") String status,
                            @Param("tenantId") Long tenantId,
                            @Param("userId") Long userId,
                            @Param("from") java.time.Instant from,
                            @Param("to") java.time.Instant to,
                            @Param("limit") int limit,
                            @Param("offset") long offset);

    /** 配套计数（同筛选条件）。 */
    @Select("""
            <script>
            SELECT count(*) FROM async_job
             WHERE deleted_at IS NULL
            <if test="jobTypes != null and jobTypes.size() > 0">
              AND job_type IN
              <foreach collection="jobTypes" item="t" open="(" separator="," close=")">#{t}</foreach>
            </if>
            <if test="status != null"> AND status = #{status} </if>
            <if test="tenantId != null"> AND tenant_id = #{tenantId} </if>
            <if test="userId != null"> AND payload ->> 'userId' = CAST(#{userId} AS text) </if>
            <if test="from != null"> AND created_at &gt;= #{from} </if>
            <if test="to != null"> AND created_at &lt;= #{to} </if>
            </script>
            """)
    long countPage(@Param("jobTypes") List<String> jobTypes,
                   @Param("status") String status,
                   @Param("tenantId") Long tenantId,
                   @Param("userId") Long userId,
                   @Param("from") java.time.Instant from,
                   @Param("to") java.time.Instant to);

    /** 死信收尾：次数用尽，等人工介入。 */
    @Update("""
            UPDATE async_job
               SET status = 'DEAD_LETTER', finished_at = now(), updated_at = now(),
                   error_message = #{error}
             WHERE id = #{id} AND status IN ('PENDING', 'RUNNING')
            """)
    int markDeadLetter(@Param("id") Long id, @Param("error") String error);

    // ------------------------------------------------------------------
    // 第 9 批（后台接口）新增。上面已有的方法一律不改。
    // ------------------------------------------------------------------

    /**
     * 人工重试：把一条终止态任务打回 {@code PENDING}（{@code POST /admin/jobs/{id}/retry}）。
     *
     * <p><b>为什么要重置 {@code attempts} 而不是只改状态</b>：任务进 {@code DEAD_LETTER}
     * 的前提就是 {@code attempts >= max_attempts}。只把状态拨回 {@code PENDING}
     * 而不动计数，worker 一认领就会立刻再判一次「次数已用尽」，任务瞬间回到死信——
     * 后台看起来「点了重试、状态跳了一下又变回去」，实际是一次空转。
     * 所以这里把 {@code attempts} 归零并<b>同时把 {@code max_attempts} 抬到
     * {@code GREATEST(max_attempts, 当前值)} 不需要</b>——归零就够了，
     * 因为计数是从零重新累加的。
     *
     * <p><b>{@code dedup_key} 必须显式清空</b>：唯一索引
     * {@code ux_async_job_dedup (job_type, dedup_key) WHERE dedup_key IS NOT NULL AND status IN ('PENDING','RUNNING','SUCCEEDED')}
     * 把 {@code SUCCEEDED} 也算占用。若不动 dedup_key，而原任务是因为
     * 「同 dedup_key 的旧任务已成功」而卡死的，重试后仍会撞同一条索引。
     * 把 {@code dedup_key} 置空等于宣告「这条任务从此不再参与去重」——
     * 人工重试本来就是打破自动去重语义的动作，保留旧键只会让重试无法生效。
     *
     * <p>{@code finished_at} / {@code error_message} 一并清空：它们描述的是
     * <b>上一次</b>执行，留着会让后台详情页同时显示「正在排队」与「12:03 失败」，
     * 运维会误判这条任务其实已经跑过了。历史失败可通过 {@code job_execution_log} 追溯。
     *
     * <p>WHERE 里限定 {@code status IN ('FAILED','DEAD_LETTER','CANCELLED')}：
     * 只允许从终止态重开。对 {@code RUNNING} 的票点重试会让两个 worker 同时持有同一 job，
     * 那比不重试更糟——句柄会被后来的那条覆盖，先前的 worker 的收尾结果丢失。
     *
     * @return 受影响行数；0 表示任务不在可重试状态（调用方应报冲突而不是当作成功）
     */
    @Update("""
            UPDATE async_job
               SET status = 'PENDING',
                   attempts = 0,
                   dedup_key = NULL,
                   started_at = NULL,
                   finished_at = NULL,
                   error_message = NULL,
                   scheduled_at = now(),
                   updated_at = now()
             WHERE id = #{id}
               AND status IN ('FAILED', 'DEAD_LETTER', 'CANCELLED')
               AND deleted_at IS NULL
            """)
    int resetForRetry(@Param("id") Long id);

    /**
     * 取某用户最近一条 {@code EXPORT} 任务（数据导出状态查询用）。
     *
     * <p><b>为什么按 {@code payload->>'userId'} 过滤</b>：{@code async_job} 没有 user 列，
     * 用户维度只存在于载荷里；{@code tenant_id} 只到租户层，同一租户下若有多个用户会串。
     * {@code payload->>'userId'} 取文本，右侧 {@code CAST(... AS text)} 避免类型不匹配。
     *
     * <p><b>为什么不再加 {@code status} 过滤</b>：状态接口要把「最近一条」完整拿出来，
     * 由应用层映射成 PROCESSING/READY/EXPIRED/FAILED；任何状态都可能是「最近一次」。
     */
    @Select("SELECT " + COLUMNS + " FROM async_job "
            + "WHERE job_type = 'EXPORT' AND tenant_id = #{tenantId} "
            + "AND payload ->> 'userId' = CAST(#{userId} AS text) AND deleted_at IS NULL "
            + "ORDER BY id DESC LIMIT 1")
    AsyncJob findLatestExport(@Param("tenantId") Long tenantId, @Param("userId") Long userId);
}
