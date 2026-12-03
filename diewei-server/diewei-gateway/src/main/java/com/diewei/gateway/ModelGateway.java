package com.diewei.gateway;

import com.diewei.gateway.provider.ChatStream;
import com.diewei.gateway.provider.ModelProviderAdapter;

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
 */
public interface ModelGateway {

    /**
     * 发起流式对话。
     *
     * <p>调用方负责关闭返回的 {@link ChatStream}（try-with-resources）；异常路径必须
     * 关闭，否则上游连接泄漏。
     *
     * @param request 已构建好的请求（Prompt 由 {@code ContextBuilder} 产出，本层不再拼装）
     * @return 增量 chunk 流
     */
    ChatStream stream(ModelProviderAdapter.ChatRequest request);

    /**
     * 非流式补全，用于摘要、记忆抽取、人格生成等后台场景。
     */
    ModelProviderAdapter.ChatCompletion complete(ModelProviderAdapter.ChatRequest request);
}
