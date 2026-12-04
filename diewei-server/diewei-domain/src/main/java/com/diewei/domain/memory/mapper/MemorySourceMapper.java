package com.diewei.domain.memory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.memory.entity.MemorySource;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/** 记忆来源快照访问。 */
@Mapper
public interface MemorySourceMapper extends BaseMapper<MemorySource> {

    /**
     * 取一条记忆的来源（契约 {@code GET /memories/{id}} 里的 {@code source}）。
     *
     * <p>一条记忆理论上只有一个来源，但历史上可能被多次强化（每次强化都追加一条来源），
     * 所以取最新的那条而不是 {@code LIMIT 1} 不带 ORDER。
     */
    @Select("""
            SELECT * FROM memory_source
             WHERE memory_id = #{memoryId} AND tenant_id = #{tenantId} AND deleted_at IS NULL
             ORDER BY id DESC
             LIMIT 1
            """)
    MemorySource findLatest(@Param("memoryId") Long memoryId, @Param("tenantId") Long tenantId);

    /**
     * 取一批记忆的「原话摘录」，供待确认列表里的「因为你说过这句话」。
     *
     * <p>批量取而不是 N+1：待确认列表最多 50 条，逐条查会把列表接口打成 50 次往返。
     * 集合为空时调用方必须短路（{@code IN ()} 是 PG 语法错）。
     */
    @Select("""
            <script>
            SELECT * FROM memory_source
             WHERE tenant_id = #{tenantId} AND deleted_at IS NULL AND memory_id IN
            <foreach collection="memoryIds" item="id" open="(" separator="," close=")">#{id}</foreach>
             ORDER BY id DESC
            </script>
            """)
    List<MemorySource> listByMemories(@Param("tenantId") Long tenantId,
                                      @Param("memoryIds") List<Long> memoryIds);

    /**
     * 软删一批记忆的来源行（删除任务用）。
     *
     * <p>契约 {@code DELETE /memories/{id}} 写的是「软删记忆 + 来源 + 向量」。
     * 来源行上有 {@code ON DELETE CASCADE}，但那只在<b>物理</b>删记忆时生效；
     * 这里是软删，必须显式清，否则 {@code GET /memories/{id}} 会返回
     * 一条来源指向已删记忆的孤儿记录。
     *
     * <p>集合为空时调用方必须短路（{@code IN ()} 是 PG 语法错）。
     */
    @Update("""
            <script>
            UPDATE memory_source SET deleted_at = now()
             WHERE tenant_id = #{tenantId} AND deleted_at IS NULL AND memory_id IN
            <foreach collection="memoryIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int softDeleteByMemories(@Param("tenantId") Long tenantId,
                             @Param("memoryIds") List<Long> memoryIds);
}
