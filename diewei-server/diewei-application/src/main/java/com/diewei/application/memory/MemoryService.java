package com.diewei.application.memory;

import com.diewei.application.chat.JsonSupport;
import com.diewei.common.api.BizException;
import com.diewei.common.api.CursorPage;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.RequestIdHolder;
import com.diewei.common.enums.JobType;
import com.diewei.common.port.ExpiringStore;
import com.diewei.common.port.JobQueue;
import com.diewei.domain.agent.entity.Agent;
import com.diewei.domain.agent.mapper.AgentMapper;
import com.diewei.domain.memory.entity.AgentMemory;
import com.diewei.domain.memory.entity.MemoryDeletionTask;
import com.diewei.domain.memory.entity.MemoryScore;
import com.diewei.domain.memory.entity.MemoryVersion;
import com.diewei.domain.memory.mapper.AgentMemoryMapper;
import com.diewei.domain.memory.mapper.MemoryDeletionTaskMapper;
import com.diewei.domain.memory.mapper.MemoryRetrievalLogMapper;
import com.diewei.domain.memory.mapper.MemoryVersionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 记忆本体的读写（契约「记忆」与「记忆删除」两组里的同步部分）。
 *
 * <p><b>职责边界</b>：本类只管「记忆这条记录本身」——列表、详情、手动新增、用户编辑、
 * 锁定、发起删除任务。确认/拒绝/冲突裁决在 {@link MemoryConfirmService}；
 * 异步执行在 {@code diewei-worker}。拆开的理由不是行数，而是三者的<b>失败语义不同</b>：
 * 同步写要立刻给用户确定答复，异步任务允许多次重试，确认流程要守状态机。
 *
 * <p><b>敏感记忆</b>：列表里 {@code is_sensitive=true} 的正文替换为
 * {@link MemoryViews#SENSITIVE_MASK}，详情接口返回原文。这个差别是契约明写的
 * （「需单独请求详情」），不是疏忽。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryService {

    /** 列表默认页大小（契约 query {@code limit} 的 desc：默认 20）。 */
    static final int PAGE_DEFAULT = 20;
    /** 列表页大小上限（契约 query {@code limit} 的 max：100）。 */
    static final int PAGE_MAX = 100;
    /** 手动新增的正文上限（契约 {@code MemoryCreateRequest.memoryContent} max=1000）。 */
    static final int CONTENT_MAX = 1000;
    /** 槽位键上限（契约 {@code memoryKey} max=64）。 */
    static final int KEY_MAX = 64;
    /** 单次锁定条数上限（契约 {@code MemoryLockRequest.memoryIds} 1~50）。 */
    static final int LOCK_MAX = 50;
    /** 检索 query 上限（契约 {@code MemorySearchRequest.query} max=500）。 */
    static final int QUERY_MAX = 500;
    /** 检索命中数上限（{@code MemorySearchRequest.limit} max=50）。 */
    static final int SEARCH_MAX = 50;
    /** 检索命中数默认值。 */
    static final int SEARCH_DEFAULT = 10;

    /**
     * 向量化失败的冷却键前缀。
     *
     * <p>为什么需要它：本机上游没有可用的 embedding 模型（实测 {@code /v1/embeddings}
     * 对 {@code text-embedding-3-small} 返 404、对对话模型返 500「embedding model not found」）。
     * 若每次检索都去试一次，用户每点一次搜索就要等一次上游超时。冷却期内直接返回 1509
     * 并说明「向量服务当前不可用」，比让前端等到超时更诚实，也不会把失败伪装成「没有相关记忆」。
     */
    static final String EMBED_COOLDOWN_PREFIX = "memory:embed:cooldown:";
    static final Duration EMBED_COOLDOWN_TTL = Duration.ofSeconds(60);

    /** 契约 {@code MemoryType} 的 8 个取值。 */
    static final Set<String> MEMORY_TYPES = Set.of(
            "BASIC_PROFILE", "PREFERENCE", "IMPORTANT_FACT", "RELATIONSHIP",
            "GOAL", "HABIT", "BOUNDARY", "EVENT");

    /** 契约 {@code MemoryLayer} 的 4 个取值。 */
    static final Set<String> LAYERS = Set.of("WORKING", "DAILY", "LONG_TERM", "CORE");

    private final AgentMapper agentMapper;
    private final AgentMemoryMapper memoryMapper;
    private final MemoryVersionMapper versionMapper;
    private final MemoryDeletionTaskMapper deletionTaskMapper;
    private final MemoryRetrievalLogMapper retrievalLogMapper;
    private final JobQueue jobQueue;
    private final ExpiringStore expiringStore;
    private final MemoryVectorizer vectorizer;
    private final MemoryAudit audit;
    private final Clock clock;

    /**
     * 记忆列表（游标分页）。
     *
     * @param cursor 上一页的 {@code nextCursor}，格式 {@code {epochMilli}_{id}}。
     *               刻意不用 {@code updated_at} 的 ISO 字符串：它在 URL 里要转义，
     *               且时区写法一变就解析不了。
     */
    public CursorPage<MemoryViews.MemoryView> list(Long tenantId, Long userId, Long agentId,
                                                   String memoryType, String factStatus, String layerType,
                                                   String cursor, int limit) {
        Agent agent = requireAgent(tenantId, userId, agentId);
        int size = clampLimit(limit);
        long[] parsed = parseCursor(cursor);

        List<AgentMemory> rows = memoryMapper.page(tenantId, agent.getId(),
                upperOrNull(memoryType), upperOrNull(factStatus), upperOrNull(layerType),
                parsed == null ? null : Instant.ofEpochMilli(parsed[0]),
                parsed == null ? null : parsed[1],
                size + 1);

        boolean hasMore = rows.size() > size;
        List<AgentMemory> page = hasMore ? rows.subList(0, size) : rows;
        List<MemoryViews.MemoryView> items = new ArrayList<>(page.size());
        for (AgentMemory memory : page) {
            items.add(MemoryViews.MemoryView.of(memory, Boolean.TRUE.equals(memory.getIsSensitive())));
        }
        String nextCursor = hasMore && !page.isEmpty() ? cursorOf(page.get(page.size() - 1)) : null;
        return CursorPage.of(items, nextCursor);
    }

    /**
     * 记忆详情。
     *
     * <p>这里<b>不遮</b>敏感正文：契约把「看原文」放在详情接口上，是明确的用户动作
     * （用户点开某一条），与列表页「一眼扫过去」的暴露面不同。
     */
    public MemoryViews.MemoryView get(Long tenantId, Long memoryId) {
        return MemoryViews.MemoryView.of(requireById(tenantId, memoryId), false);
    }

    /**
     * 手动新增记忆。
     *
     * <p>契约把语义写死在这里：{@code source_type=MANUAL}、
     * {@code confirmation_status=CONFIRMED}、{@code confidence=1.0}——
     * 用户自己敲进去的内容不需要系统再问一次「要不要记住」。
     *
     * <p>撞槽位（同 Agent + 同类型 + 同 memory_key 已有 ACTIVE）返回 1406，
     * 让前端改走 PATCH：静默覆盖用户手写的记忆是数据损失，静默忽略是交互欺骗。
     */
    @Transactional
    public MemoryViews.MemoryView create(Long tenantId, Long userId, Long agentId,
                                         String memoryType, String memoryKey, String memoryContent,
                                         String layerType, Boolean isSensitive) {
        Agent agent = requireAgent(tenantId, userId, agentId);
        String type = requireMemoryType(memoryType);
        String content = requireContent(memoryContent);
        String key = normalizeKey(memoryKey);
        String layer = normalizeLayer(layerType);

        if (key != null) {
            AgentMemory existing = memoryMapper.findBySlot(tenantId, agent.getId(), type, key);
            if (existing != null) {
                throw new BizException(ErrorCode.MEMORY_SLOT_DUPLICATE,
                        "该槽位已有有效记忆（id=" + existing.getId() + "），请改用编辑接口");
            }
        }

        AgentMemory memory = new AgentMemory();
        memory.setTenantId(tenantId);
        memory.setAgentId(agent.getId());
        memory.setMemoryType(type);
        memory.setMemoryKey(key);
        memory.setMemoryContent(content);
        memory.setConfidence(new BigDecimal("1.000"));
        memory.setLayerType(layer);
        memory.setFactStatus(AgentMemory.FACT_ACTIVE);
        memory.setConfirmationStatus(AgentMemory.CONFIRM_CONFIRMED);
        memory.setSourceType(AgentMemory.SOURCE_MANUAL);
        memory.setIsLocked(Boolean.FALSE);
        memory.setIsSensitive(Boolean.TRUE.equals(isSensitive));
        memory.setReinforceCount(1);
        memory.setVersionNo(1);
        memoryMapper.insert(memory);

        // 建一条 CREATE 版本快照：没有它，这条记忆在「历史版本」里是空白的
        writeVersion(tenantId, memory.getId(), 1, content, memory.getConfidence(),
                MemoryVersion.CHANGE_CREATE, userId, "用户手动新增");

        // 向量化交给异步任务：embedding 上游可能超时/不可用，不能让它拖住 201 响应
        enqueueEmbedding(memory, userId);

        audit.record(tenantId, userId, "memory.create", memory.getId(),
                Map.of("agentId", agent.getId(), "memoryType", type, "slot", key == null ? "" : key));
        return MemoryViews.MemoryView.of(requireById(tenantId, memory.getId()), false);
    }

    /**
     * 用户编辑记忆。
     *
     * <p>契约要求：{@code confidence} 置 1.0、{@code confirmation_status=CONFIRMED}、
     * 写一条 {@code memory_version(USER_EDIT)}。三件事在同一事务里，
     * 因为「改了内容但版本快照没落」会让版本历史说谎。
     *
     * <p>{@code versionNo} 传了才做乐观锁：不传表示「不管当前版本，直接覆盖」
     * （契约 schema 里它是可选的）。
     */
    @Transactional
    public MemoryViews.MemoryView update(Long tenantId, Long userId, Long memoryId,
                                         String memoryContent, String memoryKey, boolean memoryKeyProvided,
                                         String layerType, Boolean isSensitive, Integer versionNo) {
        AgentMemory current = memoryMapper.lockOwned(memoryId, tenantId);
        if (current == null) {
            throw MemoryAudit.notFound();
        }
        if (Boolean.TRUE.equals(current.getIsLocked())) {
            throw new BizException(ErrorCode.MEMORY_LOCKED, "该记忆已锁定，请先解锁再编辑");
        }
        String content = memoryContent == null ? current.getMemoryContent() : requireContent(memoryContent);
        String layer = layerType == null ? current.getLayerType() : normalizeLayer(layerType);
        String key = memoryKeyProvided ? normalizeKey(memoryKey) : current.getMemoryKey();

        int updated = memoryMapper.updateEditable(current.getId(), tenantId, content, key, memoryKeyProvided,
                layer, isSensitive, versionNo);
        if (updated == 0) {
            throw new BizException(ErrorCode.CONFLICT, "该记忆已被其他操作修改，请刷新后重试");
        }
        AgentMemory fresh = requireById(tenantId, memoryId);
        writeVersion(tenantId, memoryId, fresh.getVersionNo(), fresh.getMemoryContent(), fresh.getConfidence(),
                MemoryVersion.CHANGE_USER_EDIT, userId, "用户编辑");
        // 内容变了旧向量就失效：清掉并重新入队，否则检索会命中一段已经不存在的描述
        memoryMapper.clearEmbedding(memoryId, tenantId);
        enqueueEmbedding(fresh, userId);
        audit.record(tenantId, userId, "memory.update", memoryId,
                Map.of("versionNo", fresh.getVersionNo(),
                        "contentChanged", !content.equals(current.getMemoryContent())));
        return MemoryViews.MemoryView.of(fresh, false);
    }

    /**
     * 批量锁定/解锁。
     *
     * <p>契约的 desc 只有一句「锁定后自动更新一律转为待确认建议」，因此这里
     * <b>只改 {@code is_locked}</b>，不动 {@code confirmation_status}——
     * 把已确认的记忆因为「锁定」而退回待确认，会让用户的确认记录凭空消失。
     * 「自动更新转待确认」是抽取任务侧的行为（见 {@code MemoryExtractJobHandler}）。
     *
     * <p>先整体校验归属再更新：只锁一半比直接失败更难排查，也更容易被当成越权成功。
     *
     * @return 更新后的记忆视图（顺序与请求一致）；契约该端点的响应模型是单条
     *         {@code MemoryDto}，调用方取第一条作为代表
     */
    @Transactional
    public List<MemoryViews.MemoryView> lock(Long tenantId, Long userId, Long agentId,
                                             List<Long> memoryIds, boolean locked) {
        Agent agent = requireAgent(tenantId, userId, agentId);
        if (memoryIds == null || memoryIds.isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "memoryIds 不能为空");
        }
        Set<Long> distinct = new LinkedHashSet<>(memoryIds);
        if (distinct.size() != memoryIds.size()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "memoryIds 中存在重复 id");
        }
        if (distinct.size() > LOCK_MAX) {
            throw new BizException(ErrorCode.INVALID_PARAM, "单次最多操作 " + LOCK_MAX + " 条记忆");
        }
        List<Long> ids = new ArrayList<>(distinct);
        List<AgentMemory> found = memoryMapper.listByIds(tenantId, ids);
        if (found.size() != distinct.size()) {
            throw MemoryAudit.notFound();
        }
        // 路径里带 agentId 就必须真的校验：否则拿 A 的接口能锁 B 的记忆，
        // 而租户内跨 Agent 越权在审计里看不出来（都是同一个 user_id）。
        for (AgentMemory memory : found) {
            if (!agent.getId().equals(memory.getAgentId())) {
                throw MemoryAudit.notFound();
            }
        }
        memoryMapper.updateLocked(tenantId, ids, locked);
        audit.record(tenantId, userId, locked ? "memory.lock" : "memory.unlock",
                ids.get(0), Map.of("count", distinct.size()));

        Map<Long, AgentMemory> byId = new LinkedHashMap<>();
        for (AgentMemory memory : memoryMapper.listByIds(tenantId, ids)) {
            byId.put(memory.getId(), memory);
        }
        List<MemoryViews.MemoryView> views = new ArrayList<>(ids.size());
        for (Long id : ids) {
            AgentMemory memory = byId.get(id);
            if (memory != null) {
                views.add(MemoryViews.MemoryView.of(memory, false));
            }
        }
        return views;
    }

    /**
     * 语义检索。
     *
     * <p>流程：query → 向量（同步算，因为要立刻拿来查库）→ pgvector 近邻 → 回表 → 记检索日志。
     *
     * <p><b>检索日志必须落库</b>（{@code memory_retrieval_log}）：它是
     * 「为什么这一轮上下文里出现了这条记忆」的唯一证据。
     *
     * <p>向量服务不可用时抛 1509（502，可重试），不返还空列表假装成功——
     * 「没有找到任何相关记忆」会让用户以为记忆丢了。
     */
    public List<MemoryViews.MemorySearchHitView> search(Long tenantId, Long userId, Long agentId,
                                                        String query, Integer limit, List<String> memoryTypes) {
        Agent agent = requireAgent(tenantId, userId, agentId);
        String text = requireQuery(query);
        int size = limit == null || limit <= 0 ? SEARCH_DEFAULT : Math.min(limit, SEARCH_MAX);
        String cooldownKey = EMBED_COOLDOWN_PREFIX + tenantId + ":" + agent.getId();
        if (expiringStore.get(cooldownKey).isPresent()) {
            throw new BizException(ErrorCode.EMBEDDING_FAILED, "向量服务当前不可用，请稍后再试");
        }

        Instant startedAt = clock.instant();
        MemoryVectorizer.Embedded embedded;
        try {
            embedded = vectorizer.embed(tenantId, userId, agent.getId(), text);
        } catch (RuntimeException e) {
            expiringStore.set(cooldownKey, e.getClass().getSimpleName(), EMBED_COOLDOWN_TTL);
            log.warn("记忆检索向量化失败 tenantId={} agentId={}：{}", tenantId, agent.getId(), e.toString());
            throw new BizException(ErrorCode.EMBEDDING_FAILED, "向量服务当前不可用，请稍后再试");
        }

        List<String> types = normalizeTypes(memoryTypes);
        List<MemoryScore> hits = memoryMapper.searchByVector(tenantId, agent.getId(),
                toVectorLiteral(embedded.vector()), types, size);
        if (hits.isEmpty()) {
            logRetrieval(tenantId, agent.getId(), text, embedded.modelCode(), hits, startedAt);
            return List.of();
        }

        Map<Long, Double> scoreById = new LinkedHashMap<>();
        for (MemoryScore hit : hits) {
            if (hit.getId() != null) {
                scoreById.putIfAbsent(hit.getId(), hit.getScore() == null ? 0D : hit.getScore());
            }
        }
        List<Long> ids = new ArrayList<>(scoreById.keySet());
        // 回表：向量检索只回 id 与分数，正文与状态必须从主表取（可能已被并发改掉）
        Map<Long, AgentMemory> byId = new LinkedHashMap<>();
        for (AgentMemory memory : memoryMapper.listByIds(tenantId, ids)) {
            byId.put(memory.getId(), memory);
        }
        List<MemoryViews.MemorySearchHitView> result = new ArrayList<>(ids.size());
        for (Long id : ids) {
            AgentMemory memory = byId.get(id);
            // 回表缺失说明刚被删除：跳过而不是给个空视图，否则前端会渲染出一条幽灵记忆
            if (memory == null || !memory.injectable()) {
                continue;
            }
            result.add(new MemoryViews.MemorySearchHitView(
                    MemoryViews.MemoryView.of(memory, Boolean.TRUE.equals(memory.getIsSensitive())),
                    scoreById.getOrDefault(id, 0D)));
        }
        logRetrieval(tenantId, agent.getId(), text, embedded.modelCode(), hits, startedAt);
        return result;
    }

    /**
     * 发起删除任务（单条记忆或消息区间）。
     *
     * <p>契约要求「同一目标已有进行中任务时返回该任务（幂等）」——先查在跑的，
     * 命中就直接返回，既不新建也不报 1407。
     *
     * <p>删除是异步的：单条记忆要清来源、清版本、清向量；消息区间可能涉及几十条记忆。
     * 同步做会让「删除」按钮转十几秒，且中途失败没有干净的语义。
     *
     * <p>契约的另一条边界：<b>原聊天记录不删</b>（§13.1 的删除粒度差异），
     * 所以这里只写任务，不动 {@code message}。
     */
    @Transactional
    public MemoryViews.DeletionTaskView createDeletionTask(Long tenantId, Long userId, Long agentId,
                                                           String scopeType, Long targetId,
                                                           Integer rangeFromSeq, Integer rangeToSeq) {
        Agent agent = requireAgent(tenantId, userId, agentId);
        String scope = requireScope(scopeType);

        MemoryDeletionTask running;
        if (MemoryDeletionTask.SCOPE_SINGLE_MEMORY.equals(scope)) {
            if (targetId == null) {
                throw new BizException(ErrorCode.INVALID_PARAM, "SINGLE_MEMORY 必须提供 targetId");
            }
            if (memoryMapper.findOwned(targetId, tenantId) == null) {
                throw MemoryAudit.notFound();
            }
            running = deletionTaskMapper.findInProgress(tenantId, scope, targetId);
        } else {
            if (rangeFromSeq == null || rangeToSeq == null) {
                throw new BizException(ErrorCode.INVALID_PARAM,
                        "MESSAGE_RANGE 必须同时提供 rangeFromSeq 与 rangeToSeq");
            }
            if (rangeFromSeq < 1 || rangeToSeq < rangeFromSeq) {
                throw new BizException(ErrorCode.INVALID_PARAM, "消息区间不合法：需 1 <= rangeFromSeq <= rangeToSeq");
            }
            running = deletionTaskMapper.findInProgressRange(tenantId, agent.getId(),
                    rangeFromSeq.longValue(), rangeToSeq.longValue());
        }
        if (running != null) {
            return MemoryViews.DeletionTaskView.of(running);
        }

        MemoryDeletionTask task = new MemoryDeletionTask();
        task.setTenantId(tenantId);
        task.setUserId(userId);
        task.setAgentId(agent.getId());
        task.setScopeType(scope);
        // target_id 只在单条删除时有意义：区间删除靠 range_* 两列表达（V3:270）
        task.setTargetId(MemoryDeletionTask.SCOPE_SINGLE_MEMORY.equals(scope) ? targetId : null);
        task.setRangeFromSeq(rangeFromSeq == null ? null : rangeFromSeq.longValue());
        task.setRangeToSeq(rangeToSeq == null ? null : rangeToSeq.longValue());
        task.setStatus(MemoryDeletionTask.STATUS_PENDING);
        task.setDeletedMemoryCount(0);
        task.setDeletedMessageCount(0);
        task.setDeletedVectorCount(0);
        task.setExecuteAt(clock.instant());
        task.setRetryCount(0);
        deletionTaskMapper.insert(task);

        boolean queued = enqueueDeletion(task);
        audit.record(tenantId, userId, "memory.delete." + scope.toLowerCase(Locale.ROOT), task.getId(),
                Map.of("agentId", agent.getId(),
                        "targetId", targetId == null ? 0L : targetId,
                        "queued", queued));
        return MemoryViews.DeletionTaskView.of(task);
    }

    /**
     * 删除单条记忆（契约 {@code DELETE /memories/{id}}）。
     *
     * <p>这个接口的路径里没有 {@code agentId}，所以不能复用
     * {@link #createDeletionTask}（它要先按 agentId 校验归属）。归谁所有由
     * {@code memory.tenant_id} 判定：{@code findOwned} 同时过滤租户与软删，
     * 跨租户与不存在一律 1401，不泄露存在性。
     *
     * <p>返回的是<b>删除任务</b>而不是 204：删除要清来源、清版本、清向量，
     * 同步做会让按钮转十几秒且中途失败没有干净语义（见 {@link #createDeletionTask}）。
     */
    @Transactional
    public MemoryViews.DeletionTaskView deleteSingleMemory(Long tenantId, Long userId, Long memoryId) {
        AgentMemory memory = memoryMapper.findOwned(memoryId, tenantId);
        if (memory == null) {
            throw MemoryAudit.notFound();
        }
        MemoryDeletionTask running = deletionTaskMapper.findInProgress(
                tenantId, MemoryDeletionTask.SCOPE_SINGLE_MEMORY, memoryId);
        if (running != null) {
            return MemoryViews.DeletionTaskView.of(running);
        }
        MemoryDeletionTask task = new MemoryDeletionTask();
        task.setTenantId(tenantId);
        task.setUserId(userId);
        task.setAgentId(memory.getAgentId());
        task.setScopeType(MemoryDeletionTask.SCOPE_SINGLE_MEMORY);
        task.setTargetId(memoryId);
        task.setStatus(MemoryDeletionTask.STATUS_PENDING);
        task.setDeletedMemoryCount(0);
        task.setDeletedMessageCount(0);
        task.setDeletedVectorCount(0);
        task.setExecuteAt(clock.instant());
        task.setRetryCount(0);
        deletionTaskMapper.insert(task);

        boolean queued = enqueueDeletion(task);
        audit.record(tenantId, userId, "memory.delete.single_memory", task.getId(),
                Map.of("agentId", memory.getAgentId(), "memoryId", memoryId, "queued", queued));
        return MemoryViews.DeletionTaskView.of(task);
    }

    /** 删除任务详情（跨租户返 1004，与「任务不存在」同码，不泄露存在性）。 */
    public MemoryViews.DeletionTaskView getDeletionTask(Long tenantId, Long taskId) {
        MemoryDeletionTask task = deletionTaskMapper.findOwned(taskId, tenantId);
        if (task == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "删除任务不存在");
        }
        return MemoryViews.DeletionTaskView.of(task);
    }

    /** 删除任务列表（游标倒序；契约 errors 只有 1002，即除登录外不设额外校验失败）。 */
    public CursorPage<MemoryViews.DeletionTaskView> listDeletionTasks(Long tenantId, String cursor, int limit) {
        int size = clampLimit(limit);
        long[] parsed = parseCursor(cursor);
        List<MemoryDeletionTask> rows = deletionTaskMapper.page(tenantId,
                parsed == null ? null : Instant.ofEpochMilli(parsed[0]),
                parsed == null ? null : parsed[1], size + 1);
        boolean hasMore = rows.size() > size;
        List<MemoryDeletionTask> page = hasMore ? rows.subList(0, size) : rows;
        List<MemoryViews.DeletionTaskView> items = new ArrayList<>(page.size());
        for (MemoryDeletionTask task : page) {
            items.add(MemoryViews.DeletionTaskView.of(task));
        }
        String nextCursor = hasMore && !page.isEmpty() ? taskCursorOf(page.get(page.size() - 1)) : null;
        return CursorPage.of(items, nextCursor);
    }

    // ── 供确认服务与任务处理器复用的内部能力 ────────────────────────────

    /** 取 Agent 并校验归属（越权与不存在都是 1202）。 */
    Agent requireAgent(Long tenantId, Long userId, Long agentId) {
        Agent agent = agentMapper.findOwned(agentId, tenantId, userId);
        if (agent == null) {
            throw new BizException(ErrorCode.AGENT_NOT_FOUND, "Agent 不存在或不属于当前账号");
        }
        if (agent.isArchived()) {
            throw new BizException(ErrorCode.AGENT_ARCHIVED, "Agent 已归档，无法操作其记忆");
        }
        return agent;
    }

    /** 按 id 重新读一遍（插入/更新后回读，拿库里的真实默认值）。 */
    AgentMemory requireById(Long tenantId, Long memoryId) {
        AgentMemory memory = memoryMapper.findOwned(memoryId, tenantId);
        if (memory == null) {
            throw MemoryAudit.notFound();
        }
        return memory;
    }

    /** 写一条版本快照。 */
    void writeVersion(Long tenantId, Long memoryId, Integer versionNo, String content, BigDecimal confidence,
                      String changeType, Long changedBy, String reason) {
        MemoryVersion version = new MemoryVersion();
        version.setTenantId(tenantId);
        version.setMemoryId(memoryId);
        version.setVersionNo(versionNo == null ? 1 : versionNo);
        version.setContentSnapshot(content);
        version.setConfidence(confidence);
        version.setChangeType(changeType);
        version.setChangedBy(changedBy);
        version.setChangeReason(reason);
        versionMapper.insert(version);
    }

    /**
     * 删除任务入队，返回是否真入队（同键任务已在跑时为 false）。
     *
     * <p>用 {@link JobType#DELETION} 而不是新造一个 {@code MEMORY_DELETE}：
     * {@code async_job.ck_async_job_type}（V5:91）只有 10 个取值，加类型要新建迁移；
     * 而「删除一批数据」与账号注销在语义上同类，处理器按 payload 里的
     * {@code scopeType} 分派即可。等第 8 批补账号注销时共用同一个处理器。
     */
    boolean enqueueDeletion(MemoryDeletionTask task) {
        return jobQueue.enqueue(JobType.DELETION,
                "memory-deletion:" + task.getId(), deletionPayload(task), 3, 3);
    }

    /** 删除任务的队列载荷。 */
    String deletionPayload(MemoryDeletionTask task) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", task.getId());
        payload.put("tenantId", task.getTenantId());
        payload.put("agentId", task.getAgentId());
        payload.put("scopeType", task.getScopeType());
        if (task.getTargetId() != null) {
            payload.put("targetId", task.getTargetId());
        }
        if (task.getRangeFromSeq() != null) {
            payload.put("rangeFromSeq", task.getRangeFromSeq());
        }
        if (task.getRangeToSeq() != null) {
            payload.put("rangeToSeq", task.getRangeToSeq());
        }
        return JsonSupport.toJson(payload);
    }

    /**
     * 向量化入队。
     *
     * <p>用 {@link JobType#EMBEDDING}（流 {@code stream:kb:embed}）：{@code ck_async_job_type}
     * 里「向量化」只有这一个取值，知识库切片与记忆正文共用一条流，处理器按 payload 里的
     * {@code target} 字段分派（本方法写 {@code target=MEMORY}）。
     *
     * <p>去重键含 memoryId：同一条记忆被连续编辑两次时，只需要算最后一次的向量。
     *
     * <p>{@code userId} 由调用方传进来而不是在载荷里省掉：{@code agent_memory} 没有
     * {@code user_id} 列（归属靠 {@code agent_id}），而 {@code model_usage.user_id}
     * 是 NOT NULL，记账要用它。为了它反查一次 {@code agent} 表不值当——
     * 所有调用方本来就知道自己是谁。
     */
    void enqueueEmbedding(AgentMemory memory, Long userId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("target", "MEMORY");
        payload.put("memoryId", memory.getId());
        payload.put("tenantId", memory.getTenantId());
        payload.put("agentId", memory.getAgentId());
        payload.put("userId", userId);
        jobQueue.enqueue(JobType.EMBEDDING,
                "memory-embedding:" + memory.getId(), JsonSupport.toJson(payload), 4, 3);
    }

    // ── 参数校验与格式转换 ────────────────────────────────────────────

    private static String requireMemoryType(String memoryType) {
        String type = upperOrNull(memoryType);
        if (type == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "memoryType 不能为空");
        }
        if (!MEMORY_TYPES.contains(type)) {
            throw new BizException(ErrorCode.INVALID_PARAM, "memoryType 取值不合法：" + memoryType);
        }
        return type;
    }

    private static String requireContent(String content) {
        String text = content == null ? null : content.trim();
        if (text == null || text.isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "memoryContent 不能为空");
        }
        if (text.length() > CONTENT_MAX) {
            throw new BizException(ErrorCode.INVALID_PARAM, "memoryContent 最多 " + CONTENT_MAX + " 字");
        }
        return text;
    }

    private static String normalizeKey(String key) {
        if (key == null) {
            return null;
        }
        String text = key.trim();
        if (text.isEmpty()) {
            return null;
        }
        if (text.length() > KEY_MAX) {
            throw new BizException(ErrorCode.INVALID_PARAM, "memoryKey 最多 " + KEY_MAX + " 字");
        }
        return text;
    }

    private static String normalizeLayer(String layer) {
        String text = upperOrNull(layer);
        if (text == null) {
            return AgentMemory.LAYER_LONG_TERM;
        }
        if (!LAYERS.contains(text)) {
            throw new BizException(ErrorCode.INVALID_PARAM, "layerType 取值不合法：" + layer);
        }
        return text;
    }

    private static String requireQuery(String query) {
        String text = query == null ? null : query.trim();
        if (text == null || text.isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "query 不能为空");
        }
        if (text.length() > QUERY_MAX) {
            throw new BizException(ErrorCode.INVALID_PARAM, "query 最多 " + QUERY_MAX + " 字");
        }
        return text;
    }

    private static List<String> normalizeTypes(List<String> types) {
        if (types == null || types.isEmpty()) {
            return List.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String type : types) {
            String text = upperOrNull(type);
            if (text == null) {
                continue;
            }
            if (!MEMORY_TYPES.contains(text)) {
                throw new BizException(ErrorCode.INVALID_PARAM, "memoryTypes 取值不合法：" + type);
            }
            normalized.add(text);
        }
        return new ArrayList<>(normalized);
    }

    private static String requireScope(String scopeType) {
        String scope = upperOrNull(scopeType);
        if (scope == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "scopeType 不能为空");
        }
        // 契约只开放两种：FULL_ACCOUNT 走账号注销流程，不从这里发起
        if (!MemoryDeletionTask.SCOPE_SINGLE_MEMORY.equals(scope)
                && !MemoryDeletionTask.SCOPE_MESSAGE_RANGE.equals(scope)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "scopeType 只支持 SINGLE_MEMORY / MESSAGE_RANGE");
        }
        return scope;
    }

    private void logRetrieval(Long tenantId, Long agentId, String query, String embeddingModel,
                              List<MemoryScore> hits, Instant startedAt) {
        try {
            int latency = (int) Duration.between(startedAt, clock.instant()).toMillis();
            BigDecimal top = hits.isEmpty() || hits.get(0).getScore() == null
                    ? null : BigDecimal.valueOf(hits.get(0).getScore());
            retrievalLogMapper.insertLog(tenantId, agentId, null, RequestIdHolder.current(),
                    query, embeddingModel, hits.size(), hits.size(),
                    toPgArray(hits), top, latency);
        } catch (RuntimeException e) {
            // 检索日志是旁路证据：写失败不能把已经算出来的结果撤回
            log.warn("写记忆检索日志失败 tenantId={} agentId={}：{}", tenantId, agentId, e.toString());
        }
    }

    /** 转 {@code {1,2,3}} 文本（列是 {@code BIGINT[]}，空集必须给 {@code {}} 不能给 null）。 */
    private static String toPgArray(List<MemoryScore> hits) {
        if (hits.isEmpty()) {
            return "{}";
        }
        StringBuilder sb = new StringBuilder("{");
        Set<Long> seen = new LinkedHashSet<>();
        for (MemoryScore hit : hits) {
            if (hit.getId() != null) {
                seen.add(hit.getId());
            }
        }
        boolean first = true;
        for (Long id : seen) {
            if (!first) {
                sb.append(',');
            }
            sb.append(id);
            first = false;
        }
        return sb.append('}').toString();
    }

    /** 把 float[] 转成 pgvector 文本字面量 {@code [0.1,0.2,...]}。 */
    static String toVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 10).append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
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

    private static String cursorOf(AgentMemory memory) {
        Instant at = memory.getUpdatedAt() != null ? memory.getUpdatedAt() : memory.getCreatedAt();
        return at.toEpochMilli() + "_" + memory.getId();
    }

    private static String taskCursorOf(MemoryDeletionTask task) {
        Instant at = task.getCreatedAt() != null ? task.getCreatedAt() : task.getExecuteAt();
        return at.toEpochMilli() + "_" + task.getId();
    }

    /** 解析游标，非法即抛 1001（不静默当首页，否则用户会以为翻页成功了）。 */
    private static long[] parseCursor(String cursor) {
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
}
