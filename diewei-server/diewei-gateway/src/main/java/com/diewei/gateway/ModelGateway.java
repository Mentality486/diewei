package com.diewei.gateway;

import com.diewei.gateway.provider.ChatStream;
import com.diewei.gateway.provider.ModelProviderAdapter;
import com.diewei.gateway.route.ModelRoute;

/**
 * 模型调用单出口（ARCHITECTURE AD-03）。
 *
 * <p>全仓只有本接口的实现能发起对上游 Provider 的 HTTP 调用。这样重试、熔断、
 * 计量口径、密钥脱敏只有一处，不会随业务演进分叉。ArchUnit {@code AR-06} 保证
 * 实现类只能落在 {@code com.diewei.gateway} 包内。
 *
 * <p><b>不返回响应式类型</b>：本项目是 Spring MVC + 虚拟线程（TECH_STACK_DECISION §2.4），
 * 返回 {@link ChatStream} 这种「可迭代 + 可关闭」的同步流，避免 WebFlux 与阻塞式
 * MyBatis 混用后污染事件循环。
 *
 * <p><b>为什么每个方法都要传 {@link ModelRoute}</b>（D-078）：路由是「打哪个地址、
 * 用什么协议、带哪把钥匙」，它由 {@code application} 查 {@code model_provider} /
 * {@code model_definition} / {@code user_api_key} 后组装。网关模块不能依赖
 * {@code domain}（AR-05），所以它自己查不到路由；也不该用 ThreadLocal 之类的
 * 隐式上下文——那样「测试时把上游指向 mock」就得改全局状态。
 * 显式入参让每次调用的路由在堆栈里看得见。
 */
public interface ModelGateway {

    /**
     * 发起流式对话。
     *
     * <p>调用方负责关闭返回的 {@link ChatStream}（try-with-resources）；异常路径必须
     * 关闭，否则上游连接泄漏。
     *
     * <p><b>流式不做重试</b>：一旦已经向客户端吐出过字节，重试会让用户看到重复文本。
     * 只有「首个分片之前」的失败才值得重试，而那时异常还没抛出，实现内部会处理。
     *
     * @param route   路由（含密钥，仅在内存中）
     * @param request 已构建好的请求（Prompt 由 {@code ContextBuilder} 产出，本层不再拼装）
     * @return 增量 chunk 流
     */
    ChatStream stream(ModelRoute route, ModelProviderAdapter.ChatRequest request);

    /**
     * 非流式补全，用于摘要、记忆抽取、人格生成等后台场景。
     *
     * <p>可重试（按 {@code model_provider.max_retries}），因为非流式没有「已吐出」的问题。
     */
    ModelProviderAdapter.ChatCompletion complete(ModelRoute route,
                                                 ModelProviderAdapter.ChatRequest request);

    /**
     * 向量化。
     */
    ModelProviderAdapter.EmbeddingResult embed(ModelRoute route,
                                               ModelProviderAdapter.EmbeddingRequest request);

    /**
     * 探活：用于「测试连接」按钮（A-40）。只发一个最小请求，不产生正文。
     */
    ModelProviderAdapter.CapabilityProbe probe(ModelRoute route);
}
