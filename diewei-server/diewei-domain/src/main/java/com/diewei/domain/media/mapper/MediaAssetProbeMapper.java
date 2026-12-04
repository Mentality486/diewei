package com.diewei.domain.media.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 媒体存在性与归属的探针查询（第 5 批新增，针对第 3 批遗留⑤）。
 *
 * <p><b>为什么只做探针、不做完整媒体域</b>：媒体域（上传、签名 URL、
 * 引用计数、过期清理）是第 7 批的内容，本批只需要回答一个问题——
 * 「这个 {@code mediaId} 是不是当前用户的一张已就绪图片」。为这一个问题
 * 建 {@code MediaAsset} 实体 + 全套 CRUD，会在第 7 批真正做媒体时被推翻重写，
 * 而且现在没人用的 setter 会成为将来「以为它有用」的陷阱。
 * 第 3 批的 {@code ConversationImageProbeMapper} 已经立了这个范式。
 *
 * <p><b>为什么必须在写入前校验</b>：{@code agent.avatar_media_id} 是裸
 * {@code BIGINT}，没有外键（{@code V2:20} 刻意不建 FK，因为媒体表在 V4 才出现，
 * 且媒体是软删的）。不校验的后果是：用户把 {@code avatarMediaId} 设成
 * 别人的图片 id、或一个根本不存在的 id，接口都返回 200，
 * 而当 App 拿 {@code /api/v1/media/{id}} 去取图时才发现 404 或 403。
 * 那时已经落库了，用户看到的是一个永远加载不出来的头像。
 *
 * <p><b>为什么返回 boolean 而不是抛异常</b>：查不到要不要报错是应用层的决定
 * （有时「不存在」与「不是你的」应该同一个错，有时不该）。Mapper 只陈述事实。
 */
@Mapper
public interface MediaAssetProbeMapper {

    /**
     * 该媒体是否为「当前租户、当前用户、类型为 IMAGE、状态 READY」的可用资源。
     *
     * <p>四个条件缺一不可：
     * <ul>
     *   <li>{@code tenant_id} + {@code user_id}：跨租户、跨用户一律视为不存在，
     *       不给攻击者留下「试探别人的图片 id 是否存在」的信道；</li>
     *   <li>{@code media_type = 'IMAGE'}：头像是图片位，塞一个音频 id 进来
     *       前端要么渲染失败要么得自己判断；</li>
     *   <li>{@code status = 'READY'}：{@code PENDING}/{@code UPLOADING} 的对象
     *       还没进桶，{@code FAILED} 的永远取不到，{@code DELETED} 的已经清了；</li>
     *   <li>{@code deleted_at IS NULL}：软删的行对用户等于不存在。</li>
     * </ul>
     *
     * <p>用 {@code EXISTS} 而不是 {@code count(*) > 0}：PG 找到第一行就短路，
     * 头像校验是每次改资料都会走的热路径。
     */
    @Select("""
            SELECT EXISTS (
                SELECT 1 FROM media_asset
                 WHERE id = #{mediaId}
                   AND tenant_id = #{tenantId}
                   AND user_id = #{userId}
                   AND media_type = 'IMAGE'
                   AND status = 'READY'
                   AND deleted_at IS NULL
            )
            """)
    boolean existsUsableImage(@Param("tenantId") Long tenantId,
                              @Param("userId") Long userId,
                              @Param("mediaId") Long mediaId);
}
