package com.diewei.application.persona;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.application.chat.ModelRouteResolver;
import com.diewei.application.usage.ModelUsageRecorder;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.gateway.ModelGateway;
import com.diewei.gateway.error.ModelUpstreamException;
import com.diewei.gateway.provider.ChatChunk;
import com.diewei.gateway.provider.ChatStream;
import com.diewei.gateway.provider.ModelProviderAdapter;
import com.diewei.gateway.route.ModelRoute;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 引导式人格生成（契约 {@code POST /api/v1/personas/generate}）。
 *
 * <p><b>为什么单独一个服务而不是塞进 {@code AgentService}</b>：本接口
 * <b>不需要 Agent</b>——草稿只存在客户端，生成过程纯计算（阶段 3 的决定：
 * {@code agent_draft} 表不落库，D-046）。它的输入是问卷答案，输出是人格 JSON 片段，
 * 与「某个 Agent 的当前人格」没有任何关系；塞进去会让「改人格」与「生成人格」
 * 共用一套越权校验，而后者根本不该有越权这一说。
 *
 * <p><b>不经过 ContextBuilder</b>（契约原文）：人格生成不该把已有记忆注入进去，
 * 否则「重新生成人格」会不断把旧人格的结论喂回模型，越改越钻牛角尖。
 *
 * <p><b>不扣用户额度</b>（契约原文）：这是平台能力（引导式建档是开箱体验的一环），
 * 计入平台成本。记账走 {@code model_usage} 且 {@code credential_mode=PLATFORM}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PersonaGenerateService {

    /** 生成用的独立 Prompt（不读 {@code ChatService.BASE_RULES}，避免两处红线漂移）。 */
    private static final String SYSTEM_PROMPT = """
            你是「迭未」的人格档案整理助手。用户刚回答了一组问卷，你要把这些回答
            整理成一份结构化的人格档案。

            输出要求：
            1. 只输出一个 JSON 对象，不要 Markdown 代码块、不要任何解释性文字。
            2. 字段固定为：identityText（string，100~300 字，第一人称描述「我是谁」）、
               personalityTraits（string 数组，3~6 个性格关键词）、
               behaviorRules（string 数组，3~6 条行为准则）、
               backgroundStory（string，150~400 字，第二人称描述的来历）、
               speakingStyle（string，50~200 字，说话风格）、
               greetingText（string，30~80 字，初次见面时的开场白）。
            3. 全部用中文，语气自然，不要堆砌形容词，不要写成产品说明。
            4. 用户没提到的信息不要编造具体事实（年龄、职业、地名一律回避），
               可以写成倾向性的描述。
            5. 不使用「最强大脑」「碾压」这类夸大措辞，不设定等级、亲密度等游戏化概念。
            """;

    /** 单次生成最多允许的输出长度（人格 JSON 大约 600 字，留 4 倍余量）。 */
    private static final int MAX_TOKENS = 2048;
    /** 生成温度：需要一点发挥，但不该离谱到句式重复。 */
    private static final double TEMPERATURE = 0.80;
    /** 问卷答案条数上限（防止一段超长文本被当成 500 个问题）。 */
    private static final int MAX_ANSWERS = 30;
    /** 心跳间隔（15 秒）：与对话流一致，见循环里的注释。 */
    private static final long HEARTBEAT_INTERVAL_NANOS = 15_000L * 1_000_000L;

    private final ModelRouteResolver routeResolver;
    private final ModelGateway modelGateway;
    private final ModelUsageRecorder usageRecorder;

    /**
     * 流式事件出口。与 {@code ChatStreamService.EventSink} 形状相同但<b>不共用</b>：
     * 那个接口带 {@code event(long id, ...)}（要算 SSE id 供续传），人格生成没有续传语义。
     */
    public interface Sink {
        /** 事件（{@code name} 为 {@code meta} / {@code delta} / {@code usage} / {@code done}）。 */
        void event(String name, Object data);

        /** SSE 注释行（心跳），浏览器不会把它派发给业务回调。 */
        void comment(String text);

        /** 正常结束。 */
        void complete();

        /** 异常结束（已尽量发过 error 事件）。 */
        void error(Throwable error);
    }

    /**
     * 生成并流式下发。
     *
     * <p>事件序列（契约固定）：{@code meta} → {@code delta}* → （{@code usage}）→ {@code done}；
     * 失败时 {@code meta} → {@code error}。
     *
     * <p>失败不抛给调用方：SSE 一旦开流，HTTP 状态码已经发出去了（200），
     * 再抛异常只会让客户端收到一个断掉的流，「为什么断」无从得知。所以错误走
     * {@code error} 事件（带 code 与 message）。
     */
    public void generate(Long tenantId, Long userId, String styleHint, String modelCode,
                         List<Map.Entry<String, String>> answers, Sink sink) {
        if (answers == null || answers.isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "answers 不能为空");
        }
        if (answers.size() > MAX_ANSWERS) {
            throw new BizException(ErrorCode.INVALID_PARAM, "answers 最多 " + MAX_ANSWERS + " 条");
        }

        ModelRoute route;
        try {
            // agentId 传 null：本接口无 Agent 依赖。resolveForPurpose 里
            // findByPurpose(tenantId, null, ...) 会天然查不到行（SQL 里 agent_id = null 恒假），
            // 于是走「按 code 找平台模型 → 平台默认 CHAT 模型」这条路，正是我们要的。
            route = routeResolver.resolveForPurpose(tenantId, userId, null,
                    AgentModelConfig.PURPOSE_CHAT, modelCode);
        } catch (BizException e) {
            sink.event("error", Map.of("code", e.errorCode().code(), "message", e.displayMessage()));
            sink.complete();
            return;
        }

        String prompt = buildPrompt(styleHint, answers);
        ModelProviderAdapter.ChatRequest request = new ModelProviderAdapter.ChatRequest(
                route.upstreamName(),
                List.of(new ModelProviderAdapter.GatewayMessage(
                                ModelProviderAdapter.MessageRole.SYSTEM, SYSTEM_PROMPT),
                        new ModelProviderAdapter.GatewayMessage(
                                ModelProviderAdapter.MessageRole.USER, prompt)),
                TEMPERATURE, MAX_TOKENS, true, Map.of());

        sink.event("meta", personaMeta(route));

        StringBuilder collected = new StringBuilder();
        ChatChunk.Usage usage = null;
        String finishReason = "stop";
        String failureCode = null;
        String failureMessage = null;
        long startedAt = System.nanoTime();
        long lastHeartbeat = startedAt;

        try (ChatStream stream = modelGateway.stream(route, request)) {
            ChatChunk chunk;
            while ((chunk = stream.next()) != null) {
                if (chunk.hasDelta()) {
                    collected.append(chunk.delta());
                    sink.event("delta", Map.of("text", chunk.delta()));
                }
                if (chunk.usage() != null) {
                    usage = chunk.usage();
                }
                if (chunk.finishReason() != null) {
                    finishReason = chunk.finishReason();
                }
                // 心跳：人格生成的首字延迟可能十几秒，中间没有任何事件。
                // Nginx / 企业代理默认 60 秒断空闲连接，SSE 注释行是唯一不会
                // 被 EventSource 派发给业务回调、又能喂饱连接的方式。
                long now = System.nanoTime();
                if (now - lastHeartbeat >= HEARTBEAT_INTERVAL_NANOS) {
                    lastHeartbeat = now;
                    sink.comment("keepalive");
                }
            }
        } catch (ModelUpstreamException e) {
            failureCode = e.errorCode().code();
            failureMessage = e.getMessage();
        } catch (RuntimeException e) {
            failureCode = ErrorCode.INTERNAL_ERROR.code();
            failureMessage = "生成过程出错，请稍后重试";
            log.error("人格生成异常 tenantId={} model={}：{}", tenantId, route.modelCode(), e.getMessage(), e);
        }

        int latencyMs = (int) ((System.nanoTime() - startedAt) / 1_000_000L);
        String text = collected.toString();

        // 记账：无论成功失败都要记（失败也消耗了上游算力，不记就等于成本黑洞）。
        // 平台成本口径：credential_mode=PLATFORM。
        usageRecorder.recordPersonaGenerate(tenantId, userId, route,
                usage, latencyMs, failureCode == null, failureCode);

        if (failureCode != null) {
            sink.event("error", Map.of("code", failureCode, "message", failureMessage == null ? "" : failureMessage));
            sink.complete();
            return;
        }
        if (usage != null) {
            sink.event("usage", Map.of("promptTokens", usage.inputTokens(),
                    "completionTokens", usage.outputTokens()));
        }
        Map<String, Object> done = new LinkedHashMap<>();
        done.put("finishReason", finishReason);
        // 契约 desc 说「流式返回结构化人格 JSON 片段」：片段由客户端累加，
        // 这里额外回一份完整文本，省掉客户端在多设备/重试时自己拼字符串的麻烦。
        done.put("personaJson", text);
        sink.event("done", done);
        sink.complete();
    }

    /** meta 事件：告诉前端这次用的是哪个模型、上下文多长（前端要据此决定是否提示「已切换」）。 */
    private Map<String, Object> personaMeta(ModelRoute route) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("modelCode", route.modelCode());
        meta.put("phase", "PERSONA_GENERATE");
        return meta;
    }

    /**
     * 把问卷答案拼成一段提示。
     *
     * <p>用「问题键 + 回答」的朴素列表，不加编号以外的修饰：模型更容易照抄用户的
     * 原话，而不是把它改写成通顺的句子后丢掉细节。
     */
    private String buildPrompt(String styleHint, List<Map.Entry<String, String>> answers) {
        StringBuilder sb = new StringBuilder();
        sb.append("用户的问卷回答如下：\n\n");
        int index = 1;
        for (Map.Entry<String, String> entry : answers) {
            sb.append(index++).append(". ").append(entry.getKey()).append("：").append(entry.getValue()).append('\n');
        }
        if (styleHint != null && !styleHint.isBlank()) {
            sb.append("\n额外风格要求（在保持字段结构的前提下尽量体现）：").append(styleHint.trim()).append('\n');
        }
        sb.append("\n现在请按系统提示的字段要求输出 JSON 对象。");
        return sb.toString();
    }

    /** 把契约的 answer 列表转成有序键值对（保持前端提交顺序）。 */
    public static List<Map.Entry<String, String>> pairs(List<PersonaAnswer> answers) {
        List<Map.Entry<String, String>> out = new ArrayList<>(answers.size());
        for (PersonaAnswer answer : answers) {
            out.add(Map.entry(answer.questionKey(), answer.answer()));
        }
        return out;
    }

    /** 问卷的一条答案（与 api 层 DTO 形状一致，避免应用层依赖 api 包）。 */
    public record PersonaAnswer(String questionKey, String answer) {
    }
}
