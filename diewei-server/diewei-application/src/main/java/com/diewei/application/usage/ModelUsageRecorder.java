package com.diewei.application.usage;

import com.diewei.common.api.RequestIdHolder;
import com.diewei.domain.system.entity.ModelUsage;
import com.diewei.domain.system.mapper.ModelUsageMapper;
import com.diewei.gateway.provider.ChatChunk;
import com.diewei.gateway.route.ModelRoute;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * 模型用量记账（D-091）。
 *
 * <p><b>为什么必须有这个类</b>：第 5 批接上真实上游之后，每次调用都在花平台的
 * 钱或用户自己的钱，但 {@code model_usage} 一行都没写进过——成本完全不可见。
 * 契约里 {@code GET /usage/*} 也就永远是空数据（那是第 8 批的接口，但没有数据
 * 它连冒烟都过不了）。
 *
 * <p><b>记账主体怎么定</b>（用户 m12958 的原话：「谁的备用模型区分清楚不就知道
 * 记给用户还是平台了」）：看 {@code credentialMode}——
 * <ul>
 *   <li>{@code PLATFORM}：用的是平台 Key 或平台下发的模型，成本记平台，用户只是
 *       被扣了 token 额度（{@code quota_transaction} 那条线），不在这里再算钱。</li>
 *   <li>{@code BYOK}：用的是用户自己的 Key，钱是用户直接付给供应商的，平台这边
 *       只记用量不记金额（{@code amount} 留 0），用于给用户看「你这个月花了多少」。</li>
 * </ul>
 * 备用模型（{@code agent_model_config.fallback_model_id}）走同一条规则：
 * 它<b>沿用它替代的那个用途的凭据模式</b>——主模型是 BYOK，备用模型也是拿用户的
 * Key 调的（{@code ModelRouteResolver} 在 BYOK 分支里解出的是用户 Key），
 * 所以 {@code credentialMode} 天然就是 BYOK，不需要单独判断「这是不是备用模型」。
 *
 * <p><b>失败也要记</b>：上游 4xx/5xx、超时、熔断同样消耗了请求（有的供应商按
 * 请求计费），不记就形成成本黑洞，而「这个模型到底有多不稳定」也再没有数据可查。
 *
 * <p><b>不抛异常</b>：记账是旁路。写失败只 log.error——把一个已经成功的对话
 * 因为「统计表插入失败」而回滚成 500，是拿主链路赌统计。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ModelUsageRecorder {

    /** 契约里没有「平台代付」这个模式名，库上就是这两个值（{@code ck_model_usage_credential}）。 */
    public static final String MODE_PLATFORM = ModelUsage.CREDENTIAL_PLATFORM;
    public static final String MODE_BYOK = ModelUsage.CREDENTIAL_BYOK;

    private final ModelUsageMapper usageMapper;

    /**
     * 记一次对话类调用。
     *
     * @param purpose       用途（{@code CHAT} / {@code SUMMARY} / {@code MEMORY_EXTRACT} / …）
     * @param credentialMode {@link #MODE_PLATFORM} 或 {@link #MODE_BYOK}
     * @param usage         上游回来的用量；可能为 {@code null}（上游没给 usage）
     * @param estimated     用量是否为估算值（上游没给 usage 时我们按字符数估）
     */
    public void record(Long tenantId, Long userId, Long agentId, Long conversationId, Long messageId,
                       ModelRoute route, String purpose, String credentialMode,
                       ChatChunk.Usage usage, boolean estimated, Integer latencyMs,
                       boolean success, String errorCode) {
        if (tenantId == null || userId == null) {
            // model_usage 的 tenant_id/user_id 都是 NOT NULL（V4:194-195）。
            // 拿不到归属就不写——写 0 会撞 ck_model_usage_anonymized 的语义
            //（那个约束要求脱敏后 tenant_id=0 AND user_id=0，是给注销脱敏用的），
            // 于是「一行脏数据」变成「一次插入失败」，不如直接跳过并留证据。
            log.warn("模型用量缺少归属，跳过记账 tenantId={} userId={} purpose={}",
                    tenantId, userId, purpose);
            return;
        }
        ModelUsage row = new ModelUsage();
        row.setTenantId(tenantId);
        row.setUserId(userId);
        row.setAgentId(agentId);
        row.setConversationId(conversationId);
        row.setMessageId(messageId);
        row.setModelId(route == null ? null : route.modelId());
        row.setPurpose(purpose);
        row.setCredentialMode(credentialMode == null ? MODE_PLATFORM : credentialMode);
        int prompt = usage == null ? 0 : Math.max(0, usage.inputTokens());
        int completion = usage == null ? 0 : Math.max(0, usage.outputTokens());
        row.setPromptTokens(prompt);
        row.setCompletionTokens(completion);
        row.setTotalTokens(prompt + completion);
        row.setUsageEstimated(estimated);
        row.setLatencyMs(latencyMs);
        row.setStatus(success ? ModelUsage.STATUS_SUCCESS : ModelUsage.STATUS_FAILED);
        row.setErrorCode(errorCode);
        row.setRequestId(blankToNull(RequestIdHolder.current()));
        // 金额：平台成本价要按 model_definition 的单价算，但那张表的单价是「每 1k token
        // 的参考价」而不是结算价（V6 种子里 deepseek-chat 写的是 0.001/0.002）。
        // 本批只记用量不记金额（第 8 批做订阅计费时再补），留 0 比记一个错数好——
        // 错数会被直接拿去给用户看账单。
        row.setAmount(BigDecimal.ZERO);
        try {
            usageMapper.insert(row);
        } catch (RuntimeException e) {
            log.error("写模型用量失败 tenantId={} modelId={} purpose={}：{}",
                    tenantId, row.getModelId(), purpose, e.getMessage(), e);
        }
    }

    /** 人格生成专用：无 Agent、无会话、无消息，纯粹的平台成本。 */
    public void recordPersonaGenerate(Long tenantId, Long userId, ModelRoute route,
                                      ChatChunk.Usage usage, Integer latencyMs,
                                      boolean success, String errorCode) {
        // purpose 用 MEMORY_EXTRACT？不对——那是记忆抽取。这里没有专门的 PERSONA_GENERATE，
        // 而 ck_model_usage_purpose 只有 CHAT/EMBEDDING/SUMMARY/MEMORY_EXTRACT/ASR/TTS 六值。
        // 人格生成是一次「没有会话承载的对话」，记 CHAT 并在 error_code 之外靠
        // conversation_id/message_id 为 null 区分，是六值约束下最不失真的选择。
        record(tenantId, userId, null, null, null, route, "CHAT", MODE_PLATFORM,
                usage, usage == null, latencyMs, success, errorCode);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
