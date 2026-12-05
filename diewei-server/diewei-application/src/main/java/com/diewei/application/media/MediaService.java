package com.diewei.application.media;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.port.JobQueue;
import com.diewei.common.port.StorageGateway;
import com.diewei.common.enums.JobType;
import com.diewei.application.chat.JsonSupport;
import com.diewei.domain.media.entity.MediaAsset;
import com.diewei.domain.media.entity.MediaCleanupTask;
import com.diewei.domain.media.mapper.MediaAssetMapper;
import com.diewei.domain.media.mapper.MediaCleanupTaskMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 媒体资产的主链路：预签名上传 → 回源校验 → 读取/删除。
 *
 * <p><b>为什么上传不经过后端</b>：图片 10MB、音频 25MB，走后端要么把整个
 * multipart 读进堆内存（并发几个就 OOM），要么在网关层再配一遍 body 大小限制
 * 与超时。预签名直传把这段流量从应用里摘出去，后端只负责签名与 HEAD 校验。
 *
 * <p><b>三步流程与三个状态</b>：{@code presign} 建一行 {@code PENDING} →
 * 客户端 PUT 到对象存储 → {@code complete} 回源 HEAD 校验，置 {@code READY}、
 * 算 {@code expires_at}。中间态留给清理扫描：一个签了名却从没传完的资产
 * 不该永久占着 {@code object_key}。
 *
 * <p><b>引用计数只在消息携带媒体时递增</b>（D-103）：{@code complete} 与
 * {@code analyze} 都不动它。若不这样约定，用户上传一张图后立刻删掉，而它其实
 * 还挂在三天前的一条消息上，那条消息就会变成一张裂图。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaService {

    /** 图片大小上限（契约 §15：>10MiB 报 1803）。 */
    public static final long MAX_IMAGE_BYTES = 10L * 1024 * 1024;
    /** 音频大小上限（契约 §17：>25MiB 报 1803）。 */
    public static final long MAX_AUDIO_BYTES = 25L * 1024 * 1024;
    /** 其他文件上限，与图片同档（本批不开放上传，仅占位）。 */
    public static final long MAX_FILE_BYTES = 20L * 1024 * 1024;
    /** 音频时长上限（契约：>120s 报 1803）。 */
    public static final int MAX_AUDIO_DURATION_MS = 120_000;
    /** 媒体保留期（契约 §15：默认 30 天）。 */
    public static final Duration RETENTION = Duration.ofDays(30);

    /** 图片白名单。 */
    public static final Set<String> IMAGE_MIMES = Set.of("image/jpeg", "image/png", "image/webp");
    /** 音频白名单。 */
    public static final Set<String> AUDIO_MIMES = Set.of(
            "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/wav", "audio/x-wav",
            "audio/wave", "audio/mpeg", "audio/mp3");

    private static final Map<String, String> EXT_BY_MIME = Map.ofEntries(
            Map.entry("image/jpeg", "jpg"),
            Map.entry("image/png", "png"),
            Map.entry("image/webp", "webp"),
            Map.entry("audio/mp4", "m4a"),
            Map.entry("audio/m4a", "m4a"),
            Map.entry("audio/x-m4a", "m4a"),
            Map.entry("audio/wav", "wav"),
            Map.entry("audio/x-wav", "wav"),
            Map.entry("audio/wave", "wav"),
            Map.entry("audio/mpeg", "mp3"),
            Map.entry("audio/mp3", "mp3"));

    private final MediaAssetMapper assetMapper;
    private final MediaCleanupTaskMapper cleanupTaskMapper;
    private final StorageGateway storage;
    private final JobQueue jobQueue;
    private final MediaAudit audit;

    /** 上传凭据（{@code presign} 的返回值）。 */
    public record PresignTicket(Long assetId, String uploadUrl, long expiresIn, String method,
                                Map<String, String> headers) {
    }

    // ------------------------------------------------------------------ 预签名

    /**
     * 建一行 {@code PENDING} 资产并签发 PUT 预签名。
     *
     * <p><b>校验顺序是刻意的</b>：先类型白名单、再大小、最后才落库。
     * 反过来的话，每一个被拒的请求都会留下一条永远不会产生对象的行。
     */
    @Transactional
    public PresignTicket presign(Long tenantId, Long userId, String type, String mime,
                                 long size, Integer durationMs) {
        String mediaType = normalizeType(type);
        String normalizedMime = normalizeMime(mime);
        requireMimeAllowed(mediaType, normalizedMime);
        requireSize(mediaType, size, durationMs);

        String ext = EXT_BY_MIME.getOrDefault(normalizedMime, "bin");
        String key = newObjectKey(tenantId, ext);

        MediaAsset asset = new MediaAsset();
        asset.setTenantId(tenantId);
        asset.setUserId(userId);
        asset.setMediaType(mediaType);
        asset.setBucket(storage.bucket());
        asset.setObjectKey(key);
        asset.setFileName(null);
        asset.setMimeType(normalizedMime);
        asset.setFileSize(size);
        asset.setDurationMs(durationMs);
        asset.setSource(MediaAsset.SOURCE_UPLOAD);
        asset.setStatus(MediaAsset.STATUS_PENDING);
        asset.setRefCount(0);
        assetMapper.insert(asset);

        String url = storage.presignPut(key, normalizedMime, StorageGateway.DEFAULT_PUT_TTL);
        audit.record(tenantId, userId, MediaAudit.RESOURCE_MEDIA, "media.presign", asset.getId(),
                Map.of("mediaType", mediaType, "size", size, "mime", normalizedMime));

        log.info("签发媒体上传凭据 tenantId={} assetId={} type={} size={}",
                tenantId, asset.getId(), mediaType, size);
        return new PresignTicket(asset.getId(), url,
                StorageGateway.DEFAULT_PUT_TTL.toSeconds(), "PUT",
                Map.of("Content-Type", normalizedMime));
    }

    // ------------------------------------------------------------------ 完成上传

    /**
     * 回源校验并置 {@code READY}。
     *
     * <p><b>为什么必须回源 HEAD</b>：预签名 PUT 之后，客户端报上来的大小是它
     * 自己说的。攻击者可以签一个 1KB 的图，然后传上去 100MB 的压缩炸弹；
     * 也可以传一个 HTML 文件并把 Content-Type 说成 image/png。HEAD 拿到的
     * {@code Content-Length} 才是事实，类型与大小都在这里对一次。
     *
     * <p><b>幂等</b>：已经是 {@code READY} 的资产重复调 {@code complete}
     * 直接返回当前快照。客户端断网重试是常态，报 409 只会让它卡住。
     */
    @Transactional
    public MediaAsset complete(Long tenantId, Long userId, Long assetId,
                               Long reportedSize, String checksum,
                               Integer reportedWidth, Integer reportedHeight,
                               Integer reportedDurationMs) {
        MediaAsset asset = requireOwned(tenantId, userId, assetId);
        if (MediaAsset.STATUS_READY.equals(asset.getStatus())) {
            return asset;
        }
        if (MediaAsset.STATUS_DELETED.equals(asset.getStatus())) {
            throw MediaAudit.mediaNotFound();
        }
        if (MediaAsset.STATUS_FAILED.equals(asset.getStatus())) {
            throw new BizException(ErrorCode.MEDIA_NOT_UPLOADED,
                    "该媒体此前上传失败，请重新申请上传凭据");
        }

        String key = requireKey(asset);
        var stat = storage.stat(key);
        if (stat.isEmpty()) {
            // 对象存储里没有这个 key：预签名签了但客户端从没 PUT 成功过。
            // 注意这里不能把 asset 置 FAILED —— 客户端可能只是慢，
            // 真正放弃的清理靠 scanPending 定时任务。
            throw new BizException(ErrorCode.MEDIA_NOT_UPLOADED,
                    "对象尚未上传到存储，请先完成 PUT 再调用 complete");
        }
        long realSize = stat.get().size();
        if (realSize <= 0) {
            throw new BizException(ErrorCode.MEDIA_NOT_UPLOADED,
                    "对象大小为 0，上传可能未完成");
        }
        if (reportedSize != null && reportedSize > 0 && reportedSize != realSize) {
            log.info("媒体大小与客户端上报不符，以存储侧为准 assetId={} 上报={} 实际={}",
                    assetId, reportedSize, realSize);
        }
        requireSize(asset.getMediaType(), realSize, reportedDurationMs);

        Integer width = reportedWidth;
        Integer height = reportedHeight;
        Integer durationMs = reportedDurationMs == null ? asset.getDurationMs() : reportedDurationMs;

        // 图片：读头部拿真实宽高，并剥离 EXIF（GPS 与设备型号不能留在对象存储里）
        if (MediaAsset.TYPE_IMAGE.equals(asset.getMediaType())) {
            byte[] raw = storage.read(key);
            ImageSanitizer.Meta meta = ImageSanitizer.inspect(raw, asset.getMimeType());
            if (meta.stripped()) {
                storage.putObject(key, meta.bytes(), asset.getMimeType());
                // file_size 必须改成剥离后的字节数：它描述的是「对象里现在有多少
                // 字节」，而不是「用户传了多少字节」。不改的话库里记 4085、桶里
                // 实际 4030，存储配额据此后会永远偏高，且两者对不上时无法判断
                // 是数据错了还是逻辑错了。
                realSize = meta.bytes().length;
                log.info("已剥离图片 EXIF assetId={} 原始字节={} 清理后={}",
                        assetId, raw.length, meta.bytes().length);
            }
            if (meta.width() > 0 && meta.height() > 0) {
                width = meta.width();
                height = meta.height();
            }
        }

        Instant expiresAt = Instant.now().plus(RETENTION);
        int updated = assetMapper.markReady(tenantId, assetId, realSize, checksum,
                width, height, durationMs, expiresAt);
        if (updated == 0) {
            // 并发下另一个请求已经把它置 READY 了
            return requireOwned(tenantId, userId, assetId);
        }

        audit.record(tenantId, userId, MediaAudit.RESOURCE_MEDIA, "media.complete", assetId,
                Map.of("size", realSize, "width", width == null ? 0 : width,
                        "height", height == null ? 0 : height));
        log.info("媒体上传完成 tenantId={} assetId={} size={} {}x{}",
                tenantId, assetId, realSize, width, height);
        return requireOwned(tenantId, userId, assetId);
    }

    // ------------------------------------------------------------------ 读取

    /** 取一个可用媒体并签 GET 链接；已过期报 410。 */
    public MediaAsset requireUsable(Long tenantId, Long userId, Long assetId) {
        MediaAsset asset = requireOwned(tenantId, userId, assetId);
        if (MediaAsset.STATUS_DELETED.equals(asset.getStatus())) {
            throw MediaAudit.mediaNotFound();
        }
        if (MediaAsset.STATUS_PENDING.equals(asset.getStatus())
                || MediaAsset.STATUS_UPLOADING.equals(asset.getStatus())) {
            throw new BizException(ErrorCode.MEDIA_NOT_UPLOADED,
                    "媒体尚未上传完成", Map.of("currentStatus", asset.getStatus()));
        }
        if (MediaAsset.STATUS_FAILED.equals(asset.getStatus())) {
            throw new BizException(ErrorCode.MEDIA_NOT_UPLOADED,
                    "媒体上传失败", Map.of("currentStatus", asset.getStatus()));
        }
        if (asset.getExpiresAt() != null && asset.getExpiresAt().isBefore(Instant.now())) {
            throw MediaAudit.mediaExpired();
        }
        return asset;
    }

    /** 现签一个下载链接（对象键永不出现在响应体里）。 */
    public String signedUrl(MediaAsset asset) {
        return storage.presignGet(requireKey(asset), StorageGateway.DEFAULT_GET_TTL);
    }

    /**
     * 现签一个下载链接；媒体不存在/已删/对象键缺失时返回 {@code null}。
     *
     * <p>与 {@link #signedUrl(MediaAsset)} 的区别：那个拿已有实体，这个按 id 现查。
     * 为什么给 {@code null} 而不抛异常：调用方是语音合成，它要对用户说的
     * 话是「音频还在准备」或「音频已过期」，而不是一个 1801。
     *
     * <p><b>为什么还要看状态</b>：{@code DELETED} 的行对象键可能已经被清理
     * 任务删掉了，签出来的 URL 打开是 404——不如直接给 null 让上层走
     * 「没有音频」的分支。
     */
    public String signedUrlIfPresent(Long tenantId, Long mediaId) {
        if (mediaId == null) {
            return null;
        }
        MediaAsset asset = assetMapper.findInTenant(tenantId, mediaId);
        if (asset == null || MediaAsset.STATUS_DELETED.equals(asset.getStatus())) {
            return null;
        }
        String key = asset.getObjectKey();
        if (key == null || key.isBlank()) {
            return null;
        }
        return storage.presignGet(key, StorageGateway.DEFAULT_GET_TTL);
    }

    /** 按 id 取媒体（限租户，不校验用户），不存在返回 {@code Optional.empty()}。 */
    public java.util.Optional<MediaAsset> findInTenant(Long tenantId, Long mediaId) {
        if (mediaId == null) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.ofNullable(assetMapper.findInTenant(tenantId, mediaId));
    }

    /** 取一个媒体并校验归属（不校验状态）。 */
    public MediaAsset requireOwned(Long tenantId, Long userId, Long assetId) {
        MediaAsset asset = assetMapper.findOwned(tenantId, userId, assetId);
        if (asset == null) {
            throw MediaAudit.mediaNotFound();
        }
        return asset;
    }

    // ------------------------------------------------------------------ 删除

    /**
     * 软删媒体。
     *
     * <p><b>{@code ref_count > 0} 时拒 1809</b>：它还被某条消息引用着，
     * 真删会让那条历史消息变成裂图。用户要删就得先删消息，
     * 这是能解释得通的顺序约束。
     *
     * <p><b>幂等</b>：已删的再删直接返回，不报错。
     */
    @Transactional
    public void delete(Long tenantId, Long userId, Long assetId) {
        // 用「不过滤 deleted_at」的查询：契约要求「已删除再删返回成功」（幂等），
        // 而 findOwned 会把已软删的行当成不存在，于是重复删除会变成 1801。
        MediaAsset asset = assetMapper.findOwnedAnyState(tenantId, userId, assetId);
        if (asset == null) {
            // 查不到只有两种情况：真不存在，或者是别人的。两者都给 1801（404）——
            // 跨租户/跨用户必须与本租户不存在同码，否则「1801 与 200 的区别」
            // 就成了探测别人 id 是否存在的信道（AGENTS §9 第 2 条）。
            //
            // 这里刻意不做「不存在也当成功」的幂等：契约 DELETE 的错误码里有
            // 1801，而幂等条款说的是「已删除再删返回成功」——那指的是下面对
            // STATUS_DELETED 的分支，不是指「任意 id 都返回 200」。
            throw MediaAudit.mediaNotFound();
        }
        if (MediaAsset.STATUS_DELETED.equals(asset.getStatus())) {
            // 已删过：幂等成功，不重复投清理任务
            return;
        }
        if (asset.isReferenced()) {
            throw new BizException(ErrorCode.MEDIA_REFERENCED,
                    "该媒体仍被消息引用，请先删除相关消息",
                    Map.of("refCount", asset.getRefCount()));
        }
        assetMapper.softDelete(tenantId, assetId);

        // 对象本身与派生产物（分析、转写）异步清理：删对象要走网络，
        // 放在请求链路里会让接口的 P99 直接等于 S3 的 P99。
        enqueueCleanup(tenantId, assetId, MediaCleanupTask.REASON_USER_DELETED);
        audit.record(tenantId, userId, MediaAudit.RESOURCE_MEDIA, "media.delete", assetId,
                Map.of("reason", MediaCleanupTask.REASON_USER_DELETED));
        log.info("媒体已软删并投递清理 tenantId={} assetId={}", tenantId, assetId);
    }

    /** 投递一个清理任务（幂等：同一媒体已有进行中任务则不重复投）。 */
    void enqueueCleanup(Long tenantId, Long mediaId, String reason) {
        if (cleanupTaskMapper.countInProgress(mediaId) > 0) {
            return;
        }
        MediaCleanupTask task = new MediaCleanupTask();
        task.setTenantId(tenantId);
        task.setMediaId(mediaId);
        task.setReason(reason);
        task.setStatus(MediaCleanupTask.STATUS_PENDING);
        task.setExecuteAt(Instant.now());
        cleanupTaskMapper.insert(task);

        String payload = JsonSupport.toJson(Map.of(
                "taskId", task.getId(),
                "mediaId", mediaId,
                "tenantId", tenantId,
                "reason", reason));
        jobQueue.enqueue(JobType.MEDIA_CLEANUP, "media-cleanup:" + task.getId(), payload, 5, 3);
    }

    // ------------------------------------------------------------------ 内部

    /** 对象键规则（D-101）：{@code {tenantId}/{yyyy}/{MM}/{uuid}.{ext}}，按 UTC 取年月。 */
    static String newObjectKey(Long tenantId, String ext) {
        java.time.ZonedDateTime now = java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC);
        String suffix = ext == null || ext.isBlank() ? "bin" : ext.toLowerCase(Locale.ROOT);
        return tenantId + "/" + now.getYear()
                + "/" + String.format("%02d", now.getMonthValue())
                + "/" + UUID.randomUUID().toString().replace("-", "") + "." + suffix;
    }

    private static String normalizeType(String raw) {
        if (raw == null || raw.isBlank()) {
            throw BizException.invalidParam("type 不能为空");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case MediaAsset.TYPE_IMAGE -> MediaAsset.TYPE_IMAGE;
            case MediaAsset.TYPE_AUDIO -> MediaAsset.TYPE_AUDIO;
            case MediaAsset.TYPE_FILE -> MediaAsset.TYPE_FILE;
            default -> throw new BizException(ErrorCode.MEDIA_TYPE_UNSUPPORTED,
                    "不支持的媒体类型：" + raw + "（仅支持 IMAGE / AUDIO / FILE）",
                    Map.of("supportedTypes", List.of("IMAGE", "AUDIO", "FILE")));
        };
    }

    private static String normalizeMime(String raw) {
        if (raw == null || raw.isBlank()) {
            throw BizException.invalidParam("mime 不能为空");
        }
        // 去掉 "image/jpeg; charset=..." 里的参数段
        String base = raw.trim().toLowerCase(Locale.ROOT);
        int semi = base.indexOf(';');
        return semi < 0 ? base : base.substring(0, semi).trim();
    }

    private static void requireMimeAllowed(String mediaType, String mime) {
        Set<String> allowed = switch (mediaType) {
            case MediaAsset.TYPE_IMAGE -> IMAGE_MIMES;
            case MediaAsset.TYPE_AUDIO -> AUDIO_MIMES;
            default -> Set.of();
        };
        if (allowed.isEmpty()) {
            throw new BizException(ErrorCode.MEDIA_TYPE_UNSUPPORTED,
                    "本版本仅开放图片与音频上传");
        }
        if (!allowed.contains(mime)) {
            throw new BizException(ErrorCode.MEDIA_TYPE_UNSUPPORTED,
                    "不支持的 MIME 类型：" + mime,
                    Map.of("allowed", allowed.stream().sorted().toList()));
        }
    }

    private static void requireSize(String mediaType, long size, Integer durationMs) {
        if (size <= 0) {
            throw BizException.invalidParam("size 必须大于 0");
        }
        long limit = switch (mediaType) {
            case MediaAsset.TYPE_IMAGE -> MAX_IMAGE_BYTES;
            case MediaAsset.TYPE_AUDIO -> MAX_AUDIO_BYTES;
            default -> MAX_FILE_BYTES;
        };
        if (size > limit) {
            throw new BizException(ErrorCode.MEDIA_TOO_LARGE,
                    "文件超过大小上限：" + size + " > " + limit,
                    Map.of("limitBytes", limit, "actualBytes", size));
        }
        if (MediaAsset.TYPE_AUDIO.equals(mediaType) && durationMs != null
                && durationMs > MAX_AUDIO_DURATION_MS) {
            throw new BizException(ErrorCode.MEDIA_TOO_LARGE,
                    "音频超过时长上限：" + durationMs + "ms > " + MAX_AUDIO_DURATION_MS + "ms",
                    Map.of("limitMs", MAX_AUDIO_DURATION_MS, "actualMs", durationMs));
        }
    }

    private static String requireKey(MediaAsset asset) {
        String key = asset.getObjectKey();
        if (key == null || key.isBlank()) {
            // 早期行的兜底：没有对象键就没法签任何链接
            throw new BizException(ErrorCode.MEDIA_NOT_FOUND,
                    "该媒体缺少对象键，无法访问", Map.of("assetId", asset.getId()));
        }
        return key;
    }

    /** 清理扫描用：过期与长期 PENDING 的资产。 */
    /**
     * 删对象存储里的字节（清理任务用）。
     *
     * <p><b>不吞异常</b>：删失败必须让任务失败重试。这里唯一的例外是
     * 对象本来就不存在——S3 的 DELETE 幂等，重投时会走到这条路径，
     * 把「已经删过了」当失败会让任务一直重试到死信，而该做的事早做完了。
     * {@code S3StorageGateway.delete} 已经把 404 视为成功，所以这里
     * 直接让异常上抛即可。
     */
    public void deleteObject(String objectKey) {
        storage.delete(objectKey);
    }

    public List<Long> listExpired(int limit) {
        return assetMapper.listExpiredIds(limit);
    }
}
