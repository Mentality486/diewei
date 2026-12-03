package com.diewei.gateway.provider;

import java.util.List;
import java.util.Map;

/**
 * 模型 Provider 适配器。所有厂商差异只允许出现在实现类里（MODULE_DESIGN §5.1）。
 *
 * <p><b>为什么不给适配器传「模型能力」自己去猜</b>：模型名里的信息不足以判断是否支持流式、
 * 视觉、工具调用，猜错的后果是线上直接失败。能力由 {@code application} 查
 * {@code model_capability} 表后传入。
 *
 * <p><b>为什么 {@code stream} 返回 {@link ChatStream} 而不是 {@code Flux}</b>：
 * 项目用 Spring MVC 阻塞模型（TECH_STACK_DECISION §2.4），引入 Reactor 类型会把
 * 响应式语义漏进上层，最终逼着整条链路改成响应式。
 */
public interface ModelProviderAdapter {

    /** 该适配器覆盖的 Provider 协议类型。 */
    ProviderProtocol protocol();

    /**
     * 发起流式对话。
     *
     * <p>实现必须：①不吞异常；②在 {@link ChatStream#close()} 中释放连接；
     * ③上游超时映射 {@code 1603}、上游返回错误映射 {@code 1606}（D-048）。
     *
     * @param request    归一化后的请求
     * @param credential 解密后的凭据
     * @return 可迭代的流（调用方负责 close）
     */
    ChatStream stream(ChatRequest request, ProviderCredential credential);

    /**
     * 非流式对话（用于摘要、记忆提取等不需要逐字输出的场景）。
     *
     * @param request    请求
     * @param credential 凭据
     * @return 完整结果
     */
    ChatCompletion complete(ChatRequest request, ProviderCredential credential);

    /**
     * 向量化。
     *
     * @param request    文本列表与模型名
     * @param credential 凭据
     * @return 向量结果
     */
    EmbeddingResult embed(EmbeddingRequest request, ProviderCredential credential);

    /**
     * 探活：用于后台「测试连接」按钮（A-40）。
     *
     * @param credential 待验证凭据
     * @return 探活结果
     */
    CapabilityProbe probe(ProviderCredential credential);

    // ==================== 值对象 ====================

    /** Provider 协议类型。与 {@code model_provider.protocol} 的 CHECK 约束一致。 */
    enum ProviderProtocol {
        /** OpenAI 及其兼容层（国内多数厂商）。 */
        OPENAI,
        /** Anthropic Claude。 */
        ANTHROPIC,
        /** Google Gemini（TBD-01 流式差异待验证）。 */
        GEMINI
    }

    /** 消息角色。 */
    enum MessageRole {
        /** 系统提示。 */
        SYSTEM,
        /** 用户。 */
        USER,
        /** 助手。 */
        ASSISTANT
    }

    /**
     * 单条消息。
     *
     * @param role    角色
     * @param content 正文
     */
    record GatewayMessage(MessageRole role, String content) {
    }

    /**
     * 归一化请求。
     *
     * @param modelName   模型对外名（如 {@code gpt-4o}）
     * @param messages    消息列表，按时间正序
     * @param temperature 采样温度
     * @param maxTokens   输出上限
     * @param stream      是否流式
     * @param extra       厂商私有参数透传（不参与归一化，默认空 map 而非 null）
     */
    record ChatRequest(
            String modelName,
            List<GatewayMessage> messages,
            double temperature,
            int maxTokens,
            boolean stream,
            Map<String, Object> extra
    ) {
        /** 规范化：extra 为 null 时置空 map，避免实现类 NPE。 */
        public ChatRequest {
            extra = extra == null ? Map.of() : Map.copyOf(extra);
            messages = messages == null ? List.of() : List.copyOf(messages);
        }
    }

    /**
     * 非流式结果。
     *
     * @param content      正文
     * @param finishReason 终止原因
     * @param usage        用量
     */
    record ChatCompletion(String content, String finishReason, ChatChunk.Usage usage) {
    }

    /**
     * 向量化请求。
     *
     * @param modelName 嵌入模型名
     * @param inputs    待向量化的文本，顺序与结果一一对应
     */
    record EmbeddingRequest(String modelName, List<String> inputs) {
    }

    /**
     * 向量化结果。
     *
     * @param vectors 向量列表，顺序与 {@code inputs} 一致
     * @param usage   用量
     */
    record EmbeddingResult(List<float[]> vectors, ChatChunk.Usage usage) {
    }

    /**
     * Provider 凭据。
     *
     * <p>{@code apiKey} 只在内存中短暂存在：<b>禁止</b>记日志、禁止进响应体、
     * 禁止进异常 message（后台只展示后 4 位，见 AGENTS §6 后台约定）。
     *
     * @param apiKey  API Key 明文（从加密表解密后）
     * @param baseUrl 自定义 Base URL，{@code null} 表示用该 Provider 默认值
     */
    record ProviderCredential(String apiKey, String baseUrl) {
        /** 安全地打印：绝不输出 apiKey 本身。 */
        @Override
        public String toString() {
            return "ProviderCredential[apiKey=****, baseUrl=" + baseUrl + "]";
        }
    }

    /**
     * 探活结果。
     *
     * @param ok        是否连通
     * @param latencyMs 往返耗时（毫秒）
     * @param message   失败原因（不含密钥本身）
     */
    record CapabilityProbe(boolean ok, long latencyMs, String message) {
    }
}
