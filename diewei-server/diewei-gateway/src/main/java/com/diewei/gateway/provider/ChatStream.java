package com.diewei.gateway.provider;

import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.function.Supplier;

/**
 * 流式对话结果。<b>阻塞式迭代</b>，不用 Reactor {@code Flux}。
 *
 * <p>为什么不用 Flux：项目主链路是 MyBatis（阻塞），WebFlux 的事件循环一旦被阻塞调用污染，
 * 整个响应式链路就废了（TECH_STACK_DECISION §2.4）。用 {@link Iterator} + 虚拟线程，
 * 代码是同步的、堆栈是清晰的、调试器能停。
 *
 * <p><b>必须关闭</b>：底层是 HTTP 连接，不关会泄漏。推荐 try-with-resources。
 */
public interface ChatStream extends Iterable<ChatChunk>, AutoCloseable {

    /**
     * 取下一条；没有更多返回 {@code null}。
     *
     * <p>为什么用 {@code null} 而不是 {@code Optional} 或抛 {@code NoSuchElementException}：
     * 这里是「读到底」而不是「查表」，{@code null} 让 {@code while ((c = next()) != null)}
     * 成为最自然的写法；配 {@link #iterator()} 给 for-each 用。
     *
     * @return 下一个分片，或 {@code null} 表示结束
     */
    ChatChunk next();

    @Override
    default Iterator<ChatChunk> iterator() {
        return new Iterator<>() {
            private ChatChunk buffered;
            private boolean finished;

            @Override
            public boolean hasNext() {
                if (finished) {
                    return false;
                }
                if (buffered != null) {
                    return true;
                }
                buffered = next();
                if (buffered == null) {
                    finished = true;
                    return false;
                }
                return true;
            }

            @Override
            public ChatChunk next() {
                if (!hasNext()) {
                    throw new NoSuchElementException("流已结束");
                }
                ChatChunk out = buffered;
                buffered = null;
                return out;
            }
        };
    }

    @Override
    void close();

    /**
     * 用 {@link Supplier} 构造一个简单流（测试与适配器内部用）。
     *
     * @param pull  返回下一条，{@code null} 表示结束
     * @param close 关闭时执行的清理，可为 {@code null}
     * @return 流
     */
    static ChatStream of(Supplier<ChatChunk> pull, Runnable close) {
        return new ChatStream() {
            @Override
            public ChatChunk next() {
                return pull.get();
            }

            @Override
            public void close() {
                if (close != null) {
                    close.run();
                }
            }
        };
    }

    /** 空流（上游无输出即结束）。 */
    static ChatStream empty() {
        return of(() -> null, null);
    }
}
