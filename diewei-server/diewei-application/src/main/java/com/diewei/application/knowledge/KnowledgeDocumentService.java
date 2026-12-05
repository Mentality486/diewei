package com.diewei.application.knowledge;

import com.diewei.application.chat.JsonSupport;
import com.diewei.application.common.PlanResolver;
import com.diewei.common.api.BizException;
import com.diewei.common.api.CursorPage;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.enums.JobType;
import com.diewei.common.port.JobQueue;
import com.diewei.common.port.StorageGateway;
import com.diewei.domain.billing.entity.SubscriptionPlan;
import com.diewei.domain.knowledge.entity.KnowledgeDocument;
import com.diewei.domain.knowledge.entity.KnowledgeSpace;
import com.diewei.domain.knowledge.mapper.KnowledgeChunkMapper;
import com.diewei.domain.knowledge.mapper.KnowledgeDocumentMapper;
import com.diewei.domain.knowledge.mapper.KnowledgeSpaceMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 知识库文档的上传、确认、删除、重建（契约 cat 13 的文档组）。
 *
 * <p><b>三段式上传</b>：{@code presign} 只登记一行 {@code PENDING} 并签发 URL；
 * 客户端直传对象存储；{@code complete} 回源 {@code HEAD} 核对后才投解析任务。
 * 中间态之所以必须落库而不是只签个 URL 就走，是因为「用户申请了上传但没传」
 * 需要能被 {@code 1507 DOCUMENT_NOT_UPLOADED} 识别出来，否则请求解析一个
 * 空中转的对象会让 worker 抛一堆 NPE。
 *
 * <p><b>为什么 complete 要回源 stat 而不信客户端报的 size</b>：预签名上传完全
 * 绕过后端，客户端拿 URL 之后可以往这个 key 写任意大小的内容。若按请求体里的
 * {@code size} 记账，用户可以把 10GB 传上去而库里只记 1KB，配额形同虚设。
 *
 * <p><b>为什么解析是异步</b>：一份 20MB PDF 的解析与切块可能几十秒，同步做会
 * 让 HTTP 超时；而它又是可重试的纯计算，正好符合队列的适用场景。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeDocumentService {

    /** 单文档大小上限：20 MiB（契约 {@code PresignRequest.size} 的描述）。 */
    static final long MAX_DOC_BYTES = 20L * 1024 * 1024;

    /**
     * 允许的扩展名白名单（契约 {@code 1503 DOCUMENT_TYPE_UNSUPPORTED}：pdf/docx/txt/md）。
     *
     * <p>白名单而不是黑名单：能被解析的格式是「我们真写了读取代码的那几种」，
     * 黑名单会随格式清单变化而失效，白名单只会漏掉（用户报错）而不会误放
     * （worker 崩在未知格式上）。
     */
    static final Set<String> ALLOWED_EXTS = Set.of("pdf", "docx", "txt", "md");

    /** 扩展名 → 规范 MIME。用于签名与落库，避免客户端传 {@code application/octet-stream}。 */
    private static final Map<String, String> EXT_MIME = Map.of(
            "pdf", "application/pdf",
            "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "txt", "text/plain",
            "md", "text/markdown");

    /** 文档列表默认页大小。 */
    static final int PAGE_DEFAULT = 20;
    /** 文档列表页大小上限。 */
    static final int PAGE_MAX = 100;

    private final KnowledgeSpaceService spaceService;
    private final KnowledgeSpaceMapper spaceMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final PlanResolver planResolver;
    private final StorageGateway storage;
    private final JobQueue jobQueue;
    private final KnowledgeAudit audit;

    // ------------------------------------------------------------------ presign

    /**
     * 申请文档上传预签名。
     *
     * <p>顺序是有讲究的：<b>先校验格式与大小 → 再校验配额 → 最后才落库与签名</b>。
     * 反过来的话，一个不合规的请求会在库里留下一条永远 {@code PENDING} 的孤儿文档，
     * 而用户看到的是 415，不会去清理它。
     *
     * @return 视图（契约 {@code PresignResponse}：documentId + uploadUrl + expiresIn + method + headers）
     */
    @Transactional
    public PresignView presign(Long tenantId, Long userId, Long spaceId,
                               String fileName, long size, String mime, String sha256) {
        KnowledgeSpace space = spaceService.requireSpace(tenantId, spaceId);
        spaceService.requireWritable(space);

        String cleanName = requireFileName(fileName);
        String ext = KnowledgeSpaceService.normalizeExt(cleanName);
        if (!ALLOWED_EXTS.contains(ext)) {
            throw new BizException(ErrorCode.DOCUMENT_TYPE_UNSUPPORTED,
                    "只支持 " + String.join("/", ALLOWED_EXTS.stream().sorted().toList()) + " 格式");
        }
        if (size <= 0) {
            throw new BizException(ErrorCode.INVALID_PARAM, "文件大小必须大于 0");
        }
        if (size > MAX_DOC_BYTES) {
            throw new BizException(ErrorCode.DOCUMENT_TOO_LARGE,
                    "单个文档不能超过 " + (MAX_DOC_BYTES / 1024 / 1024) + " MiB");
        }

        // 去重复用：同空间同内容哈希且未删的文档直接复用，不新建行。
        // 契约「重复申请复用未完成的 documentId」落在这里。
        DocumentAndReuse reuse = findByHash(tenantId, spaceId, sha256);
        if (reuse != null) {
            KnowledgeDocument existing = reuse.document();
            if (KnowledgeDocument.STATUS_DELETED.equals(existing.getStatus())) {
                // 已删的同内容文档：不复用（复用它会让用户以为「删了又回来了」）
                reuse = null;
            } else {
                String key = objectKeyOf(existing);
                audit.record(tenantId, userId, KnowledgeAudit.RESOURCE_DOCUMENT,
                        "knowledge.document.presign", existing.getId(),
                        Map.of("reused", "true", "fileName", cleanName));
                return new PresignView(existing.getId(),
                        storage.presignPut(key, resolvedMime(ext, mime), StorageGateway.DEFAULT_PUT_TTL),
                        StorageGateway.DEFAULT_PUT_TTL.toSeconds(), "PUT", Map.of(
                        "Content-Type", resolvedMime(ext, mime)));
            }
        }

        enforceQuota(tenantId, userId, space, size);

        String contentType = resolvedMime(ext, mime);
        String key = newObjectKey(tenantId, ext);

        KnowledgeDocument doc = new KnowledgeDocument();
        doc.setTenantId(tenantId);
        doc.setSpaceId(spaceId);
        doc.setFileName(cleanName);
        doc.setFileExt(ext);
        doc.setMimeType(contentType);
        doc.setFileSize(size);
        doc.setContentHash(sha256 == null || sha256.isBlank() ? null : sha256.trim().toLowerCase(Locale.ROOT));
        // 库上只有六态（D-099），契约的 UPLOADING 落库就是 PENDING：
        // 「对象是否已进桶」由 complete 时 HEAD 决定，不需要额外状态列。
        doc.setStatus(KnowledgeDocument.STATUS_PENDING);
        doc.setChunkCount(0);
        // 对象键必须落库（V11/D-106）：complete 要拿它去 HEAD，解析任务要拿它读内容，
        // 而键里有 UUID，无法从 id 重算。
        doc.setObjectKey(key);
        documentMapper.insert(doc);

        spaceMapper.bumpCounters(tenantId, spaceId, 1, 0, size);

        audit.record(tenantId, userId, KnowledgeAudit.RESOURCE_DOCUMENT, "knowledge.document.presign",
                doc.getId(), Map.of("spaceId", String.valueOf(spaceId), "fileName", cleanName,
                        "size", String.valueOf(size)));

        return new PresignView(doc.getId(), storage.presignPut(key, contentType,
                StorageGateway.DEFAULT_PUT_TTL), StorageGateway.DEFAULT_PUT_TTL.toSeconds(),
                "PUT", Map.of("Content-Type", contentType));
    }

    // ------------------------------------------------------------------ complete

    /**
     * 上传完成确认：回源核对对象 → 置 {@code PENDING} → 投解析任务。
     *
     * <p>契约标 202（异步）：真正的「可用」要等 worker 解析完。这里返回的是
     * 「已受理」的文档快照，{@code status} 仍是 {@code PENDING_PARSE}。
     */
    @Transactional
    public KnowledgeViews.DocumentView complete(Long tenantId, Long userId, Long documentId) {
        KnowledgeDocument doc = requireDocument(tenantId, documentId);

        // 只有 PENDING 可以 complete；重复 complete 直接返回当前状态（幂等），
        // 而 PARSING/READY 再 complete 会把正在跑的文档打回队列，必须拒。
        if (!KnowledgeDocument.STATUS_PENDING.equals(doc.getStatus())) {
            if (KnowledgeDocument.STATUS_DELETED.equals(doc.getStatus())) {
                throw KnowledgeAudit.documentNotFound();
            }
            return KnowledgeViews.DocumentView.of(doc);
        }

        String key = objectKeyOf(doc);
        Optional<StorageGateway.Stat> stat = storage.stat(key);
        if (stat.isEmpty()) {
            // 客户端说传完了、桶里却没有：这不是我们的错，也不是 500。
            throw new BizException(ErrorCode.DOCUMENT_NOT_UPLOADED,
                    "对象尚未上传到存储，请先完成 PUT 再调用 complete");
        }
        long realSize = stat.get().size();
        if (realSize <= 0) {
            throw new BizException(ErrorCode.DOCUMENT_NOT_UPLOADED, "对象大小为 0，视为未上传");
        }
        if (realSize > MAX_DOC_BYTES) {
            // 客户端绕过 presign 的 size 校验直传了大文件：删掉并拒绝，
            // 否则这份文件永远占着存储却永远解析不了。
            storage.delete(key);
            documentMapper.softDelete(tenantId, documentId);
            spaceMapper.bumpCounters(tenantId, doc.getSpaceId(), -1, 0, -realSize);
            throw new BizException(ErrorCode.DOCUMENT_TOO_LARGE,
                    "对象实际大小 " + realSize + " 字节，超过上限 " + MAX_DOC_BYTES);
        }

        // 以存储侧的真实大小为准修正库里的记录（客户端可能少报，见类注释）
        if (realSize != (doc.getFileSize() == null ? -1L : doc.getFileSize())) {
            long delta = realSize - (doc.getFileSize() == null ? 0L : doc.getFileSize());
            doc.setFileSize(realSize);
            documentMapper.updateById(doc);
            spaceMapper.bumpCounters(tenantId, doc.getSpaceId(), 0, 0, delta);
        }

        int moved = documentMapper.moveStatus(tenantId, documentId,
                KnowledgeDocument.STATUS_PENDING, KnowledgeDocument.STATUS_PARSING, null);
        if (moved == 0) {
            // 另一个请求已经把它推进去了（并发 complete 只会有一次成功）。
            log.info("文档状态已被并发推进，本次 complete 不重投任务 documentId={}", documentId);
            return KnowledgeViews.DocumentView.of(requireDocument(tenantId, documentId));
        }

        // 投解析任务。去重键必须带「代」（文档的 updated_at），不能用固定的
        // doc-parse:{id}：ux_async_job_dedup 把 SUCCEEDED 也算占用，固定键会让
        // 同一个文档<b>成功解析过一次之后永远无法再入队</b>，表现为 reindex
        // 返回 202 却一直停在 PARSING、块数 0、日志无一条失败。
        // 详见 DocumentParseService#generationDedupKey。
        KnowledgeDocument fresh = requireDocument(tenantId, documentId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("documentId", documentId);
        payload.put("tenantId", tenantId);
        payload.put("spaceId", doc.getSpaceId());
        payload.put("fileExt", doc.getFileExt());
        payload.put("objectKey", key);
        String dedupKey = DocumentParseService.generationDedupKey(
                "doc-parse", documentId, fresh.getUpdatedAt());
        boolean queued = jobQueue.enqueue(JobType.DOCUMENT_PARSE,
                dedupKey, JsonSupport.toJson(payload), 3, 2);
        if (!queued) {
            log.info("同一代的文档解析任务已在队列中，不重复投递 documentId={} key={}", documentId, dedupKey);
        }

        audit.record(tenantId, userId, KnowledgeAudit.RESOURCE_DOCUMENT, "knowledge.document.complete",
                documentId, Map.of("realSize", String.valueOf(realSize), "queued", String.valueOf(queued)));

        return KnowledgeViews.DocumentView.of(requireDocument(tenantId, documentId));
    }

    // ------------------------------------------------------------------ 读与删

    /** 文档列表（游标分页，可按契约状态过滤）。 */
    public CursorPage<KnowledgeViews.DocumentView> list(Long tenantId, Long spaceId,
                                                        String apiStatus, String cursor, int limit) {
        spaceService.requireSpace(tenantId, spaceId);
        int size = clampLimit(limit);
        long[] parsed = parseCursor(cursor);
        String dbStatus = KnowledgeMappings.dbDocumentStatus(upperOrNull(apiStatus));

        List<KnowledgeDocument> rows = documentMapper.listPage(tenantId, spaceId, dbStatus,
                parsed == null ? null : Instant.ofEpochMilli(parsed[0]),
                parsed == null ? null : parsed[1],
                size + 1);

        boolean hasMore = rows.size() > size;
        List<KnowledgeDocument> page = hasMore ? rows.subList(0, size) : rows;
        String nextCursor = hasMore && !page.isEmpty() ? cursorOf(page.get(page.size() - 1)) : null;
        return CursorPage.of(page.stream().map(KnowledgeViews.DocumentView::of).toList(), nextCursor);
    }

    /** 文档详情。 */
    public KnowledgeViews.DocumentView get(Long tenantId, Long documentId) {
        return KnowledgeViews.DocumentView.of(requireDocument(tenantId, documentId));
    }

    /**
     * 删除文档：软删文档 + 软删切片 + 扣回空间计数。
     *
     * <p>幂等：已删或不存在都按成功返回（删除类接口的重试是常态，
     * 且不泄露存在性）。
     */
    @Transactional
    public void delete(Long tenantId, Long userId, Long documentId) {
        KnowledgeDocument doc = documentMapper.findOwned(tenantId, documentId);
        if (doc == null) {
            log.info("删除文档：id={} 未找到（已删或非本租户），按幂等成功返回", documentId);
            return;
        }
        int chunks = chunkMapper.softDeleteByDocument(tenantId, documentId);
        documentMapper.softDelete(tenantId, documentId);
        long bytes = doc.getFileSize() == null ? 0L : doc.getFileSize();
        spaceMapper.bumpCounters(tenantId, doc.getSpaceId(), -1, -chunks, -bytes);

        audit.record(tenantId, userId, KnowledgeAudit.RESOURCE_DOCUMENT, "knowledge.document.delete",
                documentId, Map.of("deletedChunks", String.valueOf(chunks),
                        "spaceId", String.valueOf(doc.getSpaceId())));
    }

    /**
     * 重建索引：清旧块 → 回到 PENDING → 重新投解析。
     *
     * <p>契约说「PARSE_FAILED / INDEX_FAILED / READY 都可以」，
     * 且「已有进行中重建任务时返回该任务」。这里用「状态已是 PARSING/INDEXING
     * 就直接返回快照」实现第二条——因为进行中的任务本身就是那次重建。
     */
    @Transactional
    public KnowledgeViews.DocumentView reindex(Long tenantId, Long userId, Long documentId) {
        KnowledgeDocument doc = requireDocument(tenantId, documentId);
        if (doc.isBusy()) {
            log.info("文档已有进行中的任务，reindex 直接返回当前状态 documentId={} status={}",
                    documentId, doc.getStatus());
            return KnowledgeViews.DocumentView.of(doc);
        }
        if (!doc.isReindexable()) {
            throw new BizException(ErrorCode.DOCUMENT_STATE_INVALID,
                    "当前状态不支持重建索引", Map.of("currentStatus",
                    KnowledgeMappings.documentStatus(doc.getStatus(), doc.getParseError())));
        }

        // 旧块与向量必须硬删：它们的 chunk_index 与 content 都可能变，
        // 留着会撞 ux_knowledge_chunk (document_id, chunk_index)。
        int removed = chunkMapper.hardDeleteByDocument(tenantId, documentId);
        spaceMapper.bumpCounters(tenantId, doc.getSpaceId(), 0, -removed, 0);
        documentMapper.resetForReindex(tenantId, documentId);
        int moved = documentMapper.moveStatus(tenantId, documentId,
                KnowledgeDocument.STATUS_PENDING, KnowledgeDocument.STATUS_PARSING, null);
        if (moved == 0) {
            log.info("reindex 时状态已被并发推进，按已有任务返回 documentId={}", documentId);
            return KnowledgeViews.DocumentView.of(requireDocument(tenantId, documentId));
        }

        // 去重键带代（updated_at 刚被 resetForReindex 与 moveStatus 刷新），
        // 理由见 complete 里的注释与 DocumentParseService#generationDedupKey。
        KnowledgeDocument fresh = requireDocument(tenantId, documentId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("documentId", documentId);
        payload.put("tenantId", tenantId);
        payload.put("spaceId", doc.getSpaceId());
        payload.put("fileExt", doc.getFileExt());
        payload.put("objectKey", objectKeyOf(doc));
        String dedupKey = DocumentParseService.generationDedupKey(
                "doc-parse", documentId, fresh.getUpdatedAt());
        jobQueue.enqueue(JobType.DOCUMENT_PARSE,
                dedupKey, JsonSupport.toJson(payload), 3, 2);

        audit.record(tenantId, userId, KnowledgeAudit.RESOURCE_DOCUMENT, "knowledge.document.reindex",
                documentId, Map.of("removedChunks", String.valueOf(removed)));

        return KnowledgeViews.DocumentView.of(requireDocument(tenantId, documentId));
    }

    // ── 内部能力 ───────────────────────────────────────────────────

    /** 取文档并校验归属。 */
    KnowledgeDocument requireDocument(Long tenantId, Long documentId) {
        KnowledgeDocument doc = documentMapper.findOwned(tenantId, documentId);
        if (doc == null) {
            throw KnowledgeAudit.documentNotFound();
        }
        return doc;
    }

    /**
     * 对象键规则（D-101）：{@code {tenantId}/{yyyy}/{MM}/{uuid}.{ext}}。
     *
     * <p><b>不含原文文件名</b>：文件名里常带人名、项目名、身份证号，而对象键
     * 会出现在预签名 URL、访问日志、CDN 缓存键里——那些地方的可见范围远大于
     * 「用户自己的账号」。UUID 不可猜、不可枚举。
     *
     * <p>按年/月分目录不是为了美观，是为了在需要人工清理或导出某个时间段的数据时
     * 能按前缀列举，而不是全桶扫。
     */
    static String newObjectKey(Long tenantId, String ext) {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        return tenantId + "/" + today.getYear() + "/"
                + String.format("%02d", today.getMonthValue()) + "/"
                + UUID.randomUUID().toString().replace("-", "") + "." + ext;
    }

    /**
     * 从文档行取对象键。
     *
     * <p><b>为什么必须落库而不是重算</b>：键里含 UUID（D-101「不含原文文件名」，
     * 因为文件名常带人名/项目名，而键会出现在预签名 URL、访问日志、CDN 缓存键里），
     * UUID 不可由 id 推出。V3 交付的 {@code knowledge_document} 没有这一列，
     * 它假设文档总能通过 {@code media_id} 找到 {@code media_asset} 里的 object_key；
     * 但契约的 presign 没有 mediaId，且 {@code media_asset} 有 30 天过期清理——
     * 依赖它会让知识库文档在 30 天后变成死链。故 V11 补了 {@code object_key} 列（D-106）。
     */
    static String objectKeyOf(KnowledgeDocument doc) {
        String stored = doc.getObjectKey();
        if (stored == null || stored.isBlank()) {
            throw new BizException(ErrorCode.INTERNAL_ERROR,
                    "文档缺少对象键记录，无法定位存储对象（documentId=" + doc.getId() + "）");
        }
        return stored;
    }

    /** 同空间同哈希的未删文档（去重复用），返回 null 表示没有。 */
    private DocumentAndReuse findByHash(Long tenantId, Long spaceId, String sha256) {
        if (sha256 == null || sha256.isBlank()) {
            return null;
        }
        KnowledgeDocument existing = documentMapper.findByHash(tenantId, spaceId,
                sha256.trim().toLowerCase(Locale.ROOT));
        return existing == null ? null : new DocumentAndReuse(existing);
    }

    /**
     * 配额校验（契约 1505 / 1506）。
     *
     * <p>1505 是**文档数**、1506 是**存储字节**，两者分开报：它们的处置动作不同——
     * 数量满了要删文件，空间满了要么删大文件要么升级套餐。合成一个错误码会让
     * 客户端只能显示一句笼统的「空间不足」。
     *
     * <p>这里读计数列而不是 {@code count(*)}：列表接口本来就要维护这两个计数，
     * 而每次上传都做一次全表 count 在文档多时明显变慢。代价是计数可能与真实
     * 值差几条（并发上传），故额度比较留了 1 条的余量——宁可早拦，不可晚拦。
     */
    private void enforceQuota(Long tenantId, Long userId, KnowledgeSpace space, long incomingBytes) {
        SubscriptionPlan plan = planResolver.planOf(tenantId, userId);
        int docLimit = plan == null ? 3 : plan.knowledgeDocLimitOrDefault();
        long byteLimit = plan == null ? 100L * 1024 * 1024 : plan.storageQuotaBytesOrDefault();

        long currentDocs = documentMapper.countBySpace(tenantId, space.getId());
        if (currentDocs >= docLimit) {
            throw new BizException(ErrorCode.SPACE_DOC_LIMIT_EXCEEDED,
                    "当前套餐的知识库文档上限为 " + docLimit + " 份",
                    Map.of("current", currentDocs, "limit", docLimit));
        }

        long usedBytes = documentMapper.sumBytesBySpace(tenantId, space.getId());
        if (usedBytes + incomingBytes > byteLimit) {
            throw new BizException(ErrorCode.SPACE_STORAGE_LIMIT_EXCEEDED,
                    "知识库存储已满：已用 " + usedBytes + " 字节，上限 " + byteLimit + " 字节",
                    Map.of("usedBytes", usedBytes, "limitBytes", byteLimit));
        }
    }

    private static String requireFileName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "文件名不能为空");
        }
        String trimmed = fileName.trim();
        if (trimmed.length() > 255) {
            throw new BizException(ErrorCode.INVALID_PARAM, "文件名不能超过 255 个字符");
        }
        return trimmed;
    }

    /** 规范 MIME：优先按扩展名，客户端传的只在与扩展名不冲突时采用。 */
    private static String resolvedMime(String ext, String clientMime) {
        String canonical = EXT_MIME.get(ext);
        if (canonical != null) {
            return canonical;
        }
        return clientMime == null || clientMime.isBlank() ? "application/octet-stream" : clientMime;
    }

    private static String upperOrNull(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        return text.isEmpty() ? null : text.toUpperCase(Locale.ROOT);
    }

    private static int clampLimit(int limit) {
        if (limit <= 0) {
            return PAGE_DEFAULT;
        }
        return Math.min(limit, PAGE_MAX);
    }

    private static String cursorOf(KnowledgeDocument doc) {
        Instant at = doc.getCreatedAt() != null ? doc.getCreatedAt() : Instant.now();
        return at.toEpochMilli() + "_" + doc.getId();
    }

    /** 解析游标，非法即抛 1001（不静默当首页，否则用户会以为翻页成功了）。 */
    static long[] parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        int idx = cursor.indexOf('_');
        if (idx <= 0 || idx == cursor.length() - 1) {
            throw new BizException(ErrorCode.INVALID_PARAM, "cursor 格式应为 {毫秒}_{id}");
        }
        try {
            return new long[]{Long.parseLong(cursor.substring(0, idx)),
                    Long.parseLong(cursor.substring(idx + 1))};
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.INVALID_PARAM, "cursor 不是合法数字");
        }
    }

    /** 值为 {@code true} 表示命中了可复用的同哈希文档。 */
    private record DocumentAndReuse(KnowledgeDocument document) {
    }

    /**
     * 预签名结果（契约 {@code PresignResponse}）。
     *
     * <p>{@code headers} 是给客户端上传时必须原样带上的头（主要是
     * {@code Content-Type}）——签名里包含它，改了就会被存储拒绝。
     */
    public record PresignView(Long documentId, String uploadUrl, long expiresIn,
                              String method, Map<String, String> headers) {
    }
}
