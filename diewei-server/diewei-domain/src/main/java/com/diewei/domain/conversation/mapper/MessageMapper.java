package com.diewei.domain.conversation.mapper;

import com.diewei.domain.conversation.entity.Message;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 消息读写。
 *
 * <p><b>所有语句都显式带 {@code tenant_id}</b>。{@code message} 是按
 * {@code tenant_id} HASH 分区的表，PG 只有在 WHERE 里有分区键时才能裁剪到单分区；
 * 少了它每条消息查询都要扫 16 个分区。同时它也是越权防护——复合条件
 * 让「猜对 id 就能读到别人消息」不成立。
 */
@Mapper
public interface MessageMapper {

    @Insert("""
            INSERT INTO message (tenant_id, conversation_id, agent_id, seq, role, status,
                                 content, content_format, model_id, idempotency_key, request_id)
            VALUES (#{tenantId}, #{conversationId}, #{agentId}, #{seq}, #{role}, #{status},
                    #{content}, #{contentFormat}, #{modelId}, #{idempotencyKey}, #{requestId})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Message message);

    @Select("""
            SELECT * FROM message
            WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    Optional<Message> findById(@Param("tenantId") Long tenantId, @Param("id") Long id);

    /** 校验「这条消息属于这个用户」：借会话的 user_id 过滤，避免跨租户越权。 */
    @Select("""
            SELECT m.* FROM message m
            JOIN conversation c ON c.id = m.conversation_id AND c.tenant_id = m.tenant_id
            WHERE m.id = #{id} AND m.tenant_id = #{tenantId}
              AND c.user_id = #{userId} AND c.deleted_at IS NULL AND m.deleted_at IS NULL
            """)
    Optional<Message> findOwned(@Param("id") Long id,
                                @Param("tenantId") Long tenantId,
                                @Param("userId") Long userId);

    /**
     * 幂等键查重（同一租户内唯一，见 {@code ux_message_idem}）。
     */
    @Select("""
            SELECT * FROM message
            WHERE tenant_id = #{tenantId} AND idempotency_key = #{key}
            """)
    Optional<Message> findByIdempotencyKey(@Param("tenantId") Long tenantId,
                                           @Param("key") String idempotencyKey);

    /**
     * 历史消息分页。
     *
     * <p>{@code order=desc} 是「最近的 N 条」，{@code asc} 是「最早的 N 条」。
     * {@code beforeSeq}/{@code afterSeq} 是双向游标：往前翻用 before，
     * 断线补发用 after。两者都给时以 {@code beforeSeq} 优先——它对应的是
     * 「向上滚动加载更早」，是更常见的路径。
     */
    @Select("""
            <script>
            SELECT * FROM message
            WHERE tenant_id = #{tenantId} AND conversation_id = #{conversationId} AND deleted_at IS NULL
            <if test="beforeSeq != null"> AND seq &lt; #{beforeSeq} </if>
            <if test="afterSeq != null"> AND seq &gt; #{afterSeq} </if>
            ORDER BY seq <choose><when test="descending">DESC</when><otherwise>ASC</otherwise></choose>
            LIMIT #{limit}
            </script>
            """)
    List<Message> listBySeq(@Param("tenantId") Long tenantId,
                            @Param("conversationId") Long conversationId,
                            @Param("beforeSeq") Long beforeSeq,
                            @Param("afterSeq") Long afterSeq,
                            @Param("descending") boolean descending,
                            @Param("limit") int limit);

    /** 拼上下文用：取最近 N 条 COMPLETED 的对话消息，按 seq 升序返回。 */
    @Select("""
            SELECT * FROM (
              SELECT * FROM message
              WHERE tenant_id = #{tenantId} AND conversation_id = #{conversationId}
                AND deleted_at IS NULL AND status = 'COMPLETED'
                AND role IN ('USER', 'ASSISTANT')
              ORDER BY seq DESC
              LIMIT #{limit}
            ) t ORDER BY seq ASC
            """)
    List<Message> recentForContext(@Param("tenantId") Long tenantId,
                                   @Param("conversationId") Long conversationId,
                                   @Param("limit") int limit);

    @Update("""
            UPDATE message
            SET status = #{to}, updated_at = #{now}
            WHERE id = #{id} AND tenant_id = #{tenantId} AND status = #{from} AND deleted_at IS NULL
            """)
    int transitionStatus(@Param("id") Long id,
                         @Param("tenantId") Long tenantId,
                         @Param("from") String from,
                         @Param("to") String to,
                         @Param("now") Instant now);

    /** 流式结束时的收尾：正文 + 计量 + 状态一次写完，避免中间态被读到。 */
    @Update("""
            <script>
            UPDATE message
            <set>
              <if test="content != null"> content = #{content}, </if>
              <if test="status != null"> status = #{status}, </if>
              <if test="promptTokens != null"> prompt_tokens = #{promptTokens}, </if>
              <if test="completionTokens != null"> completion_tokens = #{completionTokens}, </if>
              <if test="latencyMs != null"> latency_ms = #{latencyMs}, </if>
              <if test="errorCode != null"> error_code = #{errorCode}, </if>
              <if test="modelId != null"> model_id = #{modelId}, </if>
              updated_at = #{now},
            </set>
            WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            </script>
            """)
    int finish(@Param("id") Long id,
               @Param("tenantId") Long tenantId,
               @Param("content") String content,
               @Param("status") String status,
               @Param("promptTokens") Integer promptTokens,
               @Param("completionTokens") Integer completionTokens,
               @Param("latencyMs") Integer latencyMs,
               @Param("errorCode") String errorCode,
               @Param("modelId") Long modelId,
               @Param("now") Instant now);

    @Update("""
            UPDATE message
            SET deleted_at = #{now}, updated_at = #{now}
            WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int softDelete(@Param("id") Long id,
                   @Param("tenantId") Long tenantId,
                   @Param("now") Instant now);

    @Update("""
            DELETE FROM message WHERE tenant_id = #{tenantId} AND conversation_id = #{conversationId}
            """)
    int hardDeleteByConversation(@Param("tenantId") Long tenantId,
                                 @Param("conversationId") Long conversationId);

    @Update("""
            DELETE FROM message WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int hardDeleteOne(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /**
     * 捞出「发起后没人接管」的 PENDING 助手消息（供 {@code StaleTurnReaper} 回收）。
     *
     * <p>只挑助手消息：用户消息落库即 {@code COMPLETED}，不会停在 PENDING。
     * 按 {@code created_at} 升序取，让最老的先被处理。
     *
     * <p><b>不带 tenant_id 是刻意的</b>：这是全库扫描的后台任务，不是用户请求；
     * 它逐条处理时会带 tenant_id 走后续 SQL（分区键仍在）。把租户条件硬塞进来
     * 反而要求先枚举租户列表。
     */
    @Select("""
            SELECT * FROM message
            WHERE status = 'PENDING' AND role = 'ASSISTANT'
              AND deleted_at IS NULL AND created_at < #{before}
            ORDER BY created_at ASC
            LIMIT #{limit}
            """)
    List<Message> listStalePending(@Param("before") Instant before, @Param("limit") int limit);

    /**
     * 捞出「卡在 STREAMING 但早就该结束」的助手消息（供 {@code StaleTurnReaper} 回收）。
     *
     * <p><b>为什么 PENDING 之外还要扫 STREAMING</b>：流开起来之后进程被 kill、
     * 或者 SSE 线程被容器 OOM 打断，消息就会永远停在 STREAMING。
     * 它既不在 {@link #listStalePending} 的视野里（那个只看 PENDING），
     * 也不会再有任何流来给它收尾——预扣的额度就这么永久占着。
     * 这是本次额度泄漏里最隐蔽的一条：数据看起来「正在进行中」，不像异常。
     *
     * <p>阈值要比 PENDING 宽得多：{@code MAX_CONNECTION_DURATION} 是 10 分钟，
     * 再加续传缓冲的余量。取 15 分钟，正常的长回答不会被误杀。
     */
    @Select("""
            SELECT * FROM message
            WHERE status = 'STREAMING' AND role = 'ASSISTANT'
              AND deleted_at IS NULL AND updated_at < #{before}
            ORDER BY updated_at ASC
            LIMIT #{limit}
            """)
    List<Message> listStaleStreaming(@Param("before") Instant before, @Param("limit") int limit);

    /** 借会话反查消息归属用户（消息表本身不带 user_id）。 */
    @Select("""
            SELECT c.user_id FROM conversation c
            WHERE c.id = #{conversationId} AND c.tenant_id = #{tenantId}
            """)
    Long ownerUserId(@Param("tenantId") Long tenantId,
                     @Param("conversationId") Long conversationId);
}
