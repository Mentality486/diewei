package com.diewei.domain.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.agent.entity.AgentPersonaVersion;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 人格历史版本 Mapper（只追加，无 update / delete）。
 *
 * <p>刻意不提供 {@code updateById} / {@code deleteById} 的封装：库上
 * {@code trg_agent_persona_version_append_only}（V5:355）会拒绝一切 UPDATE/DELETE，
 * 但那是最后一道闸。让代码里根本查不到「改历史」的方法，比靠运行期报错更早生效。
 */
@Mapper
public interface AgentPersonaVersionMapper extends BaseMapper<AgentPersonaVersion> {

    /** 当前最大版本号，用于生成下一个版本。没有版本时返回 null。 */
    @Select("""
            SELECT max(version_no) FROM agent_persona_version
            WHERE agent_id = #{agentId} AND tenant_id = #{tenantId}
            """)
    Integer maxVersionNo(@Param("agentId") Long agentId, @Param("tenantId") Long tenantId);

    /**
     * 按版本号倒序做游标分页。
     *
     * <p>游标用 {@code version_no} 而不是 {@code created_at}：版本号单调且唯一
     * （{@code ux_persona_version_no}），不会出现「同一毫秒两个版本导致翻页重复/漏项」。
     * 契约 {@code PersonaVersionList} 只有 {@code nextCursor} 与 {@code hasMore}，
     * 不返回总数——用 {@code OFFSET} 分页在版本攒到几百条后会越来越慢，而游标恒定开销。
     *
     * @param cursorVersionNo 上一页最后一条的版本号；首页传 null
     * @param pageSize        多取一条用于判断 {@code hasMore}（传 limit+1）
     */
    @Select("""
            <script>
            SELECT * FROM agent_persona_version
            WHERE agent_id = #{agentId}
              AND tenant_id = #{tenantId}
            <if test="cursorVersionNo != null">
              AND version_no &lt; #{cursorVersionNo}
            </if>
            ORDER BY version_no DESC
            LIMIT #{pageSize}
            </script>
            """)
    List<AgentPersonaVersion> pageVersions(@Param("tenantId") Long tenantId,
                                           @Param("agentId") Long agentId,
                                           @Param("cursorVersionNo") Integer cursorVersionNo,
                                           @Param("pageSize") int pageSize);

    /** 取指定版本（回滚时用）。 */
    @Select("""
            SELECT * FROM agent_persona_version
            WHERE agent_id = #{agentId} AND tenant_id = #{tenantId} AND version_no = #{versionNo}
            """)
    AgentPersonaVersion findVersion(@Param("tenantId") Long tenantId,
                                    @Param("agentId") Long agentId,
                                    @Param("versionNo") Integer versionNo);
}
