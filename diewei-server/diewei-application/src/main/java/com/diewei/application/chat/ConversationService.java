package com.diewei.application.chat;

import com.diewei.application.media.MediaRefCounter;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.agent.entity.Agent;
import com.diewei.domain.agent.mapper.AgentMapper;
import com.diewei.domain.conversation.entity.Conversation;
import com.diewei.domain.conversation.mapper.ConversationMapper;
import com.diewei.domain.conversation.mapper.MessageMapper;
import com.diewei.domain.conversation.mapper.MessagePartMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 会话服务：列表 / 创建 / 详情 / 改名 / 归档 / 删除。
 *
 * <p>本类只做「会话壳」的读写，不碰消息正文与模型调用——发消息在
 * {@link ChatService}，两者都会改同一张会话行（{@code last_seq}），
 * 所以那个更新放在这里统一由 {@link #touchAfterMessage} 暴露。
 */
@Service
public class ConversationService {

    /** 列表里「最后一条消息」预览的最大长度。超长用省略号，不截断在半个字上。 */
    private static final int PREVIEW_MAX = 80;

    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final MessagePartMapper messagePartMapper;
    private final AgentMapper agentMapper;
    private final MediaRefCounter mediaRefCounter;
    private final Clock clock;

    public ConversationService(ConversationMapper conversationMapper,
                               MessageMapper messageMapper,
                               MessagePartMapper messagePartMapper,
                               AgentMapper agentMapper,
                               MediaRefCounter mediaRefCounter,
                               Clock clock) {
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.messagePartMapper = messagePartMapper;
        this.agentMapper = agentMapper;
        this.mediaRefCounter = mediaRefCounter;
        this.clock = clock;
    }

    /**
     * 会话列表。
     *
     * <p>游标格式 {@code {epochMilli}_{id}}。用毫秒而不是 ISO 字符串：
     * 这个值要出现在 URL 里，毫秒更短、不需要转义，而且解析失败时能明确报 1001
     * 而不是让 PG 在类型转换上抛一个 500。
     */
    public ConversationListView list(Long tenantId, Long userId, Long agentId,
                                     Boolean archived, String cursor, int limit) {
        int size = clampLimit(limit);
        Instant cursorAt = null;
        Long cursorId = null;
        if (cursor != null && !cursor.isBlank()) {
            long[] parsed = parseCursor(cursor);
            cursorAt = Instant.ofEpochMilli(parsed[0]);
            cursorId = parsed[1];
        }
        // 多取一条判 hasMore：比 count(*) 便宜，且不会因为并发插入得到错的总数
        List<Conversation> rows = conversationMapper.listByCursor(
                tenantId, userId, agentId, archived, cursorAt, cursorId, size + 1);

        boolean hasMore = rows.size() > size;
        List<Conversation> page = hasMore ? new ArrayList<>(rows.subList(0, size)) : rows;

        List<ConversationView> items = new ArrayList<>(page.size());
        for (Conversation c : page) {
            String preview = conversationMapper
                    .lastAssistantContent(tenantId, c.getId())
                    .map(ConversationService::preview)
                    .orElse(null);
            items.add(toView(c, preview));
        }
        String nextCursor = hasMore && !page.isEmpty()
                ? cursorOf(page.get(page.size() - 1))
                : null;
        return new ConversationListView(items, nextCursor, hasMore);
    }

    public ConversationView get(Long tenantId, Long userId, Long conversationId) {
        Conversation c = requireOwned(tenantId, userId, conversationId);
        String preview = conversationMapper.lastAssistantContent(tenantId, c.getId())
                .map(ConversationService::preview)
                .orElse(null);
        return toView(c, preview);
    }

    @Transactional
    public ConversationView create(Long tenantId, Long userId, ConversationCreateCommand cmd) {
        // Agent 必须属于当前用户且未归档：归档的 Agent 不能再开新会话（1203）
        Agent agent = agentMapper.findOwned(cmd.agentId(), tenantId, userId);
        if (agent == null) {
            throw new BizException(ErrorCode.AGENT_NOT_FOUND);
        }
        if (agent.isArchived()) {
            throw new BizException(ErrorCode.AGENT_ARCHIVED);
        }
        Conversation c = new Conversation();
        c.setTenantId(tenantId);
        c.setUserId(userId);
        c.setAgentId(agent.getId());
        c.setTitle(normalizeTitle(cmd.title()));
        conversationMapper.insert(c);
        // 回读：insert 只回填 id，其余默认值（message_count/last_seq/status）
        // 要用库里的真实值，否则响应里会缺字段或被 JSON 的 non_null 吞掉
        Conversation saved = conversationMapper.findOwned(c.getId(), tenantId, userId)
                .orElseThrow(() -> new BizException(ErrorCode.CONVERSATION_NOT_FOUND));
        return toView(saved, null);
    }

    /**
     * 改名 / 改状态。
     *
     * <p>归档会话改名放行（用户常见操作：先归档再整理名字），但
     * {@code status} 只允许 {@code ACTIVE}——契约的 {@code ConversationUpdateRequest.status}
     * 就只声明了这一个值，改归档状态走专门的两个端点，避免「PATCH 一下
     * 把 ARCHIVED 改成 DELETED」这种绕过。
     */
    @Transactional
    public ConversationView update(Long tenantId, Long userId, Long conversationId,
                                   String title, String status) {
        Conversation c = requireOwned(tenantId, userId, conversationId);
        String newTitle = null;
        if (title != null) {
            newTitle = normalizeTitle(title);
        }
        String newStatus = null;
        if (status != null) {
            if (!Conversation.STATUS_ACTIVE.equals(status)) {
                throw new BizException(ErrorCode.INVALID_PARAM, "status 只允许 ACTIVE");
            }
            if (c.isArchived()) {
                throw new BizException(ErrorCode.CONVERSATION_ARCHIVED);
            }
            newStatus = status;
        }
        if (newTitle == null && newStatus == null) {
            return toView(c, null);
        }
        conversationMapper.updateMeta(conversationId, tenantId, userId,
                newTitle, newStatus, null, false, clock.instant());
        return get(tenantId, userId, conversationId);
    }

    /**
     * 归档：幂等。已归档再归档返回成功（契约明写），
     * 这样客户端重试、或两个标签页同时点，都不会看到莫名的 409。
     */
    @Transactional
    public ConversationView archive(Long tenantId, Long userId, Long conversationId) {
        Conversation c = requireOwned(tenantId, userId, conversationId);
        if (c.isArchived()) {
            return toView(c, null);
        }
        Instant now = clock.instant();
        conversationMapper.updateMeta(conversationId, tenantId, userId,
                null, Conversation.STATUS_ARCHIVED, now, false, now);
        return get(tenantId, userId, conversationId);
    }

    @Transactional
    public ConversationView unarchive(Long tenantId, Long userId, Long conversationId) {
        Conversation c = requireOwned(tenantId, userId, conversationId);
        if (!c.isArchived()) {
            return toView(c, null);
        }
        Instant now = clock.instant();
        conversationMapper.updateMeta(conversationId, tenantId, userId,
                null, Conversation.STATUS_ACTIVE, null, true, now);
        return get(tenantId, userId, conversationId);
    }

    /**
     * 删除会话。
     *
     * <p><b>两种模式都不删记忆</b>（契约明写）。{@code soft} 只打
     * {@code deleted_at}，{@code hard} 物理删消息与会话行——但记忆库里的
     * 事实条目属于「用户认知」，它有独立的删除入口（{@code DELETE /memories}），
     * 不该因为删了一个会话就消失。这个边界写在这里是为了让后来者不会
     * 「顺手」加上级联。
     */
    @Transactional
    public void delete(Long tenantId, Long userId, Long conversationId, String mode) {
        Conversation c = requireOwned(tenantId, userId, conversationId);
        Instant now = clock.instant();
        boolean hard = "hard".equalsIgnoreCase(mode);
        if (hard) {
            // 物理删除前先把图片分段的引用计数放掉：抹掉分段之后，
            // 就再也没有任何记录能证明「这张图曾经属于哪条消息」，
            // 那些媒体会永远显示「被引用」而用户删不掉（1809 挡着，
            // 而他确实已经把唯一的引用删了）。
            List<Long> mediaIds = messagePartMapper.listMediaIdsByConversation(tenantId, c.getId());
            mediaRefCounter.release(tenantId, mediaIds);
            messagePartMapper.hardDeleteByConversation(tenantId, c.getId());
            messageMapper.hardDeleteByConversation(tenantId, c.getId());
            conversationMapper.hardDelete(c.getId(), tenantId, userId);
        } else {
            conversationMapper.softDelete(c.getId(), tenantId, userId, now);
        }
    }

    /** 校验归属：不存在与不是自己的都返回 1301（不泄露存在性）。 */
    public Conversation requireOwned(Long tenantId, Long userId, Long conversationId) {
        return conversationMapper.findOwned(conversationId, tenantId, userId)
                .orElseThrow(() -> new BizException(ErrorCode.CONVERSATION_NOT_FOUND));
    }

    public static String cursorOf(Conversation c) {
        Instant at = c.getLastMessageAt() != null ? c.getLastMessageAt() : c.getCreatedAt();
        return at.toEpochMilli() + "_" + c.getId();
    }

    private static long[] parseCursor(String cursor) {
        int idx = cursor.lastIndexOf('_');
        if (idx <= 0 || idx == cursor.length() - 1) {
            throw new BizException(ErrorCode.INVALID_PARAM, "cursor 格式应为 {毫秒}_{会话id}");
        }
        try {
            return new long[]{
                    Long.parseLong(cursor.substring(0, idx)),
                    Long.parseLong(cursor.substring(idx + 1))};
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.INVALID_PARAM, "cursor 不是合法数字");
        }
    }

    private static String normalizeTitle(String raw) {
        if (raw == null) {
            return Conversation.DEFAULT_TITLE;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return Conversation.DEFAULT_TITLE;
        }
        if (trimmed.length() > Conversation.MAX_TITLE_LENGTH) {
            // 截断而不是报错：标题超长多半是「标题自动生成」的边界，
            // 为此让用户丢掉整个会话不值得
            return trimmed.substring(0, Conversation.MAX_TITLE_LENGTH);
        }
        return trimmed;
    }

    private static String preview(String content) {
        if (content == null) {
            return null;
        }
        String flat = content.replaceAll("\\s+", " ").trim();
        if (flat.isEmpty()) {
            return null;
        }
        return flat.length() <= PREVIEW_MAX ? flat : flat.substring(0, PREVIEW_MAX) + "…";
    }

    private static ConversationView toView(Conversation c, String preview) {
        return new ConversationView(
                c.getId(), c.getAgentId(), c.getTitle(),
                c.getMessageCount() == null ? 0 : c.getMessageCount(),
                c.getLastSeq() == null ? 0L : c.getLastSeq(),
                c.getLastMessageAt(), preview, c.getStatus(), c.getArchivedAt(),
                c.getCreatedAt());
    }

    private static int clampLimit(int limit) {
        // 上限 50：一次拉更多对「滚动加载」没有帮助，只是把压力从网络挪到序列化
        return Math.max(1, Math.min(limit, 50));
    }
}
