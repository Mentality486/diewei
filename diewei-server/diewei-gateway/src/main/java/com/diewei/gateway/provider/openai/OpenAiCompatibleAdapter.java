package com.diewei.gateway.provider.openai;

import com.diewei.common.api.ErrorCode;
import com.diewei.gateway.error.ModelUpstreamException;
import com.diewei.gateway.provider.ChatChunk;
import com.diewei.gateway.provider.ChatStream;
import com.diewei.gateway.provider.ModelProviderAdapter;
import com.diewei.gateway.route.ModelRoute;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * OpenAI 兼容协议适配器（覆盖 DeepSeek / 本地中转 / 各国内厂商的兼容层）。
 *
 * <p><b>为什么协议族叫 {@code OPENAI} 而库里叫 {@code OPENAI_COMPATIBLE}</b>：
 * 库上的枚举取值是数据契约（改它要动 Flyway 迁移），Java 枚举是代码契约
 * （改它要改所有 switch）。两者字面不同是有意的——{@code ENUM_MAPPING}
 * 集中一处转换，避免任何地方写 {@code valueOf} 时踩坑。
 *
 * <p><b>本类只做协议翻译，不做策略</b>：重试、熔断、选路都在上层
 * （{@code DefaultModelGateway}）。这样「换一个供应商」只需新增一个适配器，
 * 而「改重试策略」只改一处。
 *
 * <p><b>关于 {@code reasoning_content}</b>（实测 3425 网关的推理模型）：
 * 部分模型把思考过程放在 {@code message.reasoning_content} / {@code delta.reasoning_content}，
 * 而此时 {@code content} 可能是 {@code null}。若不处理，用户会看到「空回答 + finish_reason=length」。
 * 本项目把思考内容<b>并入正文</b>输出（DIEWEI 不展示思维链开关，且模型对用户是有求必应的服务），
 * 但用量上单独记 {@code cachedTokens} 之外的 reasoning 部分不值得单列，故只并入。
 */
public class OpenAiCompatibleAdapter implements ModelProviderAdapter {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleAdapter.class);

    /** 与 {@code model_provider.protocol} 的库值对应关系（D-085）。 */
    public static final String DB_PROTOCOL_OPENAI_COMPATIBLE = "OPENAI_COMPATIBLE";

    private static final String SSE_DATA_PREFIX = "data:";
    private static final String SSE_DONE = "[DONE]";

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String userAgent;

    public OpenAiCompatibleAdapter(HttpClient httpClient, ObjectMapper objectMapper, String userAgent) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.userAgent = userAgent;
    }

    @Override
    public ProviderProtocol protocol() {
        return ProviderProtocol.OPENAI;
    }

    // ==================== 流式 ====================

    @Override
    public ChatStream stream(ModelRoute route, ChatRequest request) {
        HttpRequest httpRequest = buildChatRequest(route, request, true);
        HttpResponse<InputStream> response;
        try {
            response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
        } catch (HttpTimeoutException e) {
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_TIMEOUT,
                    "流式请求超时（连接/首字节）", 0, null, true, e);
        } catch (ConnectException e) {
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_TIMEOUT,
                    "无法连接上游：" + e.getMessage(), 0, null, true, e);
        } catch (IOException e) {
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_TIMEOUT,
                    "流式请求 IO 失败：" + e.getMessage(), 0, null, true, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_TIMEOUT,
                    "流式请求被中断", 0, null, false, e);
        }

        int status = response.statusCode();
        if (status != 200) {
            // 非 200 一定不是 SSE，把正文读完再关，否则连接池里的流悬着
            String body = readQuietly(response.body());
            throw toUpstreamException(status, body, "流式");
        }

        return new SseChatStream(response.body(), objectMapper);
    }

    // ==================== 非流式 ====================

    @Override
    public ChatCompletion complete(ModelRoute route, ChatRequest request) {
        HttpRequest httpRequest = buildChatRequest(route, request, false);
        HttpResponse<String> response;
        try {
            response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_TIMEOUT,
                    "非流式请求超时", 0, null, true, e);
        } catch (ConnectException e) {
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_TIMEOUT,
                    "无法连接上游：" + e.getMessage(), 0, null, true, e);
        } catch (IOException e) {
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_TIMEOUT,
                    "非流式请求 IO 失败：" + e.getMessage(), 0, null, true, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_TIMEOUT,
                    "非流式请求被中断", 0, null, false, e);
        }

        if (response.statusCode() != 200) {
            throw toUpstreamException(response.statusCode(), response.body(), "非流式");
        }
        return parseCompletion(response.body());
    }

    @Override
    public EmbeddingResult embed(ModelRoute route, EmbeddingRequest request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", route.upstreamName());
        payload.put("input", request.inputs());

        HttpRequest httpRequest = baseRequest(route, "/embeddings", payload);
        HttpResponse<String> response;
        try {
            response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_TIMEOUT,
                    "向量化请求失败：" + e.getMessage(), 0, null, true, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_TIMEOUT,
                    "向量化请求被中断", 0, null, false, e);
        }
        if (response.statusCode() != 200) {
            throw toUpstreamException(response.statusCode(), response.body(), "向量化");
        }
        return parseEmbedding(response.body());
    }

    // ==================== 探活 ====================

    /**
     * 探活打 {@code GET /models}。
     *
     * <p><b>为什么不发一个 1 token 的对话请求</b>：多数供应商对 {@code /models}
     * 免费且不消耗额度，而一次真实推理会花用户的钱——「测试连接」按一下扣 0.01 元
     * 是不可接受的。3425 中转网关也提供 {@code /v1/models}（实测），
     * 且它<b>没有</b> {@code /health}（404），所以 {@code /models} 是通用解。
     */
    @Override
    public CapabilityProbe probe(ProviderCredential credential) {
        long start = System.nanoTime();
        String baseUrl = credential.baseUrl();
        if (baseUrl == null || baseUrl.isBlank()) {
            return new CapabilityProbe(CapabilityProbe.ProbeStatus.UNREACHABLE, 0,
                    List.of(), "未配置 Base URL");
        }
        String url = trimTrailingSlash(baseUrl) + "/models";
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .header("User-Agent", userAgent)
                .GET();
        if (credential.apiKey() != null && !credential.apiKey().isBlank()) {
            b.header("Authorization", "Bearer " + credential.apiKey().trim());
        }

        try {
            HttpResponse<String> resp = httpClient.send(b.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            long ms = elapsedMs(start);
            int status = resp.statusCode();
            if (status == 200) {
                List<String> models = parseModelIds(resp.body());
                return new CapabilityProbe(CapabilityProbe.ProbeStatus.VERIFIED, ms, models,
                        models.isEmpty() ? "连通，但上游未返回模型列表" : "连通");
            }
            if (status == 401 || status == 403) {
                return new CapabilityProbe(CapabilityProbe.ProbeStatus.INVALID, ms, List.of(),
                        "鉴权失败（HTTP " + status + "）");
            }
            // 402/429/5xx 等：钥匙可能没问题，是账户或对方服务的问题
            return new CapabilityProbe(CapabilityProbe.ProbeStatus.UNREACHABLE, ms, List.of(),
                    "上游返回 HTTP " + status);
        } catch (HttpTimeoutException e) {
            return new CapabilityProbe(CapabilityProbe.ProbeStatus.UNREACHABLE, elapsedMs(start),
                    List.of(), "连接超时");
        } catch (IOException e) {
            return new CapabilityProbe(CapabilityProbe.ProbeStatus.UNREACHABLE, elapsedMs(start),
                    List.of(), "网络不可达：" + shortMessage(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new CapabilityProbe(CapabilityProbe.ProbeStatus.UNREACHABLE, elapsedMs(start),
                    List.of(), "探活被中断");
        }
    }

    // ==================== 请求构造 ====================

    private HttpRequest buildChatRequest(ModelRoute route, ChatRequest request, boolean stream) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", route.upstreamName());
        payload.put("messages", toUpstreamMessages(request.messages()));
        payload.put("temperature", clampTemperature(request.temperature()));
        payload.put("max_tokens", request.maxTokens());
        payload.put("stream", stream);
        if (stream) {
            // 拿最后一次 chunk 里的 usage 用于计量；不支持的供应商会忽略这个字段
            payload.put("stream_options", Map.of("include_usage", true));
        }
        // 厂商私有参数透传（不覆盖上面已设的关键字段）
        for (Map.Entry<String, Object> e : request.extra().entrySet()) {
            payload.putIfAbsent(e.getKey(), e.getValue());
        }
        return baseRequest(route, route.apiPath(), payload);
    }

    /**
     * 组装 HTTP 请求（含鉴权头）。
     *
     * <p><b>密钥为空时不发 Authorization 头</b>：3425 这类本地中转网关不需要鉴权，
     * 发一个 {@code Bearer null} 或空串反而会被某些实现当成「提供了错误密钥」而 401。
     */
    private HttpRequest baseRequest(ModelRoute route, String path, Map<String, Object> payload) {
        String url = joinUrl(route.baseUrl(), path);
        String body;
        try {
            body = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_ERROR,
                    "请求体序列化失败", 0, null, false, e);
        }

        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(route.timeoutMs() > 0 ? route.timeoutMs() : 120_000))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("User-Agent", userAgent)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));

        if (route.hasCredential()) {
            switch (route.authType() == null ? "BEARER" : route.authType()) {
                case "HEADER" ->
                    // Anthropic 风格：x-api-key
                        b.header("x-api-key", route.apiKey().trim());
                case "QUERY" ->
                    // 少数厂商用 ?key=；已在 joinUrl 前插入，这里不动
                        log.debug("QUERY 认证方式需在 URL 处理，此处忽略");
                default -> b.header("Authorization", "Bearer " + route.apiKey().trim());
            }
        }
        for (Map.Entry<String, String> e : route.extraHeaders().entrySet()) {
            b.header(e.getKey(), e.getValue());
        }
        return b.build();
    }

    /**
     * 把归一化消息翻译成 OpenAI 兼容的 JSON 结构。
     *
     * <p>带图消息的 {@code content} 必须是数组结构（D-105）：
     * {@code [{"type":"text","text":...},{"type":"image_url","image_url":{"url":...}}]}。
     * 纯文本消息仍然发字符串——不必要地把所有请求都改成数组会让上游
     * 的缓存命中率下降，也让抓包对比历史日志变困难。
     */
    private List<Map<String, Object>> toUpstreamMessages(List<GatewayMessage> messages) {
        List<Map<String, Object>> out = new ArrayList<>(messages.size());
        for (GatewayMessage m : messages) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("role", switch (m.role()) {
                case SYSTEM -> "system";
                case USER -> "user";
                case ASSISTANT -> "assistant";
            });
            if (m.hasImages()) {
                item.put("content", multimodalContent(m));
            } else {
                item.put("content", m.content() == null ? "" : m.content());
            }
            out.add(item);
        }
        return out;
    }

    /** 组装多模态 content 数组：文本块在前，图片块依次在后。 */
    private static List<Map<String, Object>> multimodalContent(GatewayMessage m) {
        List<Map<String, Object>> parts = new ArrayList<>();
        String text = m.content();
        if (text != null && !text.isBlank()) {
            Map<String, Object> textPart = new LinkedHashMap<>();
            textPart.put("type", "text");
            textPart.put("text", text);
            parts.add(textPart);
        }
        for (String url : m.imageUrls()) {
            if (url == null || url.isBlank()) {
                continue;
            }
            Map<String, Object> imageUrl = new LinkedHashMap<>();
            imageUrl.put("url", url);
            // detail=low 是有意的：图片分析只需要认清画面内容，
            // high 会把图切成 512px 瓦片逐块计费，token 成本高 4~6 倍。
            imageUrl.put("detail", "low");
            Map<String, Object> imagePart = new LinkedHashMap<>();
            imagePart.put("type", "image_url");
            imagePart.put("image_url", imageUrl);
            parts.add(imagePart);
        }
        // 上游对空 content 数组会 400，兜一个空文本块
        if (parts.isEmpty()) {
            Map<String, Object> textPart = new LinkedHashMap<>();
            textPart.put("type", "text");
            textPart.put("text", "");
            parts.add(textPart);
        }
        return parts;
    }

    /** 温度裁剪到 [0, 2]：部分上游对越界值直接 400，而这里越界只可能来自脏配置。 */
    private static double clampTemperature(double t) {
        if (Double.isNaN(t) || t < 0) {
            return 0.0;
        }
        return Math.min(t, 2.0);
    }

    /** 拼 URL：{@code baseUrl} 已含版本段（如 {@code https://x/v1}），{@code path} 以 {@code /} 开头。 */
    static String joinUrl(String baseUrl, String path) {
        String base = trimTrailingSlash(baseUrl == null ? "" : baseUrl);
        String p = path == null || path.isBlank() ? "/chat/completions" : path;
        if (!p.startsWith("/")) {
            p = "/" + p;
        }
        return base + p;
    }

    private static String trimTrailingSlash(String s) {
        String r = s;
        while (r.endsWith("/")) {
            r = r.substring(0, r.length() - 1);
        }
        return r;
    }

    // ==================== 响应解析 ====================

    private ChatCompletion parseCompletion(String body) {
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (Exception e) {
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_ERROR,
                    "上游返回非 JSON：" + body, 200, null, false, e);
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_ERROR,
                    "上游响应缺少 choices：" + body, 200, null, false, null);
        }
        JsonNode first = choices.get(0);
        JsonNode msg = first.path("message");

        // reasoning_content 见类注释：部分推理模型把正文放在这里
        String content = textOrNull(msg.path("content"));
        if (content == null) {
            content = textOrNull(msg.path("reasoning_content"));
        }
        String finish = textOrNull(first.path("finish_reason"));
        ChatChunk.Usage usage = parseUsage(root.path("usage"), false);
        return new ChatCompletion(content == null ? "" : content, finish, usage);
    }

    private EmbeddingResult parseEmbedding(String body) {
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (Exception e) {
            throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_ERROR,
                    "上游返回非 JSON：" + body, 200, null, false, e);
        }
        JsonNode data = root.path("data");
        List<float[]> vectors = new ArrayList<>();
        if (data.isArray()) {
            for (JsonNode item : data) {
                JsonNode emb = item.path("embedding");
                if (!emb.isArray()) {
                    continue;
                }
                float[] v = new float[emb.size()];
                for (int i = 0; i < emb.size(); i++) {
                    v[i] = (float) emb.get(i).asDouble();
                }
                vectors.add(v);
            }
        }
        return new EmbeddingResult(vectors, parseUsage(root.path("usage"), false));
    }

    private List<String> parseModelIds(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode data = root.path("data");
            List<String> ids = new ArrayList<>();
            if (data.isArray()) {
                for (JsonNode item : data) {
                    String id = textOrNull(item.path("id"));
                    if (id != null) {
                        ids.add(id);
                    }
                }
            }
            return ids;
        } catch (Exception e) {
            return List.of();
        }
    }

    /**
     * 解析 usage。上游字段名各家略有差异，这里按 OpenAI 标准 + 常见扩展取值。
     *
     * @param node       usage 节点
     * @param estimated  true 表示这是本地估算值（解析不出上游数字时用）
     */
    static ChatChunk.Usage parseUsage(JsonNode node, boolean estimated) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        int in = node.path("prompt_tokens").asInt(0);
        int out = node.path("completion_tokens").asInt(0);
        int cached = node.path("prompt_tokens_details").path("cached_tokens").asInt(0);
        if (cached == 0) {
            cached = node.path("prompt_cache_hit_tokens").asInt(0);
        }
        if (in == 0 && out == 0) {
            return null;
        }
        return new ChatChunk.Usage(in, out, cached, estimated);
    }

    static String textOrNull(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        return node.asText();
    }

    /** 把上游错误正文翻译成带明确错误码的异常（D-079 的映射表）。 */
    ModelUpstreamException toUpstreamException(int status, String body, String phase) {
        String type = null;
        String message = body;
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode err = root.path("error");
            if (!err.isMissingNode()) {
                type = textOrNull(err.path("type"));
                String m = textOrNull(err.path("message"));
                if (m != null) {
                    message = m;
                }
            }
        } catch (Exception ignored) {
            // 正文不是 JSON：就用原文
        }

        ErrorCode code;
        boolean retryable;
        switch (status) {
            case 401, 403 -> {
                code = ErrorCode.APIKEY_INVALID;
                retryable = false;
            }
            case 402 -> {
                code = ErrorCode.APIKEY_QUOTA;
                retryable = false;
            }
            case 404 -> {
                // 3425 网关「模型不存在」就是 404 + not_found_error；
                // 也可能真是路径错，但对用户而言「模型不可用」才是可行动的结论
                code = ErrorCode.MODEL_NOT_AVAILABLE;
                retryable = false;
            }
            case 408, 504 -> {
                code = ErrorCode.MODEL_UPSTREAM_TIMEOUT;
                retryable = true;
            }
            case 429 -> {
                code = ErrorCode.MODEL_RATE_LIMITED;
                retryable = true;
            }
            default -> {
                if (status >= 500) {
                    code = ErrorCode.MODEL_UPSTREAM_ERROR;
                    retryable = true;
                } else {
                    code = ErrorCode.MODEL_UPSTREAM_ERROR;
                    retryable = false;
                }
            }
        }
        log.warn("上游调用失败 phase={} status={} type={} msg={}", phase, status, type, abbreviate(message));
        return new ModelUpstreamException(code, message, status, type, retryable, null);
    }

    private static String readQuietly(InputStream in) {
        try (in) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static String abbreviate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private static String shortMessage(Exception e) {
        String m = e.getMessage();
        return m == null ? e.getClass().getSimpleName() : abbreviate(m);
    }

    // ==================== SSE 流实现 ====================

    /**
     * 把上游 SSE 转成 {@link ChatChunk} 流。
     *
     * <p><b>逐帧解析而不是整段读</b>：整段读等于把流式做成了非流式（首字延迟 = 全文延迟），
     * 还会让长回答撑爆内存。
     *
     * <p><b>{@code [DONE]} 之前的最后一帧通常带 usage</b>：OpenAI 约定结束帧携带
     * {@code usage}，所以先把 usage 缓存下来，等遇到 {@code [DONE]} 时一并放进终止分片。
     * 若上游没给（如部分兼容层），终止分片的 usage 为 null，上层按估算值计量。
     *
     * <p><b>为什么 close() 要同时关 reader 和输入流</b>：{@code BufferedReader} 的
     * close 会连带关底层流，但显式关一次能保证「即使 reader 构造失败」也不漏。
     */
    private static final class SseChatStream implements ChatStream {

        private final BufferedReader reader;
        private final InputStream raw;
        private final ObjectMapper mapper;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private ChatChunk pending;
        private ChatChunk.Usage lastUsage;
        private String lastFinishReason;

        /**
         * 推理过程缓存。
         *
         * <p>实测 3425 网关的推理模型（如 {@code workbuddy/hy4flash-free}）会先吐
         * {@code delta.reasoning_content}（思考）再吐 {@code delta.content}（正文）。
         * 若把两者都当正文拼接，用户看到的第一段是「用户要求三句话介绍杭州西湖，
         * 我需要保持人格……」——模型的草稿，不是回答。
         *
         * <p>所以推理内容一律<b>不直接下发</b>，只缓存；只有整条流一个字正文都没产出时
         * （max_tokens 太小、思考就吃满了预算）才在终止帧前把它当兜底正文吐出来，
         * 避免用户面对一片空白。
         */
        private final StringBuilder reasoningBuffer = new StringBuilder();

        /** 是否已经见过真正的正文。一旦为 true，推理缓存永久作废。 */
        private boolean contentSeen;

        SseChatStream(InputStream raw, ObjectMapper mapper) {
            this.raw = raw;
            this.reader = new BufferedReader(new InputStreamReader(raw, StandardCharsets.UTF_8));
            this.mapper = mapper;
        }

        @Override
        public ChatChunk next() {
            // 先看 pending 再看 closed：finishChunk 会在返回兜底正文的同时
            // 把终止分片塞进 pending 并立刻关闭流，若先判 closed 就永远吐不出终止帧，
            // 上层会把这个 SSE 连接晾到 10 分钟上限
            if (pending != null) {
                ChatChunk p = pending;
                pending = null;
                return p;
            }
            if (closed.get()) {
                return null;
            }
            try {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        continue;
                    }
                    if (line.startsWith(":")) {
                        // SSE 注释行（心跳），映射成保活分片：让上层知道连接还活着
                        return ChatChunk.heartbeat();
                    }
                    if (!line.startsWith(SSE_DATA_PREFIX)) {
                        continue;
                    }
                    String data = line.substring(SSE_DATA_PREFIX.length()).trim();
                    if (data.isEmpty()) {
                        continue;
                    }
                    if (SSE_DONE.equals(data)) {
                        return finishChunk(lastFinishReason == null ? "stop" : lastFinishReason);
                    }
                    ChatChunk chunk = parseSseFrame(data);
                    if (chunk != null) {
                        return chunk;
                    }
                }
                // 上游直接断流（没有 [DONE]）：按当前已知信息收尾，不假装成功
                return finishChunk(lastFinishReason == null ? "error" : lastFinishReason);
            } catch (IOException e) {
                closeQuietly();
                throw new ModelUpstreamException(ErrorCode.MODEL_UPSTREAM_ERROR,
                        "读取上游流失败：" + e.getMessage(), 200, null, true, e);
            }
        }

        private ChatChunk parseSseFrame(String data) {
            JsonNode root;
            try {
                root = mapper.readTree(data);
            } catch (Exception e) {
                // 单帧坏掉不应整条流失败：跳过并记 debug
                log.debug("跳过无法解析的 SSE 帧：{}", abbreviate(data));
                return null;
            }
            JsonNode choices = root.path("choices");
            ChatChunk.Usage usage = parseUsage(root.path("usage"), false);
            if (usage != null) {
                lastUsage = usage;
            }
            if (!choices.isArray() || choices.isEmpty()) {
                if (usage != null) {
                    // 只有 usage 的帧（stream_options.include_usage 的末帧），
                    // 交给终止帧带去，不单独吐
                    return null;
                }
                return ChatChunk.heartbeat();
            }
            JsonNode choice = choices.get(0);
            JsonNode delta = choice.path("delta");
            String text = textOrNull(delta.path("content"));
            String reasoning = textOrNull(delta.path("reasoning_content"));
            if (reasoning != null && !reasoning.isEmpty()) {
                // 推理内容不进正文（见 reasoningBuffer 注释），只缓存
                reasoningBuffer.append(reasoning);
            }
            String finish = textOrNull(choice.path("finish_reason"));
            if (finish != null) {
                lastFinishReason = finish;
            }
            if (text != null && !text.isEmpty()) {
                contentSeen = true;
                return new ChatChunk(text, null, null, false);
            }
            if (finish != null) {
                // 两种上游的 usage 位置不一样：
                //   A) 本机 3425 网关把 usage 塞进终止帧本身 → lastUsage 已就绪，立即收尾；
                //   B) 官方 OpenAI（stream_options.include_usage）把 usage 放在
                //      finish_reason 之后的独立尾帧（choices: []）→ 此时 lastUsage 还是 null，
                //      若在此收尾就会把真实用量丢掉、整条消息退化成估算计费。
                // 所以只在「已经拿到 usage」时提前收尾，否则继续读到 [DONE]/EOF 再收尾。
                if (lastUsage != null) {
                    return finishChunk(finish);
                }
                return null;
            }
            return null;
        }

        /**
         * 生成终止分片。
         *
         * <p>若整条流一个正文字符都没有（{@code max_tokens} 太小、思考就吃满了预算），
         * 先把推理内容当兜底正文吐一帧，再吐终止帧——否则用户点了发送，
         * 界面上什么都不出现，只有一条 {@code finish_reason=length} 的空消息。
         */
        private ChatChunk finishChunk(String reason) {
            String buffered = reasoningBuffer.toString();
            reasoningBuffer.setLength(0);
            if (!contentSeen && !buffered.isEmpty()) {
                contentSeen = true;
                // 上游已经结束（终止帧 / [DONE] / 断流三种情形都会走到这里），
                // 提前 close 不会丢掉 pending 里的终止分片
                pending = ChatChunk.done(reason, lastUsage);
                closeQuietly();
                return new ChatChunk(buffered, null, null, false);
            }
            closeQuietly();
            return ChatChunk.done(reason, lastUsage);
        }

        @Override
        public void close() {
            closeQuietly();
        }

        private void closeQuietly() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            try {
                reader.close();
            } catch (IOException ignored) {
                // 关闭失败不影响语义
            }
            try {
                raw.close();
            } catch (IOException ignored) {
                // 同上
            }
        }
    }
}
