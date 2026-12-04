package com.diewei.domain.conversation.mapper;

import com.diewei.domain.conversation.entity.MessagePart;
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
}
