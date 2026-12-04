package com.diewei.domain.memory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.memory.entity.MemoryConfirmation;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 待确认请求访问。 */
@Mapper
public interface MemoryConfirmationMapper extends BaseMapper<MemoryConfirmation> {

    /** 某记忆当前仍待答的确认请求。 */
    @Select("""
            SELECT * FROM memory_confirmation
             WHERE memory_id = #{memoryId} AND tenant_id = #{tenantId}
               AND status = 'PENDING' AND deleted_at IS NULL
             ORDER BY id DESC
             LIMIT 1
            """)
    MemoryConfirmation findPendingOf(@Param("memoryId") Long memoryId, @Param("tenantId") Long tenantId);

    /**
     * 批量取待确认请求，供 {@code GET /agents/{id}/memories/pending}。
     *
     * <p>用 {@code status='PENDING'} 而不是「所有历史」：一条记忆被反复确认过时，
     * 历史行只会让界面重复提问。
     */
    @Select("""
            <script>
            SELECT * FROM memory_confirmation
             WHERE tenant_id = #{tenantId} AND status = 'PENDING' AND deleted_at IS NULL
               AND memory_id IN
            <foreach collection="memoryIds" item="id" open="(" separator="," close=")">#{id}</foreach>
             ORDER BY id ASC
            </script>
            """)
    List<MemoryConfirmation> listPendingOfMemories(@Param("tenantId") Long tenantId,
                                                   @Param("memoryIds") List<Long> memoryIds);

    /**
     * 把过期的待答请求置为 EXPIRED。
     *
     * <p>不是定时任务在做，而是每次读取时顺手清：本批没有通用定时器，
     * 且「过期请求留在界面上」比「晚几秒才消失」严重得多。
     */
    @org.apache.ibatis.annotations.Update("""
            UPDATE memory_confirmation
               SET status = 'EXPIRED', updated_at = now()
             WHERE tenant_id = #{tenantId} AND status = 'PENDING'
               AND expires_at IS NOT NULL AND expires_at < now()
            """)
    int expireOverdue(@Param("tenantId") Long tenantId);
}
