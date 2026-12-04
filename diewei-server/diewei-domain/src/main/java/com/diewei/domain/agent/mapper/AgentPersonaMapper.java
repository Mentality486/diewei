package com.diewei.domain.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.agent.entity.AgentPersona;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

/**
 * 当前人格 Mapper。
 *
 * <p>只有「读当前」与「写当前」两种操作——历史版本走
 * {@link AgentPersonaVersionMapper}。这个拆分让改人格的事务变短：
 * 只锁 {@code agent_persona} 一行，不碰追加型的版本表。
 */
@Mapper
public interface AgentPersonaMapper extends BaseMapper<AgentPersona> {

    @Select("""
            SELECT * FROM agent_persona
            WHERE agent_id = #{agentId}
              AND tenant_id = #{tenantId}
              AND deleted_at IS NULL
            """)
    AgentPersona findByAgentId(@Param("agentId") Long agentId, @Param("tenantId") Long tenantId);

    /**
     * 乐观锁式更新当前人格。
     *
     * <p>{@code AND version_no = #{expectedVersion}} 是并发闸门：两个客户端同时基于
     * v3 提交，只有一个能把 version_no 推到 4，另一个拿到 0 行更新，调用方据此抛
     * 1204 {@code PERSONA_VERSION_CONFLICT}。用显式 WHERE 而不是 MyBatis-Plus 的
     * {@code @Version} 插件，因为插件只在 {@code updateById} 路径生效。
     */
    @Update("""
            UPDATE agent_persona
            SET identity_text = #{identityText},
                personality_traits = #{personalityTraits},
                background_story = #{backgroundStory},
                speaking_style = #{speakingStyle},
                behavior_rules = #{behaviorRules},
                greeting_text = #{greetingText},
                is_user_edited = #{isUserEdited},
                version_no = version_no + 1,
                updated_at = #{now}
            WHERE agent_id = #{agentId}
              AND tenant_id = #{tenantId}
              AND version_no = #{expectedVersion}
              AND deleted_at IS NULL
            """)
    int updateCurrent(@Param("agentId") Long agentId,
                      @Param("tenantId") Long tenantId,
                      @Param("expectedVersion") int expectedVersion,
                      @Param("identityText") String identityText,
                      @Param("personalityTraits") String personalityTraits,
                      @Param("backgroundStory") String backgroundStory,
                      @Param("speakingStyle") String speakingStyle,
                      @Param("behaviorRules") String behaviorRules,
                      @Param("greetingText") String greetingText,
                      @Param("isUserEdited") boolean isUserEdited,
                      @Param("now") Instant now);
}
