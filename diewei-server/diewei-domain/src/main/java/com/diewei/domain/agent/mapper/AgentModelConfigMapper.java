package com.diewei.domain.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.agent.entity.AgentModelConfig;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * Agent 模型配置 Mapper。
 *
 * <p>第 3 批只读（{@code AgentDto.modelCode} 要显示「这个 Agent 现在用哪个模型」）；
 * 第 4 批补上写路径（{@code PATCH /agents/{id}/model}、{@code .../model-configs/{purpose}}）。
 *
 * <p>写路径统一用 {@link #upsert} 而不是「先查再 insert 或 updateById」：
 * {@code ux_agent_model_purpose (agent_id, purpose) WHERE deleted_at IS NULL} 是
 * <b>部分唯一索引</b>，先查后插在并发下（两个请求同时发现没有 CHAT 行）
 * 会有一个撞索引抛 {@code DuplicateKeyException} → 500。PG 的
 * {@code ON CONFLICT ... DO UPDATE} 让这件事在一条语句里原子完成。
 *
 * <p>注意 {@code ON CONFLICT} 的冲突目标必须<b>逐字匹配</b>那条件：
 * {@code (agent_id, purpose) WHERE deleted_at IS NULL}。写错（比如漏掉 WHERE）
 * PG 会报 {@code there is no unique or exclusion constraint matching the ON CONFLICT specification}。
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

    /** 列出某 Agent 的全部用途绑定（契约 {@code GET /agents/{id}/model-configs}）。 */
    @Select("""
            SELECT * FROM agent_model_config
            WHERE agent_id = #{agentId}
              AND tenant_id = #{tenantId}
              AND deleted_at IS NULL
            ORDER BY id
            """)
    List<AgentModelConfig> listOfAgent(@Param("tenantId") Long tenantId,
                                       @Param("agentId") Long agentId);

    /**
     * 切换模型：按 {@code (agent_id, purpose)} 写入或只覆盖「切换相关的四列」。
     *
     * <p><b>为什么 DO UPDATE 只写四列</b>：{@code PATCH /agents/{id}/model} 的请求体
     * （{@code ModelSwitchRequest}）只有 {@code modelCode / credentialMode /
     * userApiKeyId / temperature}，没有 {@code maxOutputTokens} 与
     * {@code fallbackModelId}。若把这两列也写进 DO UPDATE，一次「换个模型」
     * 就会把用户之前配的备用模型与输出上限静默清空——客户端看到的响应里
     * 根本没有这两个字段，用户也就无从发现。列不在 SET 里，冲突时保持原值，
     * 插入时取库默认（NULL）。
     *
     * <p>返回 {@code RETURNING id}，不用它判断「是否真实变更」：PG 对
     * {@code DO UPDATE} 是无条件执行 SET 的，值没变也会返回 1 行。
     */
    @Select("""
            INSERT INTO agent_model_config
                (tenant_id, agent_id, purpose, model_id, credential_mode,
                 user_api_key_id, temperature)
            VALUES
                (#{tenantId}, #{agentId}, #{purpose}, #{modelId}, #{credentialMode},
                 #{userApiKeyId}, #{temperature})
            ON CONFLICT (agent_id, purpose) WHERE deleted_at IS NULL DO UPDATE SET
                model_id        = EXCLUDED.model_id,
                credential_mode = EXCLUDED.credential_mode,
                user_api_key_id = EXCLUDED.user_api_key_id,
                temperature     = EXCLUDED.temperature,
                updated_at      = now()
            RETURNING id
            """)
    Long upsertSwitch(@Param("tenantId") Long tenantId,
                      @Param("agentId") Long agentId,
                      @Param("purpose") String purpose,
                      @Param("modelId") Long modelId,
                      @Param("credentialMode") String credentialMode,
                      @Param("userApiKeyId") Long userApiKeyId,
                      @Param("temperature") java.math.BigDecimal temperature);

    /**
     * 把引用了某个用户 Key 的绑定退回平台模式（{@code DELETE /api-keys/{id}}
     * 的连带动作，第 5 批判）。本批只登记 SQL，不暴露端点。
     *
     * <p>{@code ck_agent_model_byok} 不允许 {@code BYOK} 却没有 key，所以
     * 「把 key 置空」必须同时把 {@code credential_mode} 改回 {@code PLATFORM}，
     * 一条语句里做完，不能分两步（中间态会撞 CHECK）。
     */
    @Update("""
            UPDATE agent_model_config
            SET credential_mode = 'PLATFORM',
                user_api_key_id = NULL,
                updated_at = #{now}
            WHERE tenant_id = #{tenantId}
              AND user_api_key_id = #{userApiKeyId}
              AND deleted_at IS NULL
            """)
    int detachApiKey(@Param("tenantId") Long tenantId,
                     @Param("userApiKeyId") Long userApiKeyId,
                     @Param("now") java.time.Instant now);

    /** 该模型被多少个 Agent 用途绑定（删除用户自建模型前要先挡一下）。 */
    @org.apache.ibatis.annotations.Select("""
            SELECT count(*) FROM agent_model_config
            WHERE model_id = #{modelId}
              AND deleted_at IS NULL
            """)
    long countByModelId(@Param("modelId") Long modelId);
}
