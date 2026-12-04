package com.diewei.domain.conversation.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 会话里「是否已经有图片」的探针（第 4 批引入，仅供 1605 判定使用）。
 *
 * <p><b>为什么单独一个探针 Mapper 而不是把 conversation / message 实体也建出来</b>：
 * 第 5 批（会话与消息）才会实现整套读写，本批只需要回答一个是非题——
 * 「这个 Agent 的历史里有没有图片」。建两个只为一条 SQL 服务的实体，
 * 会让第 5 批接手时面对一份「先建了一半的领域模型」，比多一个窄接口更难处理。
 *
 * <p><b>为什么切换模型要判这个</b>：契约 {@code PATCH /agents/{id}/model} 的错误码
 * 明确包含 {@code 1605 MODEL_LACKS_VISION}（{@code ERROR_CODES.md:137}
 * 「会话含图片但所选模型 supports_image=false」）。切到一个没有视觉能力的模型后，
 * 用户回到那条带图的老会话继续问，模型收到的就只有一串「[图片]」占位符——
 * 它不会报错，会开始编造图片内容。切换时拒绝，比让他事后发现「答得莫名其妙」好。
 *
 * <p><b>为什么只看 {@code message_part} 而不是 {@code message.content}</b>：
 * 多模态内容按 DDL 约定落在 {@code message_part}（{@code part_type='IMAGE'}），
 * {@code message.content} 只是文本聚合，图片在那里只剩占位符。
 */
@Mapper
public interface ConversationImageProbeMapper {

    /**
     * 该 Agent 是否已有带图片的消息（1 = 有，0 = 没有）。
     *
     * <p>只查 {@code LIMIT 1}：这里要的是「有没有」，不是「有多少」。
     * 走 {@code ix_message_part_media (tenant_id, media_id) WHERE media_id IS NOT NULL}，
     * 但那条索引不带 {@code part_type}，所以条件里保留 {@code part_type='IMAGE'}
     * 让 PG 在索引回表后过滤——数据量小、语义清楚，比再加一条索引划算。
     *
     * <p>{@code message_part} 与 {@code message} 的关联必须带上 {@code tenant_id}：
     * 外键是复合主键 {@code (message_id, tenant_id)}，只按 {@code message_id}
     * 关联会跨租户误判（分区表上尤其危险）。
     */
    @Select("""
            SELECT count(*) FROM message_part p
            JOIN message m
              ON m.id = p.message_id
             AND m.tenant_id = p.tenant_id
            WHERE p.tenant_id = #{tenantId}
              AND m.agent_id = #{agentId}
              AND p.part_type = 'IMAGE'
              AND p.deleted_at IS NULL
              AND m.deleted_at IS NULL
            LIMIT 1
            """)
    long countImageParts(@Param("tenantId") Long tenantId,
                         @Param("agentId") Long agentId);
}
