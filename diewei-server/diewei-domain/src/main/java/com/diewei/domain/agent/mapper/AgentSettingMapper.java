package com.diewei.domain.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.agent.entity.AgentSetting;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * Agent 行为参数 Mapper。
 *
 * <p>本批只写默认行与读它；「用户改温度/历史条数」的端点在阶段 6 后续批
 * （契约把它放在 Agent 设置类端点里，不在本批的 11 个端点内）。
 */
@Mapper
public interface AgentSettingMapper extends BaseMapper<AgentSetting> {

    @Select("""
            SELECT * FROM agent_setting
            WHERE agent_id = #{agentId}
              AND tenant_id = #{tenantId}
              AND deleted_at IS NULL
            """)
    AgentSetting findByAgentId(@Param("agentId") Long agentId, @Param("tenantId") Long tenantId);
}
