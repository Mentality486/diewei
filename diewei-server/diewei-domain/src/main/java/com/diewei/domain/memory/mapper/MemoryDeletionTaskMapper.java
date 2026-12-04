package com.diewei.domain.memory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.memory.entity.MemoryDeletionTask;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/** 删除任务访问。 */
@Mapper
public interface MemoryDeletionTaskMapper extends BaseMapper<MemoryDeletionTask> {

    /** 按 id 取（契约要求跨租户返回 1004 而非 1401，所以不带租户过滤，由调用方比对）。 */
    @Select("""
            SELECT * FROM memory_deletion_task
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    MemoryDeletionTask findById(@Param("id") Long id);

    /** 按 id 取并限租户。 */
    @Select("""
            SELECT * FROM memory_deletion_task
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    MemoryDeletionTask findOwned(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /**
     * 同一目标是否已有未收尾的任务（幂等与 1407 的判据）。
     *
     * <p>判的是 {@code PENDING/RUNNING} 而不是「任何状态」：已完成的任务不该拦住用户再删一次
     * （删了又长出来是很常见的）。
     */
    @Select("""
            SELECT * FROM memory_deletion_task
             WHERE tenant_id = #{tenantId} AND scope_type = #{scopeType}
               AND target_id = #{targetId} AND status IN ('PENDING', 'RUNNING')
               AND deleted_at IS NULL
             ORDER BY id DESC
             LIMIT 1
            """)
    MemoryDeletionTask findInProgress(@Param("tenantId") Long tenantId,
                                      @Param("scopeType") String scopeType,
                                      @Param("targetId") Long targetId);

    /**
     * 同一消息区间是否已有未收尾任务（区间删除的幂等判据）。
     *
     * <p>不用 {@link #findInProgress} 复用：区间任务的 {@code target_id} 为 NULL，
     * 而 SQL 里 {@code target_id = NULL} 恒为 NULL（不为真），复用会让区间任务永远判不出在跑，
     * 用户连点两次就排出两个删同一段的异步任务。这里按 {@code range_*} 两列精确匹配。
     */
    @Select("""
            SELECT * FROM memory_deletion_task
             WHERE tenant_id = #{tenantId} AND agent_id = #{agentId}
               AND scope_type = 'MESSAGE_RANGE' AND status IN ('PENDING', 'RUNNING')
               AND range_from_seq = #{rangeFromSeq} AND range_to_seq = #{rangeToSeq}
               AND deleted_at IS NULL
             ORDER BY id DESC
             LIMIT 1
            """)
    MemoryDeletionTask findInProgressRange(@Param("tenantId") Long tenantId,
                                           @Param("agentId") Long agentId,
                                           @Param("rangeFromSeq") Long rangeFromSeq,
                                           @Param("rangeToSeq") Long rangeToSeq);

    /**
     * 列表，游标 {@code (created_at DESC, id DESC)}。
     *
     * <p>与记忆列表不同，这里用 {@code created_at}：删除任务是纯追加的事件流，
     * 不需要「最近被改过的先看」的语义。
     */
    @Select("""
            <script>
            SELECT * FROM memory_deletion_task
             WHERE tenant_id = #{tenantId} AND deleted_at IS NULL
            <if test="cursorCreatedAt != null and cursorId != null">
               AND (created_at, id) &lt; (#{cursorCreatedAt}, #{cursorId})
            </if>
             ORDER BY created_at DESC, id DESC
             LIMIT #{limit}
            </script>
            """)
    List<MemoryDeletionTask> page(@Param("tenantId") Long tenantId,
                                  @Param("cursorCreatedAt") Instant cursorCreatedAt,
                                  @Param("cursorId") Long cursorId,
                                  @Param("limit") int limit);

    /**
     * 抢占：把 PENDING 置 RUNNING。
     *
     * <p>返回 0 表示别人已经抢到了（或状态已被改成取消），调用方据此直接返回而不是重复执行。
     * 这是任务幂等的第一道闸——比「先查后改」可靠，因为两者之间没有窗口。
     */
    @Update("""
            UPDATE memory_deletion_task
               SET status = 'RUNNING', started_at = now(), updated_at = now()
             WHERE id = #{id} AND status = 'PENDING'
            """)
    int claim(@Param("id") Long id);

    /** 收尾（成功）。 */
    @Update("""
            UPDATE memory_deletion_task
               SET status = 'SUCCEEDED', finished_at = now(), updated_at = now(),
                   deleted_memory_count = #{memoryCount}, deleted_message_count = #{messageCount},
                   deleted_vector_count = #{vectorCount}, error_message = NULL
             WHERE id = #{id}
            """)
    int markSucceeded(@Param("id") Long id,
                      @Param("memoryCount") int memoryCount,
                      @Param("messageCount") int messageCount,
                      @Param("vectorCount") int vectorCount);

    /** 收尾（失败，可被重试）。 */
    @Update("""
            UPDATE memory_deletion_task
               SET status = 'FAILED', finished_at = now(), updated_at = now(),
                   error_message = #{error}, retry_count = retry_count + 1
             WHERE id = #{id}
            """)
    int markFailed(@Param("id") Long id, @Param("error") String error);
}
