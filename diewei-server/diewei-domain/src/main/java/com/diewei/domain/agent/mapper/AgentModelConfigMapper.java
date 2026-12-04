package com.diewei.domain.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.agent.entity.AgentModelConfig;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * Agent 模型配置 Mapper。
 *
 * <p>本批只读：{@code AgentDto.modelCode} 要显示「这个 Agent 现在用哪个模型」。
 * 写路径（换模型、配 BYOK）属于模型管理批次。
 */
@Mapper
public interface AgentModelConfigMapper extends BaseMapper<AgentModelConfig> {

    @Select("""
            SELECT * FROM agent_model_config
            WHERE agent_id = #{agentId}
              AND tenant_id = #{tenantId}
              AND purpose = #{purpose}
              AND deleted_at IS NULL
            """)
    AgentModelConfig findByPurpose(@Param("tenantId") Long tenantId,
                                   @Param("agentId") Long agentId,
                                   @Param("purpose") String purpose);
}
