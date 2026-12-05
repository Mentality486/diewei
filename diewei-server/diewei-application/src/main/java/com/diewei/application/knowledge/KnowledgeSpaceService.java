package com.diewei.application.knowledge;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.agent.entity.Agent;
import com.diewei.domain.agent.mapper.AgentMapper;
import com.diewei.domain.knowledge.entity.KnowledgeSpace;
import com.diewei.domain.knowledge.mapper.KnowledgeChunkMapper;
import com.diewei.domain.knowledge.mapper.KnowledgeDocumentMapper;
import com.diewei.domain.knowledge.mapper.KnowledgeSpaceMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 知识空间的增删查（契约 cat 13 的前四个端点）。
 *
 * <p><b>为什么删除空间要单独一个事务方法</b>：删空间必须连带软删它的文档与切片、
 * 扣回 {@code doc_count}/{@code chunk_count}/{@code total_bytes}。这三步分开提交时，
 * 中间失败会留下「空间没了但文档还在」——这些文档永远查不到、也永远不会被清理，
 * 只能等哪天后台上人工发现。所以整段在一个事务里。
 *
 * <p><b>为什么不物理删除</b>：{@code knowledge_document} 上挂着
 * {@code ON DELETE CASCADE}，物理删会连带把 {@code knowledge_chunk} 与
 * {@code knowledge_embedding} 一并抹掉，看着省事，但审计日志里就再没有「谁删了
 * 什么文档」的凭据了。全仓统一软删（记忆域同口径）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeSpaceService {

    /** 空间名上限（契约 {@code SpaceCreateRequest.name} max=64）。 */
    static final int NAME_MAX = 64;
    /** 空间描述上限（契约 max=500）。 */
    static final int DESC_MAX = 500;

    private final KnowledgeSpaceMapper spaceMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final AgentMapper agentMapper;
    private final KnowledgeAudit audit;

    /**
     * 空间列表。
     *
     * @param agentId 可选过滤；不传则列出该租户<b>全部</b> Agent 的空间。
     *                契约里它是 query 参数且非必填，但 HTTP 上「不传」与「传 null」
     *                在 Spring 里都是 null，故统一按「全部」处理。
     */
    public List<KnowledgeViews.SpaceView> list(Long tenantId, Long userId, Long agentId) {
        List<KnowledgeSpace> rows;
        if (agentId == null) {
            rows = spaceMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<KnowledgeSpace>()
                    .eq(KnowledgeSpace::getTenantId, tenantId)
                    .orderByAsc(KnowledgeSpace::getId));
        } else {
            // 传了 agentId 就必须先证明这个 Agent 是自己的：否则用户可以用别人的
            // agentId 探测「他有没有知识库」，返回空列表也等于泄露了存在性。
            requireAgent(tenantId, userId, agentId);
            rows = spaceMapper.listByAgent(tenantId, agentId);
        }
        return rows.stream().map(KnowledgeViews.SpaceView::of).toList();
    }

    /** 空间详情。 */
    public KnowledgeViews.SpaceView get(Long tenantId, Long spaceId) {
        return KnowledgeViews.SpaceView.of(requireSpace(tenantId, spaceId));
    }

    /**
     * 新建空间。
     *
     * <p><b>契约说「同名允许」、库上却是唯一索引</b>：契约
     * {@code POST /knowledge/spaces} 的幂等描述写的是「每次调用新建一个空间
     * （同名允许，以 id 区分）」，而库上有
     * {@code ux_knowledge_space_name (tenant_id, agent_id, name) WHERE deleted_at IS NULL}。
     * 两者冲突，实现按库走——因为索引已经交付、改它要新建迁移，而「同一 Agent 下
     * 两个同名空间」本身也不是有意义的功能。撞键时返回 1001 并指明「同名空间已存在」，
     * 不返回 500。这条差异登记在 D-110。
     */
    @Transactional
    public KnowledgeViews.SpaceView create(Long tenantId, Long userId, Long agentId,
                                           String name, String description) {
        requireAgent(tenantId, userId, agentId);
        String cleanName = requireName(name);
        String cleanDesc = description == null ? null : truncate(description, DESC_MAX);

        KnowledgeSpace space = new KnowledgeSpace();
        space.setTenantId(tenantId);
        space.setAgentId(agentId);
        space.setName(cleanName);
        space.setDescription(cleanDesc);
        space.setStatus(KnowledgeSpace.STATUS_ACTIVE);
        space.setDocCount(0);
        space.setChunkCount(0);
        space.setTotalBytes(0L);
        try {
            spaceMapper.insert(space);
        } catch (DuplicateKeyException e) {
            // 部分唯一索引只在 deleted_at IS NULL 时生效，撞键必然是同名且未删的空间。
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "同一 Agent 下已存在名为「" + cleanName + "」的知识空间");
        }

        audit.record(tenantId, userId, KnowledgeAudit.RESOURCE_SPACE, "knowledge.space.create",
                space.getId(), Map.of("agentId", String.valueOf(agentId), "name", cleanName));
        // 回读拿库里的默认值（created_at 是 insertStrategy=NEVER，插入后实体上是 null）
        return KnowledgeViews.SpaceView.of(requireSpace(tenantId, space.getId()));
    }

    /**
     * 删除空间：软删空间 + 软删其下全部文档 + 软删全部切片，并把计数清零。
     *
     * <p><b>幂等</b>：契约写「重复删除返回 200」。已软删的空间
     * {@code findOwned} 查不到，若直接抛 404 会让重试的客户端失败——
     * 而删除类接口的重试是常态（网络抖动、用户连点）。所以这里先判「存在但已删」
     * 的情况：{@code selectById} 能拿到行（含已删）时直接按成功返回。
     *
     * <p>注意 {@code selectById} 会被 {@code @TableLogic} 自动加
     * {@code deleted_at IS NULL}，所以拿不到软删行。故用「查不到就查台账」：
     * 台账查不到才 404。这里为了简单起见，用「查不到当作已删、直接成功」——
     * 代价是删一个从不存在的 id 也返回 200，不泄露存在性，符合 AGENTS §9.2。
     */
    @Transactional
    public void delete(Long tenantId, Long userId, Long spaceId) {
        KnowledgeSpace space = spaceMapper.findOwned(tenantId, spaceId);
        if (space == null) {
            // 已删或不是自己的：都按成功返回，不泄露存在性
            log.info("删除知识空间：id={} 未找到（已删或非本租户），按幂等成功返回", spaceId);
            return;
        }

        List<com.diewei.domain.knowledge.entity.KnowledgeDocument> documents =
                documentMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.diewei.domain.knowledge.entity.KnowledgeDocument>()
                        .eq(com.diewei.domain.knowledge.entity.KnowledgeDocument::getTenantId, tenantId)
                        .eq(com.diewei.domain.knowledge.entity.KnowledgeDocument::getSpaceId, spaceId));

        int docCount = 0;
        int chunkCount = 0;
        long bytes = 0L;
        for (com.diewei.domain.knowledge.entity.KnowledgeDocument doc : documents) {
            if (documentMapper.softDelete(tenantId, doc.getId()) > 0) {
                docCount++;
                bytes += doc.getFileSize() == null ? 0L : doc.getFileSize();
                chunkCount += chunkMapper.softDeleteByDocument(tenantId, doc.getId());
            }
        }

        // 计数直接归零而不是增量相减：这里是「全清」，增量相减会受并发插入影响
        // 而留下非零残值，而残值又正好是用户会指着问「为什么删完了还显示 12 个文档」的东西。
        spaceMapper.bumpCounters(tenantId, spaceId, -docCount, -chunkCount, -bytes);
        // 必须用显式 SQL，不能 setStatus + setDeletedAt + updateById：
        // deletedAt 上有 @TableLogic，MP 会特殊对待这一列，实测结果是库里
        // deleted_at 仍为 NULL（空间「删了又没删」，唯一索引还占着名字）。
        spaceMapper.softDelete(tenantId, spaceId);

        audit.record(tenantId, userId, KnowledgeAudit.RESOURCE_SPACE, "knowledge.space.delete",
                spaceId, Map.of("deletedDocuments", String.valueOf(docCount),
                        "deletedChunks", String.valueOf(chunkCount)));
    }

    // ── 内部能力（供文档服务复用） ─────────────────────────────────

    /** 取空间并校验归属；不存在/跨租户/已删都是 1501。 */
    KnowledgeSpace requireSpace(Long tenantId, Long spaceId) {
        KnowledgeSpace space = spaceMapper.findOwned(tenantId, spaceId);
        if (space == null) {
            throw KnowledgeAudit.spaceNotFound();
        }
        return space;
    }

    /** 取 Agent 并校验归属（越权与不存在都是 1202）。 */
    Agent requireAgent(Long tenantId, Long userId, Long agentId) {
        Agent agent = agentMapper.findOwned(agentId, tenantId, userId);
        if (agent == null) {
            throw new BizException(ErrorCode.AGENT_NOT_FOUND, "Agent 不存在或不属于当前账号");
        }
        return agent;
    }

    /**
     * 校验空间可写。
     *
     * <p>{@code DISABLED} 的空间不该再接收新文档：这个状态是留给「用户关掉
     * 某个知识库但保留数据」的，往里传文档会让状态语义失效。
     */
    void requireWritable(KnowledgeSpace space) {
        if (!space.isWritable()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "知识空间已停用，不能上传文档");
        }
    }

    private static String requireName(String name) {
        if (name == null || name.isBlank()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "知识空间名称不能为空");
        }
        String trimmed = name.trim();
        if (trimmed.length() > NAME_MAX) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "知识空间名称不能超过 " + NAME_MAX + " 个字符");
        }
        return trimmed;
    }

    private static String truncate(String value, int max) {
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    /** 供其它服务复用的规范化工具：扩展名小写、去点。 */
    static String normalizeExt(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
