package com.diewei.domain.agent.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Agent 模型配置（{@code agent_model_config}，V4__model_media_channel_billing.sql:128）。
 *
 * <p>一个 Agent 可以有多个 {@code purpose} 的模型配置（CHAT / EMBEDDING / SUMMARY /
 * MEMORY_EXTRACT / ASR / TTS），由 {@code ux_agent_model_purpose} 保证每用途唯一。
 *
 * <p>{@code ck_agent_model_byok} 要求：{@code PLATFORM} 模式必须
 * {@code user_api_key_id IS NULL}，{@code BYOK} 模式必须非空。这条约束的价值是
 * 防止「配了 BYOK 但键没写」这种半成品落库——那种行在运行期会让计费算错，
 * 因为账单要判断「这次调用花的是谁的钱」。
 */
@Getter
@Setter
@TableName("agent_model_config")
public class AgentModelConfig {

    public static final String PURPOSE_CHAT = "CHAT";

    /** 记忆抽取。走对话模型（库里没有这个 model_type），见 ModelRouteResolver#modelTypeOfPurpose。 */
    public static final String PURPOSE_MEMORY_EXTRACT = "MEMORY_EXTRACT";

    /** 会话摘要。同样走对话模型。 */
    public static final String PURPOSE_SUMMARY = "SUMMARY";

    /** 向量化。 */
    public static final String PURPOSE_EMBEDDING = "EMBEDDING";

    /** 语音转文字。 */
    public static final String PURPOSE_ASR = "ASR";

    /** 文字转语音。 */
    public static final String PURPOSE_TTS = "TTS";

    public static final String CREDENTIAL_PLATFORM = "PLATFORM";

    public static final String CREDENTIAL_BYOK = "BYOK";

    @TableId
    private Long id;

    private Long tenantId;

    private Long agentId;

    /** CHAT / EMBEDDING / SUMMARY / MEMORY_EXTRACT / ASR / TTS。 */
    private String purpose;

    private Long modelId;

    private String credentialMode;

    private Long userApiKeyId;

    private BigDecimal temperature;

    private Integer maxOutputTokens;

    private Long fallbackModelId;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否走用户自己的 API Key。 */
    public boolean isByok() {
        return CREDENTIAL_BYOK.equals(credentialMode);
    }
}
