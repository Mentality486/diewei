package com.diewei.application.media;

import com.diewei.application.chat.JsonSupport;
import com.diewei.domain.media.entity.MediaAnalysis;
import com.diewei.domain.media.mapper.MediaAnalysisMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 把「分析失败」这件事单独落到 {@code media_analysis}。
 *
 * <p><b>为什么需要单独一个 Bean</b>：{@link MediaAnalysisService#analyze} 标了
 * {@code @Transactional}，而它在失败路径上是「先记失败行、再抛 {@code BizException}」。
 * Spring 见到 BizException 会把整个事务回滚——失败行随之消失。现象是接口
 * 明明返回了 1605，用户点开「历史分析」却一条都没有，事后无法回答
 * 「这张图我们试过几次、错在哪」。
 *
 * <p><b>为什么不能把 {@code @Transactional(propagation = REQUIRES_NEW)}
 * 加在 {@code MediaAnalysisService} 的私有方法上</b>：Spring 的事务是代理实现的，
 * 同一个类内部的自调用不经过代理，注解等于没写。必须是另一个 Bean。
 *
 * <p><b>为什么用 {@code REQUIRES_NEW}</b>：它挂起外层事务、自己开一个独立事务并
 * 立即提交，外层随后回滚也带不走这一行。「分析失败了」这个事实无论上层怎么
 * 处置都必须留下，否则重试次数、错误分布、上游健康度全都无从统计。
 *
 * <p>与第 7 批 {@code DocumentFailureRecorder} 是同一个模式（D-111）：
 * 凡是「事务内抛异常之前必须留下的事实」，都要走 {@code REQUIRES_NEW}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaAnalysisFailureRecorder {

    private final MediaAnalysisMapper analysisMapper;

    /**
     * 记一条失败的分析记录（失败行本身落库失败时只记日志，不再上抛）。
     *
     * @param apiType 契约侧的类型（{@code DESCRIBE} / {@code OCR} / {@code QA}）
     * @param error   已脱敏的失败原因
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(Long tenantId, Long mediaId, String apiType, String question, String error) {
        try {
            MediaAnalysis row = new MediaAnalysis();
            row.setTenantId(tenantId);
            row.setMediaId(mediaId);
            row.setAnalysisType(MediaMappings.dbAnalysisType(apiType));
            row.setResultText(null);
            row.setResultJson(resultJsonOf(apiType, question));
            row.setStatus(MediaAnalysis.STATUS_FAILED);
            row.setErrorMessage(MediaMappings.sanitize(error, 500));
            row.setLatencyMs(null);
            analysisMapper.upsert(row);
        } catch (RuntimeException e) {
            // 失败记录本身没写进去只记日志：真正的错误（上游不可用）已经
            // 在往上抛的路上，这里再抛一个会把它盖掉。
            log.error("写分析失败记录失败 tenantId={} mediaId={}：{}", tenantId, mediaId, e.toString());
        }
    }

    /**
     * 结果附加信息。
     *
     * <p>{@code QA} 的问题必须留下来——否则出口时无法把
     * {@code IMAGE_DESCRIBE} 还原成 {@code QA}（D-099 的有损映射）。
     * 这是反向映射唯一的信息来源，丢了就永远是 DESCRIBE。
     */
    private static String resultJsonOf(String apiType, String question) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("apiType", apiType);
        if (question != null && !question.isBlank()) {
            json.put("question", question);
        }
        return JsonSupport.toJson(json);
    }
}
