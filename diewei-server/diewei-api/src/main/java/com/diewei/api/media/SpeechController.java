package com.diewei.api.media;

import com.diewei.api.common.Identity;
import com.diewei.api.media.dto.SpeechRequest;
import com.diewei.application.media.MediaViews;
import com.diewei.application.media.SpeechService;
import com.diewei.common.api.ApiResponse;
import com.diewei.domain.media.entity.MediaAsset;
import com.diewei.domain.media.entity.SpeechGeneration;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

/**
 * 语音合成接口（契约 §18）：对某条消息发起朗读、查询朗读状态。
 *
 * <p><b>为什么不返回 202 就结束</b>：契约要求 {@code POST} 返回 202 并带一个
 * {@code status}，客户端据此决定「立刻显示播放按钮」还是「显示转圈」。
 * 状态驱动的三点约定见 {@code SpeechService}：READY 直接给签名 URL、
 * PROCESSING 给 retryAfter、FAILED 给 reason 但文本仍可读（AC-MM-04）。
 *
 * <p><b>TTS 未配置时返回 200 + status=FAILED + reason</b> 而不是 503：
 * 契约该端点的错误码里有 1807，但产品要求是「朗读不可用不影响读文字」。
 * 所以「平台没接 TTS」（{@code prepare} 阶段就发现）走 1807 拒绝；
 * 「接了但这次合成失败」（异步任务里失败）走 200 + FAILED + reason。
 * 两者是不同的事，混成一个会让客户端无法区分「重试有用」和「重试没用」。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class SpeechController {

    private final SpeechService speechService;

    /** 发起朗读（契约 202）。 */
    @PostMapping("/messages/{id}/speech")
    public ResponseEntity<ApiResponse<MediaViews.SpeechView>> synthesize(
            @PathVariable Long id,
            @RequestParam(required = false) Long agentId,
            @Valid @RequestBody(required = false) SpeechRequest request) {
        SpeechRequest body = request == null ? new SpeechRequest(null, null) : request;
        SpeechGeneration row = speechService.synthesize(
                Identity.tenantId(), Identity.userId(), agentId, id,
                body.voiceCode(), body.modelCode());
        MediaAsset audio = speechService.audioAsset(row).orElse(null);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(
                MediaViews.SpeechView.of(row, speechService.audioUrl(row), audio)));
    }

    /**
     * 查询朗读状态（契约 {@code GET /messages/{id}/speech}）。
     *
     * <p>PROCESSING 时返回 <b>202</b> 而不是 200（契约原文「PROCESSING → 202 +
     * retryAfter」），因为客户端要区分「还在做」与「做好了」。
     * READY 与 FAILED 都是 200——FAILED 仍是「请求被正确处理了」，
     * 只是结果不是音频；用 5xx 会让客户端的错误提示覆盖掉
     * 「文本仍可读」这件事。
     */
    @GetMapping("/messages/{id}/speech")
    public ResponseEntity<ApiResponse<MediaViews.SpeechView>> get(@PathVariable Long id) {
        SpeechGeneration row = speechService.latest(
                Identity.tenantId(), Identity.userId(), id);
        Optional<MediaAsset> audio = speechService.audioAsset(row);
        MediaViews.SpeechView view = MediaViews.SpeechView.of(
                row, speechService.audioUrl(row), audio.orElse(null));
        HttpStatus status = "PROCESSING".equals(view.status())
                ? HttpStatus.ACCEPTED : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.ok(view));
    }
}
