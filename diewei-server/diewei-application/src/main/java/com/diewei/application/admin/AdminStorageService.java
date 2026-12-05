package com.diewei.application.admin;

import com.diewei.application.knowledge.KnowledgeMappings;
import com.diewei.domain.knowledge.mapper.KnowledgeStorageMapper;
import com.diewei.domain.knowledge.model.KnowledgeStorageRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 后台知识库存储概览（契约 §28 {@code GET /admin/knowledge/storage}）。
 *
 * <p><b>这是全仓库唯一一个「管理员能看见所有租户数据」的接口</b>，所以它
 * 返回的每一个字段都要能回答「运维拿它做什么」：
 * <ul>
 *   <li>{@code spaceId/spaceName} —— 定位是哪个知识空间占空间</li>
 *   <li>{@code agentId} —— 归到哪个 Agent</li>
 *   <li>{@code docCount/chunkCount/totalBytes} —— 用量三件套，用于配额争议</li>
 *   <li>{@code updatedAt} —— 判断这个库是不是死的（半年没更新可以建议清理）</li>
 * </ul>
 * 没有「文档名」「文档内容」——那些是用户数据。判断「谁占空间」不需要读内容，
 * 这是 AND 关系而不是二选一。
 *
 * <p><b>为什么不用缓存</b>：这个接口一天被调几十次，而缓存失效策略要引入
 * 「文档增删要清哪个空间的缓存」的耦合。真实场景里它只在处理客诉时被打开，
 * 直接聚合的代价（几十毫秒）可以接受。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminStorageService {

    private final KnowledgeStorageMapper storageMapper;

    /**
     * 按空间列出存储用量。
     *
     * @param tenantId 为 null 表示全部租户；后台默认不传，但支持按租户过滤
     * @param agentId  为 null 表示不限 Agent
     */
    public AdminViews.StoragePage list(Long tenantId, Long agentId, Integer page, Integer size) {
        int safeSize = size == null || size <= 0
                ? AdminJobService.DEFAULT_PAGE_SIZE
                : Math.min(size, AdminJobService.MAX_PAGE_SIZE);
        int safePage = page == null || page <= 0 ? 1 : page;

        List<KnowledgeStorageRow> rows = storageMapper.page(tenantId, agentId,
                safeSize, (long) (safePage - 1) * safeSize);
        long total = storageMapper.count(tenantId, agentId);

        List<AdminViews.StorageView> items = new ArrayList<>();
        if (rows != null) {
            for (KnowledgeStorageRow row : rows) {
                items.add(AdminViews.StorageView.of(row));
            }
        }
        return AdminViews.StoragePage.of(items, total, safePage, safeSize);
    }
}
