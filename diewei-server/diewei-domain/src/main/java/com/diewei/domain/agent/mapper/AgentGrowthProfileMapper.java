package com.diewei.domain.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.agent.entity.AgentGrowthProfile;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 成长档案 Mapper。
 *
 * <p>本批只需要「建 Agent 时写一行」与「读它」。更新（轮次、话题、摘要）由对话与
 * 记忆批次负责，那属于阶段 6 后续批，此处不预埋用不上的更新方法——预埋的空方法
 * 会让人误以为「已经实现」。
 */
@Mapper
public interface AgentGrowthProfileMapper extends BaseMapper<AgentGrowthProfile> {

    @Select("""
            SELECT * FROM agent_growth_profile
            WHERE agent_id = #{agentId}
              AND tenant_id = #{tenantId}
              AND deleted_at IS NULL
            """)
    AgentGrowthProfile findByAgentId(@Param("agentId") Long agentId, @Param("tenantId") Long tenantId);
}
