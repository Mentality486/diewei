package com.diewei.domain.conversation.mapper;

import com.diewei.domain.conversation.entity.Conversation;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Mapper
public interface ConversationMapper {

    /**
     * 游标分页（键 {@code (last_message_at, id)}，DESC NULLS LAST）。
     *
     * <p>游标比较用 {@code (last_message_at, id) < (?, ?)} 的行值比较而不是
     * {@code last_message_at < ? OR (last_message_at = ? AND id < ?)}：前者能用上
     * {@code ix_conversation_user} 的复合索引，后者在某些 PG 版本上会退化成
     * 两个条件各自扫。
     *
     * <p>{@code archived} 三态：null 只看未归档（契约默认），true 只看已归档，
     * false 只看未归档。归档的不混进正常列表——用户在「历史会话」里才该看到它们。
     */
    @Select("""
            <script>
            SELECT * FROM conversation
            WHERE tenant_id = #{tenantId} AND user_id = #{userId} AND deleted_at IS NULL
            <if test="agentId != null"> AND agent_id = #{agentId} </if>
            <choose>
              <when test="archived != null and archived"> AND status = 'ARCHIVED' </when>
              <otherwise> AND status = 'ACTIVE' </otherwise>
            </choose>
            <if test="cursorAt != null">
              AND (COALESCE(last_message_at, created_at), id) &lt; (#{cursorAt}, #{cursorId})
            </if>
            ORDER BY COALESCE(last_message_at, created_at) DESC NULLS LAST, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<Conversation> listByCursor(@Param("tenantId") Long tenantId,
                                    @Param("userId") Long userId,
                                    @Param("agentId") Long agentId,
                                    @Param("archived") Boolean archived,
                                    @Param("cursorAt") Instant cursorAt,
                                    @Param("cursorId") Long cursorId,
                                    @Param("limit") int limit);

    @Select("""
            SELECT * FROM conversation
            WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId} AND deleted_at IS NULL
            """)
    Optional<Conversation> findOwned(@Param("id") Long id,
                                     @Param("tenantId") Long tenantId,
                                     @Param("userId") Long userId);

    /** 分配 seq 用：行锁住，读到的 last_seq 在事务结束前不会被别人改。 */
    @Select("""
            SELECT * FROM conversation
            WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId} AND deleted_at IS NULL
            FOR UPDATE
            """)
    Optional<Conversation> lockOwned(@Param("id") Long id,
                                     @Param("tenantId") Long tenantId,
                                     @Param("userId") Long userId);

    /**
     * 插入会话。
     *
     * <p><b>返回 {@code int} 而不是 {@code Conversation}</b>：MyBatis 的映射方法
     * 只支持「行数 / void / 结果集」三类返回，返回实体本身会抛
     * {@code BindingException: has an unsupported return type}。
     * 自增主键仍会通过 {@code @Options(keyProperty = "id")} 回写到入参对象，
     * 调用方读 {@code conversation.getId()} 即可。
     */
    @Insert("""
            INSERT INTO conversation (tenant_id, user_id, agent_id, title, message_count, last_seq, status)
            VALUES (#{tenantId}, #{userId}, #{agentId}, #{title}, 0, 0, 'ACTIVE')
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Conversation conversation);

    /**
     * 消息落库后回写会话的「最后一条」指针与计数。
     *
     * <p>{@code last_message_at} 用 {@code GREATEST} 而不是直接赋值：乱序到达
     * （并发发消息、补齐历史）时直接赋值会让时间回退，游标分页会出现「翻页看到
     * 已经看过的会话」。
     */
    @Update("""
            UPDATE conversation
            SET last_seq = GREATEST(last_seq, #{seq}),
                last_message_at = GREATEST(COALESCE(last_message_at, #{at}), #{at}),
                message_count = message_count + #{delta},
                updated_at = #{at}
            WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int touch(@Param("id") Long id,
              @Param("tenantId") Long tenantId,
              @Param("seq") long seq,
              @Param("at") Instant at,
              @Param("delta") int countDelta);

    /**
     * 改标题/状态。
     *
     * <p>手写而不是 {@code updateById}：{@code updateStrategy=NOT_NULL} 下，
     * 只改一个字段时其余字段不进 SET 是对的，但 {@code updated_at} 标了
     * {@code NEVER}，会导致某些只改状态、其他全 null 的调用拼出空 SET 子句。
     */
    @Update("""
            <script>
            UPDATE conversation
            <set>
              <if test="title != null"> title = #{title}, </if>
              <if test="status != null"> status = #{status}, </if>
              <if test="archivedAt != null"> archived_at = #{archivedAt}, </if>
              <if test="clearArchivedAt"> archived_at = NULL, </if>
              updated_at = #{now},
            </set>
            WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId} AND deleted_at IS NULL
            </script>
            """)
    int updateMeta(@Param("id") Long id,
                   @Param("tenantId") Long tenantId,
                   @Param("userId") Long userId,
                   @Param("title") String title,
                   @Param("status") String status,
                   @Param("archivedAt") Instant archivedAt,
                   @Param("clearArchivedAt") boolean clearArchivedAt,
                   @Param("now") Instant now);

    @Update("""
            UPDATE conversation
            SET deleted_at = #{now}, updated_at = #{now}, status = 'DELETED'
            WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId} AND deleted_at IS NULL
            """)
    int softDelete(@Param("id") Long id,
                   @Param("tenantId") Long tenantId,
                   @Param("userId") Long userId,
                   @Param("now") Instant now);

    /** 硬删：物理删除会话行。消息由 {@link MessageMapper#hardDeleteByConversation} 先删。 */
    @Update("""
            DELETE FROM conversation
            WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId}
            """)
    int hardDelete(@Param("id") Long id,
                   @Param("tenantId") Long tenantId,
                   @Param("userId") Long userId);

    /** 列表投影用的最后一条消息预览（只取纯文本，不拉 parts）。 */
    @Select("""
            SELECT content FROM message
            WHERE tenant_id = #{tenantId} AND conversation_id = #{conversationId}
              AND deleted_at IS NULL AND role = 'ASSISTANT' AND content IS NOT NULL
            ORDER BY seq DESC LIMIT 1
            """)
    Optional<String> lastAssistantContent(@Param("tenantId") Long tenantId,
                                          @Param("conversationId") Long conversationId);
}
