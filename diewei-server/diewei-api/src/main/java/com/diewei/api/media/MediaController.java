package com.diewei.api.media;

import com.diewei.api.common.Identity;
import com.diewei.api.media.dto.AnalyzeRequest;
import com.diewei.api.media.dto.MediaCompleteRequest;
import com.diewei.api.media.dto.MediaPresignRequest;
import com.diewei.api.media.dto.TranscribeRequest;
import com.diewei.application.media.MediaAnalysisService;
import com.diewei.application.media.MediaService;
import com.diewei.application.media.MediaViews;
import com.diewei.application.media.TranscriptionService;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.CursorPage;
import com.diewei.domain.media.entity.MediaAnalysis;
import com.diewei.domain.media.entity.MediaAsset;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * 媒体接口（契约 §15~§17）：预签名上传、完成确认、详情、删除、图片分析、音频转写。
 *
 * <p><b>为什么分析与转写不在同一个控制器</b>：它们共用 {@code /media/{id}}
 * 前缀但走完全不同的路径——分析是同步调用视觉模型（几秒内返回），
 * 转写是异步任务（立刻返回 202 + jobId）。混在一起会让人以为两者
 * 的调用约定一样，而它们连「怎么拿结果」都不同。
 *
 * <p><b>{@code GET /media/{id}}</b> 返回的 {@code url} 是预签名 GET，
 * 有效期 10 分钟。**不要把它存进数据库或返回给第三个用户**——
 * 它本身就是凭证。
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class MediaController {

    private final MediaService mediaService;
    private final MediaAnalysisService analysisService;
    private final TranscriptionService transcriptionService;

    /** 申请上传预签名（契约 {@code POST /media/presign}）。 */
    @PostMapping("/media/presign")
    public ApiResponse<MediaViews.MediaPresignView> presign(
            @Valid @RequestBody MediaPresignRequest request) {
        MediaService.PresignTicket ticket = mediaService.presign(
                Identity.tenantId(), Identity.userId(),
                request.type(), request.mime(), request.size(), request.durationMs());
        return ApiResponse.ok(new MediaViews.MediaPresignView(
                ticket.assetId(), ticket.uploadUrl(), ticket.expiresIn(),
                ticket.method(), ticket.headers()));
    }

    /** 上传完成确认（契约 {@code POST /media/{id}/complete}）。 */
    @PostMapping("/media/{id}/complete")
    public ApiResponse<MediaViews.MediaView> complete(
            @PathVariable Long id,
            @Valid @RequestBody MediaCompleteRequest request) {
        MediaAsset asset = mediaService.complete(
                Identity.tenantId(), Identity.userId(), id,
                request.size(), request.checksum(),
                request.width(), request.height(), request.durationMs());
        return ApiResponse.ok(MediaViews.MediaView.of(asset, mediaService.signedUrl(asset)));
    }

    /** 媒体详情（契约 {@code GET /media/{id}}）。 */
    @GetMapping("/media/{id}")
    public ApiResponse<MediaViews.MediaView> get(@PathVariable Long id) {
        MediaAsset asset = mediaService.requireUsable(
                Identity.tenantId(), Identity.userId(), id);
        return ApiResponse.ok(MediaViews.MediaView.of(asset, mediaService.signedUrl(asset)));
    }

    /** 删除媒体（幂等；被消息引用时 1809）。 */
    @DeleteMapping("/media/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        mediaService.delete(Identity.tenantId(), Identity.userId(), id);
        return ApiResponse.ok();
    }

    /** 图片分析（同步；每次调用真的消耗上游 token，契约原文「非幂等」）。 */
    @PostMapping("/media/{id}/analyze")
    public ApiResponse<MediaViews.AnalysisView> analyze(
            @PathVariable Long id,
            @RequestParam(required = false) Long agentId,
            @RequestParam(required = false) String analysisType,
            @Valid @RequestBody(required = false) AnalyzeRequest request) {
        AnalyzeRequest body = request == null ? new AnalyzeRequest(null, null) : request;
        MediaAnalysisService.AnalysisResult result = analysisService.analyze(
                Identity.tenantId(), Identity.userId(), agentId, id,
                analysisType, body.prompt(), body.modelCode());
        return ApiResponse.ok(MediaViews.AnalysisView.of(result.analysis(), result.modelCode()));
    }

    /**
     * 分析结果列表（契约 {@code GET /media/{id}/analysis}，游标分页）。
     *
     * <p>契约里这个 GET 返回的是 {@code CursorPageOfAnalysisDto}，
     * 而库里同一媒体同类型只有一条（{@code ux_media_analysis}），
     * 所以一页最多三条（DESCRIBE/OCR/QA）。仍是游标形状——契约如此。
     */
    @GetMapping("/media/{id}/analysis")
    public ApiResponse<MediaViews.AnalysisPage> listAnalysis(
            @PathVariable Long id,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit) {
        mediaService.requireOwned(Identity.tenantId(), Identity.userId(), id);
        List<MediaAnalysis> rows = analysisService.list(Identity.tenantId(), id, cursor, limit);
        List<MediaViews.AnalysisView> items = new ArrayList<>();
        for (MediaAnalysis row : rows) {
            items.add(MediaViews.AnalysisView.of(row, modelCodeOf(row)));
        }
        return ApiResponse.ok(new MediaViews.AnalysisPage(items, null, false));
    }

    /** 发起音频转写（契约 202；已有进行中任务时返回该任务）。 */
    @PostMapping("/media/{id}/transcribe")
    public ResponseEntity<ApiResponse<MediaViews.TranscribeView>> transcribe(
            @PathVariable Long id,
            @RequestParam(required = false) Long agentId,
            @Valid @RequestBody(required = false) TranscribeRequest request) {
        TranscribeRequest body = request == null ? new TranscribeRequest(null, null) : request;
        TranscriptionService.TranscribeTicket ticket = transcriptionService.transcribe(
                Identity.tenantId(), Identity.userId(), agentId, id,
                body.language(), body.modelCode());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(
                new MediaViews.TranscribeView(ticket.asyncJobId(), ticket.audioJobId(), ticket.status())));
    }

    /** 转写结果（契约 {@code GET /media/{id}/transcription}）。 */
    @GetMapping("/media/{id}/transcription")
    public ApiResponse<MediaViews.TranscriptView> transcription(@PathVariable Long id) {
        return ApiResponse.ok(MediaViews.TranscriptView.of(
                transcriptionService.transcript(Identity.tenantId(), Identity.userId(), id)));
    }

    /** 分析行的模型代码：库里存的是 modelId，这里只给 id 的字符串形式（不额外回表）。 */
    private static String modelCodeOf(MediaAnalysis row) {
        return row.getModelId() == null ? null : String.valueOf(row.getModelId());
    }
}
