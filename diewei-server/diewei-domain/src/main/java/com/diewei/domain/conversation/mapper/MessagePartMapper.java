package com.diewei.domain.conversation.mapper;

import com.diewei.domain.conversation.entity.MessagePart;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface MessagePartMapper {

    @Insert("""
            INSERT INTO message_part (tenant_id, message_id, part_index, part_type, text_content, media_id, metadata)
            VALUES (#{tenantId}, #{messageId}, #{partIndex}, #{partType}, #{textContent}, #{mediaId},
                    CAST(#{metadata} AS jsonb))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(MessagePart part);

    @Select("""
            SELECT * FROM message_part
            WHERE tenant_id = #{tenantId} AND message_id = #{messageId} AND deleted_at IS NULL
            ORDER BY part_index ASC
            """)
    List<MessagePart> listByMessage(@Param("tenantId") Long tenantId,
                                    @Param("messageId") Long messageId);

    @Select("""
            <script>
            SELECT * FROM message_part
            WHERE tenant_id = #{tenantId} AND deleted_at IS NULL AND message_id IN
            <foreach collection="messageIds" item="mid" open="(" separator="," close=")">#{mid}</foreach>
            ORDER BY message_id ASC, part_index ASC
            </script>
            """)
    List<MessagePart> listByMessages(@Param("tenantId") Long tenantId,
                                     @Param("messageIds") List<Long> messageIds);

    @Update("""
            UPDATE message_part
            SET deleted_at = #{now}, updated_at = #{now}
            WHERE tenant_id = #{tenantId} AND message_id = #{messageId} AND deleted_at IS NULL
            """)
    int softDeleteByMessage(@Param("tenantId") Long tenantId,
                            @Param("messageId") Long messageId,
                            @Param("now") Instant now);

    /**
     * 一个会话里所有图片分段引用的媒体 id（去重）。
     *
     * <p>只给「物理删除会话」用：那条路径会把消息与分段一起抹掉，
     * 抹掉之前必须把这些媒体的 {@code ref_count} 各减一，否则它们
     * 会永远显示「被引用」，用户再也删不掉（{@code 1809} 挡在前面，
     * 而他确实已经把引用它的会话删了）。
     *
     * <p><b>不带 {@code p.deleted_at IS NULL}</b>：软删的分段同样是引用。
     */
    @Select("""
            SELECT DISTINCT p.media_id FROM message_part p
              JOIN message m ON m.id = p.message_id
             WHERE p.tenant_id = #{tenantId} AND m.conversation_id = #{conversationId}
               AND p.media_id IS NOT NULL
            """)
    List<Long> listMediaIdsByConversation(@Param("tenantId") Long tenantId,
                                          @Param("conversationId") Long conversationId);

    /**
     * 物理删除一个会话下所有消息的分段。
     *
     * <p><b>物理删会话必须先调它</b>：{@code message_part} 上有
     * {@code fk_message_part_message (message_id, tenant_id) REFERENCES message}
     * （V2:262，未声明 {@code ON DELETE}，即 NO ACTION），而
     * {@code message} 是分区表、分区上各自还有一条外键。所以
     * 「删 message 行」在存在分段时必然撞
     * {@code update or delete on table "message_pN" violates foreign key
     * constraint "message_part_message_id_tenant_id_fkeyN"}。
     *
     * <p>这个缺陷一直到第 7 批的媒体冒烟才暴露——之前没有任何用例走过
     * {@code mode=hard}，而软删路径只打 {@code deleted_at}，碰不到外键。
     */
    @Delete("""
            DELETE FROM message_part
             WHERE tenant_id = #{tenantId} AND message_id IN
                (SELECT id FROM message WHERE tenant_id = #{tenantId} AND conversation_id = #{conversationId})
            """)
    int hardDeleteByConversation(@Param("tenantId") Long tenantId,
                                 @Param("conversationId") Long conversationId);
}
