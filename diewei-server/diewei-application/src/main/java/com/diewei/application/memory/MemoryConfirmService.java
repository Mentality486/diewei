package com.diewei.application.memory;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.agent.entity.Agent;
import com.diewei.domain.agent.mapper.AgentMapper;
import com.diewei.domain.memory.entity.AgentMemory;
import com.diewei.domain.memory.entity.MemoryConflict;
import com.diewei.domain.memory.entity.MemoryConfirmation;
import com.diewei.domain.memory.entity.MemorySource;
import com.diewei.domain.memory.entity.MemoryVersion;
import com.diewei.domain.memory.mapper.AgentMemoryMapper;
import com.diewei.domain.memory.mapper.MemoryConflictMapper;
import com.diewei.domain.memory.mapper.MemoryConfirmationMapper;
import com.diewei.domain.memory.mapper.MemorySourceMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 记忆确认与冲突裁决（契约「记忆确认」5 个端点）。
 *
 * <p><b>为什么单独一个服务</b>：这 5 个接口的共同点是「用户对系统提案做裁决」。
 * 它们都要守<b>状态机</b>（PENDING_CONFIRM → CONFIRMED / REJECTED；
 * PENDING → USER_DECIDED），而且都要写 {@code memory_version} 留痕。
 * 混进 {@link MemoryService} 会让「用户编辑」与「用户裁决」两种写入路径共用一套
 * 判断，而它们的前置条件其实是互斥的（编辑只能改已确认的，裁决只能改待确认的）。
 *
 * <p><b>幂等性的差别是刻意设计</b>：确认与拒绝幂等（重复点不该报错，用户双击很常见），
 * 裁决<b>不</b>幂等（再裁决返 1403）——裁决会改写两条记忆的事实状态，
 * 重复执行等于允许「悄悄改掉上一次的结论」。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryConfirmService {

    /** 来源摘录在接口上的最大展示长度（契约 {@code PendingMemoryDto.sourceExcerpt} 的 desc：≤200 字）。 */
    static final int EXCERPT_DISPLAY_MAX = 200;
    /** 冲突列表一次最多返回多少条（契约没有 limit 参数，取一个不许无限的值）。 */
    static final int CONFLICT_LIMIT = 200;
    /** 待确认列表一次最多返回多少条（契约同样没有分页参数，见 {@link MemoryViews.PendingMemoryList}）。 */
    static final int PENDING_LIMIT = 100;

    private final AgentMapper agentMapper;
    private final AgentMemoryMapper memoryMapper;
    private final MemoryConfirmationMapper confirmationMapper;
    private final MemoryConflictMapper conflictMapper;
    private final MemorySourceMapper sourceMapper;
    private final MemoryService memoryService;
    private final MemoryAudit audit;
    private final Clock clock;

    /**
     * 待确认记忆列表。
     *
     * <p>先 {@code expireOverdue} 再查：过期的待答题若还留在界面上，用户点了确认会拿到
     * 1405，而界面上根本看不出它已经过期。顺手清一次的成本是一次 UPDATE。
     *
     * <p>来源片段（「因为你说过这句话」）从 {@code memory_source.source_excerpt} 取，
     * 截到 200 字。契约把这一项定为可空：手填的记忆没有来源消息。
     */
    public MemoryViews.PendingMemoryList listPending(Long tenantId, Long userId, Long agentId) {
        Agent agent = memoryService.requireAgent(tenantId, userId, agentId);
        confirmationMapper.expireOverdue(tenantId);

        List<AgentMemory> pending = memoryMapper.listPending(tenantId, agent.getId(), PENDING_LIMIT);
        if (pending.isEmpty()) {
            return new MemoryViews.PendingMemoryList(List.of());
        }
        List<Long> ids = new ArrayList<>(pending.size());
        for (AgentMemory memory : pending) {
            ids.add(memory.getId());
        }
        Map<Long, MemoryConfirmation> confirmationByMemory = new LinkedHashMap<>();
        for (MemoryConfirmation confirmation : confirmationMapper.listPendingOfMemories(tenantId, ids)) {
            confirmationByMemory.putIfAbsent(confirmation.getMemoryId(), confirmation);
        }
        Map<Long, String> excerptByMemory = new LinkedHashMap<>();
        for (MemorySource source : sourceMapper.listByMemories(tenantId, ids)) {
            if (source.getSourceExcerpt() != null && !excerptByMemory.containsKey(source.getMemoryId())) {
                excerptByMemory.put(source.getMemoryId(), truncate(source.getSourceExcerpt()));
            }
        }

        List<MemoryViews.PendingMemoryView> items = new ArrayList<>(pending.size());
        for (AgentMemory memory : pending) {
            MemoryConfirmation confirmation = confirmationByMemory.get(memory.getId());
            // 没有 confirmation 行的 PENDING_CONFIRM 记忆（历史数据）仍然要出现在列表里：
            // 它是「等用户表态」的记忆，界面上少了它，用户就永远确认不了、也删不掉
            items.add(MemoryViews.PendingMemoryView.of(memory, confirmation, excerptByMemory.get(memory.getId())));
        }
        return new MemoryViews.PendingMemoryList(items);
    }

    /**
     * 确认记忆。
     *
     * <p>契约允许带 {@code editedContent}「先修正再确认」——修正后置信度仍是 1.0，
     * 但来源类型保持原样（它不是用户手填的新记忆，而是被用户校正过的系统提案）。
     *
     * <p>幂等：已是 {@code CONFIRMED} 且仍 ACTIVE 时直接返回当前状态，不报错也不重复写版本。
     * 已 {@code REJECTED} 的不能再确认——拒绝是明确表态，改主意应当新建一条。
     */
    @Transactional
    public MemoryViews.MemoryView confirm(Long tenantId, Long userId, Long memoryId, String editedContent) {
        AgentMemory current = memoryMapper.lockOwned(memoryId, tenantId);
        if (current == null) {
            throw MemoryAudit.notFound();
        }
        if (AgentMemory.CONFIRM_CONFIRMED.equals(current.getConfirmationStatus())
                && AgentMemory.FACT_ACTIVE.equals(current.getFactStatus())) {
            return MemoryViews.MemoryView.of(current, false);
        }
        if (AgentMemory.CONFIRM_REJECTED.equals(current.getConfirmationStatus())
                || AgentMemory.FACT_DELETED.equals(current.getFactStatus())) {
            throw new BizException(ErrorCode.MEMORY_ALREADY_RESOLVED, "该记忆已被拒绝，无法再确认");
        }
        if (Boolean.TRUE.equals(current.getIsLocked())) {
            throw new BizException(ErrorCode.MEMORY_LOCKED, "该记忆已锁定，请先解锁再确认");
        }

        MemoryConfirmation confirmation = confirmationMapper.findPendingOf(memoryId, tenantId);
        if (confirmation != null && isExpired(confirmation)) {
            throw new BizException(ErrorCode.MEMORY_CONFIRMATION_EXPIRED, "该确认请求已过期，请重新发起");
        }

        String content = null;
        if (editedContent != null) {
            content = requireContent(editedContent);
        }
        // clearSensitive：确认时清掉敏感标记。确认这个动作本身就是用户的授权，
        // 再让「敏感」把正文挡住，用户会以为自己的确认没生效
        memoryMapper.updateConfirmed(memoryId, tenantId, content, true);

        Instant now = clock.instant();
        if (confirmation != null) {
            confirmation.setStatus(MemoryConfirmation.STATUS_CONFIRMED);
            confirmation.setAnsweredAt(now);
            confirmation.setAnswerText(content == null ? AgentMemory.CONFIRM_CONFIRMED : content);
            confirmationMapper.updateById(confirmation);
        }

        AgentMemory fresh = memoryService.requireById(tenantId, memoryId);
        memoryService.writeVersion(tenantId, memoryId, fresh.getVersionNo(), fresh.getMemoryContent(),
                fresh.getConfidence(), MemoryVersion.CHANGE_CONFIRM, userId,
                content == null ? "用户确认" : "用户修改后确认");
        // 确认后正文可能变了（editedContent），旧向量作废
        memoryMapper.clearEmbedding(memoryId, tenantId);
        memoryService.enqueueEmbedding(fresh, userId);

        audit.record(tenantId, userId, "memory.confirm", memoryId,
                Map.of("edited", content != null, "confirmationId", confirmation == null ? 0L : confirmation.getId()));
        return MemoryViews.MemoryView.of(fresh, false);
    }

    /**
     * 拒绝记忆。
     *
     * <p>契约写死：{@code PENDING_CONFIRM → REJECTED}、{@code fact_status=DELETED}、删向量，
     * 且「被拒内容不再出现在任何上下文」。
     *
     * <p>但<b>不打 {@code deleted_at}</b>：打了之后 {@code findOwned} 查不到，
     * 接口就没法「返回当前状态」，用户刷新一次会以为记录凭空消失。
     * 「不在上下文里」由 {@code fact_status=DELETED} + {@code injectable()} 保证，
     * 与「行不在了」不是同一件事。
     */
    @Transactional
    public MemoryViews.MemoryView reject(Long tenantId, Long userId, Long memoryId) {
        AgentMemory current = memoryMapper.lockOwned(memoryId, tenantId);
        if (current == null) {
            throw MemoryAudit.notFound();
        }
        if (AgentMemory.CONFIRM_REJECTED.equals(current.getConfirmationStatus())) {
            return MemoryViews.MemoryView.of(current, false);
        }
        if (Boolean.TRUE.equals(current.getIsLocked())) {
            throw new BizException(ErrorCode.MEMORY_LOCKED, "该记忆已锁定，请先解锁再拒绝");
        }

        memoryMapper.updateRejected(memoryId, tenantId);
        MemoryConfirmation confirmation = confirmationMapper.findPendingOf(memoryId, tenantId);
        if (confirmation != null) {
            confirmation.setStatus(MemoryConfirmation.STATUS_REJECTED);
            confirmation.setAnsweredAt(clock.instant());
            confirmationMapper.updateById(confirmation);
        }
        AgentMemory fresh = memoryService.requireById(tenantId, memoryId);
        memoryService.writeVersion(tenantId, memoryId, fresh.getVersionNo(), fresh.getMemoryContent(),
                fresh.getConfidence(), MemoryVersion.CHANGE_REJECT, userId, "用户拒绝");
        audit.record(tenantId, userId, "memory.reject", memoryId, Map.of());
        return MemoryViews.MemoryView.of(fresh, false);
    }

    /**
     * 冲突列表。
     *
     * <p>两侧内容都要能看见（含已软删的一侧）：裁决的前提是「知道两边原来是什么」，
     * 只给 id 等于让用户猜。{@code existing_content}/{@code incoming_content}
     * 在冲突产生那一刻就落库了（V3:154-155），所以即使原记忆被删也有内容可看。
     */
    public List<MemoryViews.ConflictView> listConflicts(Long tenantId, Long userId, Long agentId,
                                                        boolean includeResolved) {
        Agent agent = memoryService.requireAgent(tenantId, userId, agentId);
        List<MemoryConflict> rows = conflictMapper.listOfAgent(tenantId, agent.getId(),
                includeResolved, CONFLICT_LIMIT);
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<Long> memoryIds = new LinkedHashSet<>();
        for (MemoryConflict conflict : rows) {
            if (conflict.getExistingMemoryId() != null) {
                memoryIds.add(conflict.getExistingMemoryId());
            }
            if (conflict.getIncomingMemoryId() != null) {
                memoryIds.add(conflict.getIncomingMemoryId());
            }
        }
        Map<Long, BigDecimalHolder> confidenceById = loadConfidence(tenantId, memoryIds);
        Map<Long, String> excerptByMemory = loadExcerpts(tenantId, memoryIds);

        List<MemoryViews.ConflictView> items = new ArrayList<>(rows.size());
        for (MemoryConflict conflict : rows) {
            MemoryViews.ConflictSideView existing = new MemoryViews.ConflictSideView(
                    conflict.getExistingMemoryId(), conflict.getExistingContent(),
                    confidenceOf(confidenceById, conflict.getExistingMemoryId()),
                    excerptByMemory.get(conflict.getExistingMemoryId()));
            MemoryViews.ConflictSideView incoming = new MemoryViews.ConflictSideView(
                    conflict.getIncomingMemoryId(), conflict.getIncomingContent(),
                    confidenceOf(confidenceById, conflict.getIncomingMemoryId()),
                    excerptByMemory.get(conflict.getIncomingMemoryId()));
            items.add(MemoryViews.ConflictView.of(conflict, existing, incoming));
        }
        return items;
    }

    /**
     * 裁决冲突（契约 FR-MEM-05：用户裁决优先于任何自动置信度）。
     *
     * <p>单事务做四件事：胜方 {@code ACTIVE}/{@code CONFIRMED}/confidence=1.000；
     * 败方 {@code SUPERSEDED}（<b>保留</b>，不删——可追溯）；冲突置 {@code USER_DECIDED}；
     * 双方各写一条 {@code memory_version}。
     *
     * <p>{@code winnerMemoryId=0} 的语义：用户采用了「还没入库的新值」。此时没有新行可更新，
     * 把新内容写进既有那条（同一槽位的更新），而不是凭空造一条没有记忆类型与层级的记录。
     *
     * <p>再裁决返 1403 而<b>不是</b>幂等返回：这条接口唯一的作用就是改变事实状态，
     * 重复执行意味着覆盖上一次结论。
     */
    @Transactional
    public MemoryViews.ConflictView resolve(Long tenantId, Long userId, Long conflictId,
                                            Long winnerMemoryId, String decision, String correctedValue) {
        MemoryConflict conflict = conflictMapper.lockOwned(conflictId, tenantId);
        if (conflict == null) {
            throw new BizException(ErrorCode.MEMORY_CONFLICT_NOT_FOUND, "冲突不存在或不属于当前账号");
        }
        if (!MemoryConflict.RES_PENDING.equals(conflict.getResolution())) {
            throw new BizException(ErrorCode.MEMORY_ALREADY_RESOLVED, "该冲突已裁决，不能重复裁决");
        }
        String normalized = requireDecision(decision);
        String finalContent = correctedValue == null ? null : requireContent(correctedValue);

        Long existingId = conflict.getExistingMemoryId();
        Long incomingId = conflict.getIncomingMemoryId();
        // 0 是契约约定的「新值尚未入库」哨兵，不是合法记忆 id
        Long winner = winnerMemoryId == null || winnerMemoryId == 0L ? null : winnerMemoryId;
        if (winner != null && !winner.equals(existingId) && !winner.equals(incomingId)) {
            throw new BizException(ErrorCode.INVALID_PARAM, "winnerMemoryId 必须是该冲突的任一侧");
        }

        Long winnerId = resolveWinner(normalized, winner, existingId, incomingId);
        Long loserId = winnerId == null ? null
                : (winnerId.equals(existingId) ? incomingId : existingId);

        // 采用了「未入库的新值」时，把内容写进既有那条：避免造一条缺类型/层级的孤儿记忆
        String winnerContent = finalContent;
        if (winnerContent == null) {
            winnerContent = winnerId == null || winnerId.equals(incomingId) && incomingId == null
                    ? conflict.getIncomingContent() : null;
        }
        if (winnerId != null) {
            memoryMapper.updateWinner(winnerId, tenantId, winnerContent);
        } else if (existingId != null) {
            memoryMapper.updateWinner(existingId, tenantId,
                    finalContent != null ? finalContent : conflict.getIncomingContent());
            winnerId = existingId;
            loserId = incomingId;
        }
        if (loserId != null && !loserId.equals(winnerId)) {
            memoryMapper.updateSuperseded(loserId, tenantId);
        }

        conflict.setResolution(MemoryConflict.RES_USER_DECIDED);
        conflict.setResolvedBy(userId);
        conflict.setResolvedAt(clock.instant());
        conflictMapper.updateById(conflict);

        // 双方各留一条版本：败方也要有，「它曾经是什么、为什么被取代」要能查
        writeResolveVersions(tenantId, userId, conflict, winnerId, loserId, normalized, finalContent);

        audit.record(tenantId, userId, "memory.conflict.resolve", conflictId,
                Map.of("decision", normalized, "winnerMemoryId", winnerId == null ? 0L : winnerId));
        MemoryConflict fresh = conflictMapper.findOwned(conflictId, tenantId);
        return buildConflictView(tenantId, fresh);
    }

    // ── 内部 ────────────────────────────────────────────────────────

    /** 决定胜方 id；{@code null} 表示「胜方是尚未入库的新值」。 */
    private static Long resolveWinner(String decision, Long explicitWinner, Long existingId, Long incomingId) {
        if (MemoryConflict.RES_KEEP_EXISTING.equals(decision)) {
            return existingId;
        }
        if (MemoryConflict.RES_TAKE_INCOMING.equals(decision)) {
            return incomingId;
        }
        // MERGE：合并后的内容落在既有那条上（新值没有可落库的归属行），
        // 但允许显式指定 winnerMemoryId 覆盖这个默认
        return explicitWinner != null ? explicitWinner : existingId;
    }

    private void writeResolveVersions(Long tenantId, Long userId, MemoryConflict conflict,
                                      Long winnerId, Long loserId, String decision, String finalContent) {
        if (winnerId != null) {
            AgentMemory winner = memoryMapper.findOwned(winnerId, tenantId);
            if (winner != null) {
                memoryService.writeVersion(tenantId, winnerId, winner.getVersionNo(), winner.getMemoryContent(),
                        winner.getConfidence(), MemoryVersion.CHANGE_MERGE, userId,
                        "冲突裁决胜出（" + decision + "）");
            }
        }
        if (loserId != null && !loserId.equals(winnerId)) {
            AgentMemory loser = memoryMapper.findOwned(loserId, tenantId);
            if (loser != null) {
                memoryService.writeVersion(tenantId, loserId, loser.getVersionNo(), loser.getMemoryContent(),
                        loser.getConfidence(), MemoryVersion.CHANGE_MERGE, userId,
                        "冲突裁决被取代（" + decision + "）"
                                + (finalContent == null ? "" : "，最终内容由用户裁定"));
            }
        }
    }

    private MemoryViews.ConflictView buildConflictView(Long tenantId, MemoryConflict conflict) {
        Set<Long> ids = new LinkedHashSet<>();
        if (conflict.getExistingMemoryId() != null) {
            ids.add(conflict.getExistingMemoryId());
        }
        if (conflict.getIncomingMemoryId() != null) {
            ids.add(conflict.getIncomingMemoryId());
        }
        Map<Long, BigDecimalHolder> confidenceById = loadConfidence(tenantId, ids);
        Map<Long, String> excerptByMemory = loadExcerpts(tenantId, ids);
        return MemoryViews.ConflictView.of(conflict,
                new MemoryViews.ConflictSideView(conflict.getExistingMemoryId(), conflict.getExistingContent(),
                        confidenceOf(confidenceById, conflict.getExistingMemoryId()),
                        excerptByMemory.get(conflict.getExistingMemoryId())),
                new MemoryViews.ConflictSideView(conflict.getIncomingMemoryId(), conflict.getIncomingContent(),
                        confidenceOf(confidenceById, conflict.getIncomingMemoryId()),
                        excerptByMemory.get(conflict.getIncomingMemoryId())));
    }

    /** 只为拿 confidence；用 {@code listByIds} 一次取回，不逐条查。 */
    private Map<Long, BigDecimalHolder> loadConfidence(Long tenantId, Set<Long> memoryIds) {
        Map<Long, BigDecimalHolder> map = new LinkedHashMap<>();
        if (memoryIds.isEmpty()) {
            return map;
        }
        for (AgentMemory memory : memoryMapper.listByIds(tenantId, new ArrayList<>(memoryIds))) {
            map.put(memory.getId(), new BigDecimalHolder(memory.getConfidence()));
        }
        return map;
    }

    private Map<Long, String> loadExcerpts(Long tenantId, Set<Long> memoryIds) {
        Map<Long, String> map = new LinkedHashMap<>();
        if (memoryIds.isEmpty()) {
            return map;
        }
        for (MemorySource source : sourceMapper.listByMemories(tenantId, new ArrayList<>(memoryIds))) {
            if (source.getSourceExcerpt() != null && !map.containsKey(source.getMemoryId())) {
                map.put(source.getMemoryId(), truncate(source.getSourceExcerpt()));
            }
        }
        return map;
    }

    private static java.math.BigDecimal confidenceOf(Map<Long, BigDecimalHolder> map, Long memoryId) {
        if (memoryId == null) {
            return null;
        }
        BigDecimalHolder holder = map.get(memoryId);
        return holder == null ? null : holder.value();
    }

    /** 只为把 {@code BigDecimal} 装进 Map 的最小包装（Map 不允许 null value）。 */
    private record BigDecimalHolder(java.math.BigDecimal value) {
    }

    private boolean isExpired(MemoryConfirmation confirmation) {
        return confirmation.getExpiresAt() != null && confirmation.getExpiresAt().isBefore(clock.instant());
    }

    private static String requireDecision(String decision) {
        String text = decision == null ? null : decision.trim().toUpperCase(java.util.Locale.ROOT);
        if (text == null || text.isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "decision 不能为空");
        }
        if (!MemoryConflict.RES_KEEP_EXISTING.equals(text)
                && !MemoryConflict.RES_TAKE_INCOMING.equals(text)
                && !MemoryConflict.RES_MERGE.equals(text)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "decision 只支持 KEEP_EXISTING / TAKE_INCOMING / MERGE");
        }
        return text;
    }

    private static String requireContent(String content) {
        String text = content == null ? null : content.trim();
        if (text == null || text.isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "correctedValue 不能为空字符串");
        }
        if (text.length() > MemoryService.CONTENT_MAX) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "correctedValue 最多 " + MemoryService.CONTENT_MAX + " 字");
        }
        return text;
    }

    private static String truncate(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.length() <= EXCERPT_DISPLAY_MAX) {
            return trimmed;
        }
        return trimmed.substring(0, EXCERPT_DISPLAY_MAX) + "…";
    }
}
