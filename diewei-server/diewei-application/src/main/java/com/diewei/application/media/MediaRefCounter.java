package com.diewei.application.media;

import com.diewei.domain.media.mapper.MediaAssetMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;

/**
 * 媒体引用计数。
 *
 * <p>{@code media_asset.ref_count} 的存在意义只有一个：让
 * {@code DELETE /media/{id}} 能区分「这张图已经没人用了」与「它还在某条
 * 消息里被引用」——后者必须报 {@code 1809}（契约原文：{@code ref_count > 0}
 * 时拒绝）。所以计数必须在**消息携带媒体**这一件事发生时增减，而这件事
 * 只发生在两个地方：
 *
 * <ul>
 *   <li>{@code ChatService} 落库用户消息的图片分段时 —— 加一；</li>
 *   <li>会话被物理删除（{@code DELETE /conversations/{id}?mode=hard}）时
 *       —— 按该会话所有分段的 {@code media_id} 减一。</li>
 * </ul>
 *
 * <p><b>为什么不放在 {@link MediaService} 里而单独一个类</b>：{@code MediaService}
 * 已经依赖 {@code jobQueue}、{@code storage}、{@code planResolver} 一大串，
 * 而对话链路只需要「把数字改一下」这一个动作。让 {@code ChatService} 去依赖
 * 整个媒体服务会把对象存储客户端拖进每一条发消息的路径上。
 *
 * <p><b>为什么加减都不校验返回值</b>：{@code increaseRef} 命中 0 行只有一种
 * 可能——媒体行在「校验通过」与「落库」之间被删了。这是极端并发下的竞态，
 * 表现出来是那张图变成孤儿（没有引用计数、也没有消息指向它），清理任务
 * 到期会把它收走。为此让整条发消息失败是不划算的：用户已经在等回复了。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MediaRefCounter {

    private final MediaAssetMapper assetMapper;

    /** 消息携带媒体：引用计数 +1。 */
    public void acquire(Long tenantId, Collection<Long> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return;
        }
        for (Long mediaId : mediaIds) {
            if (mediaId == null) {
                continue;
            }
            try {
                int updated = assetMapper.increaseRef(tenantId, mediaId);
                if (updated == 0) {
                    log.warn("引用计数 +1 未命中媒体行（可能刚被删除）tenantId={} mediaId={}",
                            tenantId, mediaId);
                }
            } catch (RuntimeException e) {
                // 计数错了会让图删不掉或被误删，但不该让「发消息」失败：
                // 用户已经在等回复，且这条消息本身的正文与图片分段都已落库。
                log.error("引用计数 +1 失败 tenantId={} mediaId={}：{}", tenantId, mediaId, e.toString());
            }
        }
    }

    /** 会话被物理删除：把这批媒体分段的引用计数各减一。 */
    public void release(Long tenantId, List<Long> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return;
        }
        for (Long mediaId : mediaIds) {
            if (mediaId == null) {
                continue;
            }
            try {
                assetMapper.decreaseRef(tenantId, mediaId);
            } catch (RuntimeException e) {
                log.error("引用计数 -1 失败 tenantId={} mediaId={}：{}", tenantId, mediaId, e.toString());
            }
        }
    }
}
