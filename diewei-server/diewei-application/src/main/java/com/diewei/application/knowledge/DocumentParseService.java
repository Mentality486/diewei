package com.diewei.application.knowledge;

import com.diewei.common.api.BizException;
import com.diewei.common.port.JobQueue;
import com.diewei.common.port.StorageGateway;
import com.diewei.common.enums.JobType;
import com.diewei.domain.knowledge.entity.KnowledgeChunk;
import com.diewei.domain.knowledge.entity.KnowledgeDocument;
import com.diewei.domain.knowledge.mapper.KnowledgeChunkMapper;
import com.diewei.domain.knowledge.mapper.KnowledgeDocumentMapper;
import com.diewei.domain.knowledge.mapper.KnowledgeSpaceMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 文档解析与切块（{@code DOCUMENT_PARSE} 任务的实际逻辑）。
 *
 * <p><b>为什么解析放在 application 而不是 worker</b>：这是业务能力而不是
 * 调度细节。第 8 批的「导出」与第 9 批的「后台文档预览」都要解析同一份
 * 文件，把它们复制进 worker 就等于复制一份 PDFBox 调用与切块参数，
 * 而副本一定会漂移。worker 只做「取载荷 → 调这里」。
 *
 * <p><b>解析与向量化分成两个任务</b>（D-102）：解析取决于文件本身
 * （PDFBox 的版本、扫描件有没有文字层），向量化取决于上游模型
 * （本环境没有 embedding 上游，会一直失败）。合成一个任务的话，
 * 「本环境能验证解析、不能验证向量化」这件事就无法表达——
 * 它们会一起变成 FAILED，看不出是哪一步坏了。
 *
 * <p><b>切块参数 800 字符 / 重叠 120</b>：一份 A4 纸的一页正文约
 * 1500~2000 字符，800 让每块大约半页，检索命中后给用户的上下文
 * 刚好能读；120 的重叠保证跨块的句子不会被切断（句长中位数远小于 120）。
 * 这两个数不追求最优，追求「可解释」——它写在这里，改的时候有据可依。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentParseService {

    /** 每块目标字符数。 */
    public static final int CHUNK_SIZE = 800;
    /** 相邻块重叠字符数。 */
    public static final int CHUNK_OVERLAP = 120;
    /** 单篇文档块数上限：500 块 × 800 字符 = 40 万字符，超过这个量的文档
     *  即使解析成功也检索不动（每次检索要算 500 次距离），而且存储账单会失控。 */
    public static final int MAX_CHUNKS = 500;

    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final KnowledgeSpaceMapper spaceMapper;
    private final StorageGateway storage;
    private final JobQueue jobQueue;
    private final DocumentFailureRecorder failureRecorder;

    /**
     * 解析一篇文档并切块，成功后投向量化任务。
     *
     * <p>前置条件：文档状态为 {@code PARSING}（由 {@code complete} 或
     * {@code reindex} 置入）。本方法处理完会把它推到 {@code INDEXING} 或 {@code FAILED}。
     *
     * @return 切出的块数
     */
    @Transactional
    public int parseAndChunk(Long tenantId, Long documentId) {
        KnowledgeDocument document = documentMapper.findOwned(tenantId, documentId);
        if (document == null) {
            // 任务可能在文档被删之后才被消费。不是错误：删除是用户意图，
            // 任务本身只是「叫醒信号」，目标没了就该安静退出。
            log.info("文档已不存在，跳过解析 tenantId={} documentId={}", tenantId, documentId);
            return 0;
        }
        String status = document.getStatus();
        if (KnowledgeDocument.STATUS_READY.equals(status)) {
            log.debug("文档已是 READY，跳过解析 documentId={}", documentId);
            return document.getChunkCount() == null ? 0 : document.getChunkCount();
        }
        if (KnowledgeDocument.STATUS_DELETED.equals(status)) {
            log.info("文档已删除，跳过解析 documentId={}", documentId);
            return 0;
        }

        String key = document.getObjectKey();
        if (key == null || key.isBlank()) {
            return fail(tenantId, documentId, KnowledgeDocument.ERROR_PREFIX_PARSE
                    + "文档没有对象键，无法读取原文件");
        }

        byte[] raw;
        try {
            raw = storage.read(key);
        } catch (RuntimeException e) {
            return fail(tenantId, documentId, KnowledgeDocument.ERROR_PREFIX_PARSE
                    + "读取原文件失败：" + e.getMessage());
        }

        String text;
        try {
            text = extractText(raw, document.getFileExt());
        } catch (RuntimeException e) {
            return fail(tenantId, documentId, KnowledgeDocument.ERROR_PREFIX_PARSE
                    + "解析失败：" + e.getMessage());
        }
        if (text == null || text.isBlank()) {
            return fail(tenantId, documentId, KnowledgeDocument.ERROR_PREFIX_PARSE
                    + "文档没有可提取的文字（可能是扫描件，需要 OCR）");
        }

        List<String> pieces = split(text);
        if (pieces.isEmpty()) {
            return fail(tenantId, documentId, KnowledgeDocument.ERROR_PREFIX_PARSE
                    + "切块后没有内容");
        }
        if (pieces.size() > MAX_CHUNKS) {
            return fail(tenantId, documentId, KnowledgeDocument.ERROR_PREFIX_PARSE
                    + "文档过长（切出 " + pieces.size() + " 块，上限 " + MAX_CHUNKS + "）");
        }

        // 幂等：重投时旧块还在，先清掉再写，否则撞 ux_knowledge_chunk。
        chunkMapper.hardDeleteByDocument(tenantId, documentId);

        int index = 0;
        for (String piece : pieces) {
            KnowledgeChunk chunk = new KnowledgeChunk();
            chunk.setTenantId(tenantId);
            chunk.setSpaceId(document.getSpaceId());
            chunk.setDocumentId(documentId);
            chunk.setChunkIndex(index++);
            chunk.setContent(piece);
            chunk.setTokenCount(estimateTokens(piece));
            chunkMapper.insert(chunk);
        }

        int tokenCount = pieces.stream().mapToInt(DocumentParseService::estimateTokens).sum();
        if (documentMapper.markReady(tenantId, documentId, pieces.size(), tokenCount) == 0) {
            // 不是致命错误：状态可能在别处被推进（例如用户手动删了）。
            log.warn("切块完成但状态推进为 0 行 documentId={} status={}", documentId, status);
        }
        // 空间级计数必须在这里同步（增量 = 本次块数 - 之前块数）。
        // 之前只在 docCount/totalBytes 上动了手，chunkCount 一直停在 0，
        // 表现为「文档详情说有 12 块、空间卡片说 0 块」——两个页面互相矛盾，
        // 而两处读的都是库里的真实列，只是这一处没人维护它。
        int previous = document.getChunkCount() == null ? 0 : document.getChunkCount();
        spaceMapper.bumpCounters(tenantId, document.getSpaceId(), 0, pieces.size() - previous, 0);

        jobQueue.enqueue(JobType.EMBEDDING, generationDedupKey("chunk-embed", documentId, document.getUpdatedAt()),
                embeddingPayload(tenantId, document.getSpaceId(), documentId), 4, 3);
        log.info("文档解析完成 documentId={} chunks={} tokens={}", documentId, pieces.size(), tokenCount);
        return pieces.size();
    }

    /** 向量化任务载荷。{@code target=CHUNK} 与记忆的 {@code target=MEMORY} 区分。 */
    static String embeddingPayload(Long tenantId, Long spaceId, Long documentId) {
        return "{\"target\":\"CHUNK\",\"tenantId\":" + tenantId
                + ",\"spaceId\":" + spaceId + ",\"documentId\":" + documentId + "}";
    }

    /**
     * 任务去重键：{@code 前缀:文档id:代}.
     *
     * <p><b>为什么要带「代」</b>：{@code ux_async_job_dedup} 把
     * {@code status IN ('PENDING','RUNNING','SUCCEEDED')} 全部算作占用。
     * 用固定键 {@code doc-parse:60} 时，一个文档<b>只要成功解析过一次</b>，
     * 那一行就永久占着这个键 —— 后续 reindex 的入队会被
     * {@code DO NOTHING} 静默吃掉：接口返回 202、文档停在 {@code PARSING}、
     * 块数为 0，而日志里连一条失败都没有（实测就是这么坏的，见冒烟 17）。
     *
     * <p>「代」取文档的 {@code updated_at}：每次 {@code complete}/{@code reindex}
     * 的状态迁移都会刷新它，所以新一代必然得到新键；同一次迁移里的并发调用
     * 读到同一个值，去重语义在「同一代」内依然成立。
     */
    static String generationDedupKey(String prefix, Long documentId, java.time.Instant generation) {
        long stamp = generation == null ? 0L : generation.toEpochMilli();
        return prefix + ":" + documentId + ":" + stamp;
    }

    /**
     * 从字节里提取纯文本。
     *
     * <p>PDFBox 用 2.x 的 {@code PDDocument.load}（3.x 改成了
     * {@code Loader.loadPDF}）。本地仓库只有 2.0.4，升 3.x 要同时改这里。
     */
    static String extractText(byte[] raw, String ext) {
        String lower = ext == null ? "" : ext.toLowerCase(java.util.Locale.ROOT);
        return switch (lower) {
            case "pdf" -> extractPdf(raw);
            case "docx" -> extractDocx(raw);
            case "txt", "md" -> new String(raw, StandardCharsets.UTF_8);
            default -> throw new IllegalStateException("不支持的文档类型：" + ext);
        };
    }

    private static String extractPdf(byte[] raw) {
        try (PDDocument document = PDDocument.load(raw)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            return stripper.getText(document);
        } catch (IOException e) {
            throw new IllegalStateException("PDF 无法解析：" + e.getMessage(), e);
        }
    }

    private static String extractDocx(byte[] raw) {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(raw));
             XWPFWordExtractor extractor = new XWPFWordExtractor(document)) {
            return extractor.getText();
        } catch (IOException e) {
            throw new IllegalStateException("DOCX 无法解析：" + e.getMessage(), e);
        }
    }

    /**
     * 按 {@code CHUNK_SIZE} 切块，相邻块重叠 {@code CHUNK_OVERLAP}。
     *
     * <p>尽量在句子边界断开：找到窗口末尾往前 {@code CHUNK_OVERLAP} 范围内的
     * 最后一个句末标点，从那里切。找不到就硬切——硬切会产生半句话，
     * 但比丢掉内容好。
     */
    static List<String> split(String text) {
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (normalized.isEmpty()) {
            return List.of();
        }
        List<String> pieces = new ArrayList<>();
        int start = 0;
        int length = normalized.length();
        while (start < length) {
            int end = Math.min(start + CHUNK_SIZE, length);
            if (end < length) {
                int boundary = lastSentenceBoundary(normalized, end - CHUNK_OVERLAP, end);
                if (boundary > start + CHUNK_OVERLAP) {
                    end = boundary;
                }
            }
            // 刻意不对单块 trim()：trim 会把块首/块尾的空白吃掉，而「前块末尾
            // 120 字 == 后块开头 120 字」这个重叠保证是按字符位置算的，一 trim
            // 就对不上了——表现为「切块看起来有重叠，但按内容比对一块都不重叠」。
            // 整篇文本在最上面已经 trim 过，首块不会有前导空白；中间块的空白
            // 属于原文，保留它是诚实的。
            String piece = normalized.substring(start, end);
            if (!piece.isBlank()) {
                pieces.add(piece);
            }
            if (end >= length) {
                break;
            }
            start = Math.max(start + 1, end - CHUNK_OVERLAP);
        }
        return pieces;
    }

    /** 在 {@code [from, to)} 里从后往前找第一个句末标点，返回它之后的位置。 */
    private static int lastSentenceBoundary(String text, int from, int to) {
        int lower = Math.max(0, from);
        for (int i = to - 1; i >= lower; i--) {
            char c = text.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '\n'
                    || c == '.' || c == '!' || c == '?') {
                return i + 1;
            }
        }
        return -1;
    }

    /**
     * 粗略 token 估算：中文约 1 字 1 token，英文约 4 字符 1 token。
     *
     * <p>刻意不引 tiktoken：它带 2MB 词典、要联网下模型文件，
     * 而这个数字只用于「这篇文档多大」的展示与配额提示，差 20% 无所谓。
     */
    static int estimateTokens(String text) {
        int cjk = 0;
        int other = 0;
        for (int i = 0; i < text.length(); i++) {
            if (isCjk(text.charAt(i))) {
                cjk++;
            } else {
                other++;
            }
        }
        return cjk + Math.max(1, other / 4);
    }

    private static boolean isCjk(char c) {
        return (c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3000 && c <= 0x303F)
                || (c >= 0xFF00 && c <= 0xFFEF);
    }

    private int fail(Long tenantId, Long documentId, String message) {
        String sanitized = KnowledgeMappings.sanitize(message, 500);
        // 必须走出外层事务去写：本方法是 @Transactional 的，紧接着就要抛异常让
        // worker 重试，同事务里的写入会跟着回滚——状态会停在 PARSING，
        // 而 parse_error 是空的，实测就是这么坏掉的（见 DocumentFailureRecorder）。
        failureRecorder.markParseFailed(tenantId, documentId, sanitized);
        // 抛异常而不是返回 0：让 WorkerRuntime 走重试与死信。
        throw new BizException(com.diewei.common.api.ErrorCode.DOCUMENT_PARSE_FAILED, sanitized);
    }
}
