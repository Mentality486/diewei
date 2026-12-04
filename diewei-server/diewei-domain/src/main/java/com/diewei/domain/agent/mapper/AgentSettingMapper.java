package com.diewei.domain.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.agent.entity.AgentSetting;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Agent 行为参数 Mapper。
 *
 * <p>创建 Agent 时写默认行（{@code AgentTx.createAgent}），用户改参数走
 * {@link #updateSetting}。模型选择不在这张表，见 {@code agent_model_config}。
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

    /**
     * 局部更新 7 个可调项。
     *
     * <p><b>为什么不用 {@code updateById}</b>：这与第 3 批遗留的
     * {@code avatarMediaId: null} 是同一个坑。MyBatis-Plus 默认
     * {@code NOT_NULL} 策略会跳过 null 字段，于是「清空 {@code extraPrompt}」
     * 永远清不掉；更糟的是当本次没有任何非 null 列时，SQL 会退化成
     * {@code UPDATE agent_setting SET WHERE id = ?} 直接语法错（实测
     * {@code PSQLException: syntax error at or near "WHERE"}）。
     *
     * <p>所以这里与 {@code AgentMapper.updateProfile} 同一写法：每个可空列
     * 配一个显式「清空」开关，{@code updated_at} 无条件进 SET 保证子句非空。
     *
     * <p>条件带 {@code tenant_id}：越权改不动任何行，而不是改完再判。
     * {@code agent_id} 唯一（{@code ux_agent_setting_agent} 是部分唯一索引），
     * 所以一条语句即可，不需要事务。
     *
     * @return 受影响行数；0 表示该 Agent 的设置行不存在（数据被破坏，调用方抛 1202）
     */
    @Update("""
            <script>
            UPDATE agent_setting
            <set>
              <if test="temperature != null">temperature = #{temperature},</if>
              <if test="maxOutputTokens != null">max_output_tokens = #{maxOutputTokens},</if>
              <if test="historyMessageLimit != null">history_message_limit = #{historyMessageLimit},</if>
              <if test="memoryEnabled != null">memory_enabled = #{memoryEnabled},</if>
              <if test="knowledgeEnabled != null">knowledge_enabled = #{knowledgeEnabled},</if>
              <if test="autoTtsEnabled != null">auto_tts_enabled = #{autoTtsEnabled},</if>
              <if test="extraPrompt != null">extra_prompt = #{extraPrompt},</if>
              <if test="clearExtraPrompt">extra_prompt = NULL,</if>
              updated_at = #{now}
            </set>
            WHERE agent_id = #{agentId}
              AND tenant_id = #{tenantId}
              AND deleted_at IS NULL
            </script>
            """)
    int updateSetting(@Param("tenantId") Long tenantId,
                      @Param("agentId") Long agentId,
                      @Param("temperature") BigDecimal temperature,
                      @Param("maxOutputTokens") Integer maxOutputTokens,
                      @Param("historyMessageLimit") Integer historyMessageLimit,
                      @Param("memoryEnabled") Boolean memoryEnabled,
                      @Param("knowledgeEnabled") Boolean knowledgeEnabled,
                      @Param("autoTtsEnabled") Boolean autoTtsEnabled,
                      @Param("extraPrompt") String extraPrompt,
                      @Param("clearExtraPrompt") boolean clearExtraPrompt,
                      @Param("now") Instant now);
}
