package com.diewei.gateway.provider;

import com.diewei.gateway.route.ModelRoute;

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
 *
 * <p><b>为什么入参是 {@link ModelRoute} 而不是「凭据 + 地址」两个散参数</b>（D-078）：
 * 真实上游的差异不止是 Key 和 Base URL——还有协议路径（{@code /chat/completions}
 * vs {@code /messages}）、超时、认证头位置、是否支持流式、私有请求头。
 * 这些都属于「部署语义」，一起由 {@code model_provider} 表给出。
 * 拆成散参数会让每加一个差异就要改一次接口签名。
 */
public interface ModelProviderAdapter {

    /** 该适配器覆盖的 Provider 协议类型。 */
    ProviderProtocol protocol();

    /**
     * 发起流式对话。
     *
     * <p>实现必须：①不吞异常；②在 {@link ChatStream#close()} 中释放连接；
     * ③上游超时映射 {@code 1603}、上游 4xx/5xx 映射 {@code 1606}
     * （例外：401/403 → {@code 1601}，402 → {@code 1602}，429 → {@code 1607}，
     * 404 模型不存在 → {@code 1604}；见 D-048 与 D-079）。
     *
     * @param route   路由（含明文密钥，仅存活于本次调用）
     * @param request 归一化后的请求
     * @return 可迭代的流（调用方负责 close）
     */
    ChatStream stream(ModelRoute route, ChatRequest request);

    /**
     * 非流式对话（用于摘要、记忆提取等不需要逐字输出的场景）。
     *
     * @param route   路由
     * @param request 请求
     * @return 完整结果
     */
    ChatCompletion complete(ModelRoute route, ChatRequest request);

    /**
     * 向量化。
     *
     * @param route   路由
     * @param request 文本列表与模型名
     * @return 向量结果
     */
    EmbeddingResult embed(ModelRoute route, EmbeddingRequest request);

    /**
     * 探活：用于「测试连接」按钮（A-40）。
     *
     * <p><b>为什么这里只要凭据、不要路由</b>：验一把钥匙只关「这个 Key 能不能连通
     * 这个地址」，与用哪个模型无关。BYOK 页面上用户还没选模型就要测连通性，
     * 硬塞一个 {@code ModelRoute} 会逼调用方伪造模型字段。
     *
     * @param credential 待验证凭据
     * @return 探活结果
     */
    CapabilityProbe probe(ProviderCredential credential);

    // ==================== 值对象 ====================

    /** Provider 协议类型。与 {@code model_provider.protocol} 的 CHECK 约束一致。 */
    enum ProviderProtocol {
        /** OpenAI 及其兼容层（国内多数厂商、本地中转网关）。 */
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
     * <p><b>为什么带 {@code imageUrls} 而不是让调用方自己拼多模态 content</b>：
     * OpenAI 兼容协议里带图消息的 {@code content} 是一个数组
     * （{@code [{"type":"text",...},{"type":"image_url","image_url":{"url":...}}]}），
     * 而 Anthropic / Gemini 的结构完全不同。把「消息里有一张图」这件事表达在
     * 归一化模型上，由各适配器自己翻译，才是这一层存在的意义；否则每个调用方
     * 都要写一份 OpenAI 的 JSON 结构，换协议就得全改。
     *
     * <p><b>图片走 URL 而不是 base64</b>：对象存储的预签名 URL 上游能直接拉，
     * 而 base64 会让请求体膨胀 4/3 且把整个图片读进 Java 堆——10MB 图在
     * 2GB 容器里并发几个请求就 OOM。预签名 GET 有效期 10 分钟，足够一次调用。
     *
     * @param role      角色
     * @param content   正文（带图消息里是文本部分，可为空串）
     * @param imageUrls 图片地址（预签名 URL 或公网地址），无图时为空列表
     */
    record GatewayMessage(MessageRole role, String content, List<String> imageUrls) {

        /** 规范化：{@code imageUrls} 为 null 时置空列表。 */
        public GatewayMessage {
            imageUrls = imageUrls == null ? List.of() : List.copyOf(imageUrls);
        }

        /** 纯文本消息（绝大多数调用方用这个）。 */
        public GatewayMessage(MessageRole role, String content) {
            this(role, content, List.of());
        }

        /** 是否带图。 */
        public boolean hasImages() {
            return !imageUrls.isEmpty();
        }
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
     * <p>{@code status} 直接对应契约 {@code ApiKeyTestResult.status}
     * （{@code VERIFIED}/{@code INVALID}/{@code UNREACHABLE}），
     * 不用「ok 布尔 + 猜 message」来表达——后者会让上层只能靠字符串匹配分派。
     *
     * @param status    结论
     * @param latencyMs 往返耗时（毫秒）
     * @param models    上游可见的模型名（探活成功时非空，便于前端展示「这把钥匙能用哪些模型」）
     * @param message   失败原因（<b>不含密钥本身</b>）
     */
    record CapabilityProbe(ProbeStatus status, long latencyMs, List<String> models, String message) {

        /** 探活结论。 */
        public enum ProbeStatus {
            /** 连通且鉴权通过。 */
            VERIFIED,
            /** 鉴权失败（401/403），<b>钥匙本身不对</b>。 */
            INVALID,
            /** 网络不通、超时、5xx——钥匙可能是好的，环境有问题，<b>不应把状态改成 INVALID</b>。 */
            UNREACHABLE
        }

        public CapabilityProbe {
            models = models == null ? List.of() : List.copyOf(models);
        }

        /** 是否成功。 */
        public boolean ok() {
            return status == ProbeStatus.VERIFIED;
        }
    }
}
