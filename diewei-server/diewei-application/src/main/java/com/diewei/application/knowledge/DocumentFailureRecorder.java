package com.diewei.application.knowledge;

import com.diewei.domain.knowledge.mapper.KnowledgeDocumentMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 把「文档解析失败」这个事实单独提交。
 *
 * <p><b>为什么需要这个类</b>：{@link DocumentParseService#parseAndChunk} 是
 * {@code @Transactional} 的，而它的失败路径要「先写 FAILED 与 parseError，再抛异常
 * 让 worker 走重试」。同一事务里抛异常会让 Spring 回滚——刚写的 FAILED 一起消失，
 * 文档就那么停在 {@code PARSING}，重试再来一遍还是同样的结果，用户看到的是
 * 「一直在解析中」，运维看到的是「任务在重试却查不出原因」。
 *
 * <p>实测过这个形态：假 PDF 那条冒烟用例得到的是
 * {@code 期望 FAILED 实际 PARSING}，而库里的 {@code parse_error} 为空。
 *
 * <p><b>为什么不用 {@code @Transactional} 加在私有方法上</b>：Spring 的事务是
 * 代理实现的，同类自调用不走代理，注解等于没写。所以必须是一个独立的 Bean，
 * 由 Spring 注入进来，调用才会真正开启一个新事务。
 *
 * <p>{@code REQUIRES_NEW}：挂起外层事务、自己开一个，提交后外层再怎么回滚
 * 也带不走这行状态。代价是这条写不受外层事务的原子性保护——但它本来就该是
 * 「无论如何都要留下的事实」，不该被回滚。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentFailureRecorder {

    private final KnowledgeDocumentMapper documentMapper;

    /**
     * 标记解析/索引失败。
     *
     * @param message 已经过 {@link KnowledgeMappings#sanitize} 的摘要，不含绝对路径
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markParseFailed(Long tenantId, Long documentId, String message) {
        int rows = documentMapper.markFailed(tenantId, documentId, message);
        if (rows == 0) {
            // 文档可能在这期间被用户删了。不是错误，状态已经不该再改。
            log.info("写解析失败状态未命中（文档已删或状态已变）documentId={}", documentId);
        }
    }
}
