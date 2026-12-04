package com.diewei.domain.memory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.memory.entity.MemoryVersion;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 记忆版本访问。<b>只有插入与查询，没有 UPDATE/DELETE</b>——
 * 表上挂了 {@code trg_memory_version_append_only}（V5:355），改历史会被库直接拒绝。
 */
@Mapper
public interface MemoryVersionMapper extends BaseMapper<MemoryVersion> {

    /** 当前最大版本号；无记录返回 null（不能返回 0，否则第一条版本号会变 1→2 造成跳号）。 */
    @Select("""
            SELECT MAX(version_no) FROM memory_version
             WHERE memory_id = #{memoryId} AND tenant_id = #{tenantId}
            """)
    Integer maxVersionNo(@Param("memoryId") Long memoryId, @Param("tenantId") Long tenantId);

    /**
     * 版本列表，游标为 {@code version_no DESC}。
     *
     * <p>游标用版本号而不是 {@code created_at}：同一事务里连写两条版本的
     * {@code created_at} 可能完全相同（{@code now()} 在事务内是常量），
     * 用时间做游标会漏项；版本号在记忆内单调唯一，天然不漏不重。
     */
    @Select("""
            <script>
            SELECT * FROM memory_version
             WHERE memory_id = #{memoryId} AND tenant_id = #{tenantId}
            <if test="cursorVersionNo != null">
               AND version_no &lt; #{cursorVersionNo}
            </if>
             ORDER BY version_no DESC
             LIMIT #{limit}
            </script>
            """)
    List<MemoryVersion> pageVersions(@Param("tenantId") Long tenantId,
                                     @Param("memoryId") Long memoryId,
                                     @Param("cursorVersionNo") Integer cursorVersionNo,
                                     @Param("limit") int limit);

    /** 某记忆的版本总数（契约 {@code versionCount}）。 */
    @Select("""
            SELECT COUNT(*) FROM memory_version
             WHERE memory_id = #{memoryId} AND tenant_id = #{tenantId}
            """)
    long countVersions(@Param("memoryId") Long memoryId, @Param("tenantId") Long tenantId);
}
