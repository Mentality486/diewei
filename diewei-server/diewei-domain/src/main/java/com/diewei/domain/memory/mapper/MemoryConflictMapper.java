package com.diewei.domain.memory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.memory.entity.MemoryConflict;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 记忆冲突访问。 */
@Mapper
public interface MemoryConflictMapper extends BaseMapper<MemoryConflict> {

    /** 按 id 取并加锁，供裁决用（同一冲突被并发裁决两次会写出两份版本）。 */
    @Select("""
            SELECT * FROM memory_conflict
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
             FOR UPDATE
            """)
    MemoryConflict lockOwned(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /** 按 id 取。 */
    @Select("""
            SELECT * FROM memory_conflict
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    MemoryConflict findOwned(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /**
     * 冲突列表。
     *
     * <p>{@code includeResolved=false} 时只出 {@code PENDING}——契约默认值就是它，
     * 因为界面上「待我裁决」才是要用户动手的部分，已裁决的是历史。
     */
    @Select("""
            <script>
            SELECT * FROM memory_conflict
             WHERE tenant_id = #{tenantId} AND agent_id = #{agentId} AND deleted_at IS NULL
            <if test="!includeResolved">
               AND resolution = 'PENDING'
            </if>
             ORDER BY created_at DESC, id DESC
             LIMIT #{limit}
            </script>
            """)
    List<MemoryConflict> listOfAgent(@Param("tenantId") Long tenantId,
                                     @Param("agentId") Long agentId,
                                     @Param("includeResolved") boolean includeResolved,
                                     @Param("limit") int limit);

    /** 某记忆参与且仍待裁决的冲突数（删除记忆时要提示「有未裁决的冲突」）。 */
    @Select("""
            SELECT COUNT(*) FROM memory_conflict
             WHERE tenant_id = #{tenantId} AND resolution = 'PENDING' AND deleted_at IS NULL
               AND (existing_memory_id = #{memoryId} OR incoming_memory_id = #{memoryId})
            """)
    long countPendingOf(@Param("memoryId") Long memoryId, @Param("tenantId") Long tenantId);
}
