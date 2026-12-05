package com.diewei.domain.media.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.media.entity.MediaAsset;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 媒体资产访问。
 *
 * <p><b>所有按 id 的查询都必须带 {@code tenant_id} 与 {@code user_id}</b>：
 * 媒体是用户私有资源，跨租户/跨用户一律当不存在（404），不给攻击者留
 * 「试探别人 id 是否存在」的信道——这个口径与第 5 批的
 * {@link MediaAssetProbeMapper#existsUsableImage} 一致。
 */
@Mapper
public interface MediaAssetMapper extends BaseMapper<MediaAsset> {

    /** 取一个媒体并校验归属。 */
    @Select("""
            SELECT * FROM media_asset
             WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId}
               AND deleted_at IS NULL
            """)
    MediaAsset findOwned(@Param("tenantId") Long tenantId,
                         @Param("userId") Long userId,
                         @Param("id") Long id);

    /** 只校验租户（后台、worker 用，不看 user_id）。 */
    @Select("""
            SELECT * FROM media_asset
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    MediaAsset findInTenant(@Param("tenantId") Long tenantId,
                            @Param("id") Long id);

    /**
     * 取一个媒体并校验归属，<b>不过滤 {@code deleted_at}</b>。
     *
     * <p>专给删除路径用：删除要区分三种情况——①不存在 / 不是我的 → 1801；
     * ②是我的但已经删过 → 幂等成功；③是我的且还活着 → 真删。用
     * {@link #findOwned} 永远查不到第②种（它过滤了 {@code deleted_at}），
     * 结果就是把「已删过的」也当成「不存在」，于是每次重复删除都返回 1801，
     * 与契约「幂等：已删除再删返回成功」矛盾。
     */
    @Select("""
            SELECT * FROM media_asset
             WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId}
            """)
    MediaAsset findOwnedAnyState(@Param("tenantId") Long tenantId,
                                 @Param("userId") Long userId,
                                 @Param("id") Long id);

    /** 上传完成：置 READY 并写入真实大小与尺寸。 */
    @Update("""
            UPDATE media_asset
               SET status = 'READY', file_size = #{fileSize}, checksum = #{checksum},
                   width = #{width}, height = #{height}, duration_ms = #{durationMs},
                   expires_at = #{expiresAt}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
               AND status IN ('PENDING', 'UPLOADING') AND deleted_at IS NULL
            """)
    int markReady(@Param("tenantId") Long tenantId,
                  @Param("id") Long id,
                  @Param("fileSize") long fileSize,
                  @Param("checksum") String checksum,
                  @Param("width") Integer width,
                  @Param("height") Integer height,
                  @Param("durationMs") Integer durationMs,
                  @Param("expiresAt") Instant expiresAt);

    /** 上传失败：置 FAILED 并记原因。 */
    @Update("""
            UPDATE media_asset
               SET status = 'FAILED', updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
               AND status IN ('PENDING', 'UPLOADING') AND deleted_at IS NULL
            """)
    int markFailed(@Param("tenantId") Long tenantId, @Param("id") Long id);

    /** 引用计数 +1（消息携带媒体时调用，D-103）。 */
    @Update("""
            UPDATE media_asset
               SET ref_count = ref_count + 1, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int increaseRef(@Param("tenantId") Long tenantId, @Param("id") Long id);

    /** 引用计数 -1（不低于 0）。 */
    @Update("""
            UPDATE media_asset
               SET ref_count = GREATEST(ref_count - 1, 0), updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int decreaseRef(@Param("tenantId") Long tenantId, @Param("id") Long id);

    /** 软删。 */
    @Update("""
            UPDATE media_asset
               SET status = 'DELETED', deleted_at = now(), updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int softDelete(@Param("tenantId") Long tenantId, @Param("id") Long id);

    /**
     * 过期媒体的 id 列表（供 {@code MEDIA_CLEANUP} 任务扫描）。
     *
     * <p>条件与 {@code ix_media_expires} 的 WHERE 逐字一致，才能吃到那条部分索引。
     */
    @Select("""
            SELECT id FROM media_asset
             WHERE expires_at IS NOT NULL AND expires_at < now()
               AND status = 'READY' AND deleted_at IS NULL
             ORDER BY expires_at ASC
             LIMIT #{limit}
            """)
    List<Long> listExpiredIds(@Param("limit") int limit);

    /**
     * 有多少篇知识库文档把这份媒体当原文件（清理前的硬门槛）。
     *
     * <p>{@code knowledge_document.media_id} 没有外键（V3:337 注释：
     * 文档可能来自直传，不一定有媒体行），所以这里只能手动数。
     * 数出来大于 0 就跳过清理——文档正文还在被人检索，
     * 把原文件删掉会让「重新索引」永久失败。
     */
    @Select("""
            SELECT count(*) FROM knowledge_document
             WHERE media_id = #{mediaId} AND deleted_at IS NULL
            """)
    long countDocumentsUsing(@Param("mediaId") Long mediaId);

    /**
     * 当前引用计数（清理前后各取一次，写进 {@code media_cleanup_task}
     * 的 {@code before_count}/{@code after_count}，契约 SQ-07 需要）。
     *
     * <p><b>刻意不带 {@code deleted_at IS NULL}</b>：清理任务在
     * {@code markDeleted} 之后还要取一次 after，而那时行已经软删了。
     * 带上过滤会让查询返回零行、{@code coalesce} 兜不住
     * （没有行就没有 coalesce 的机会），基本类型 {@code long} 直接抛
     * {@code BindingException: attempted to return null from a method with a
     * primitive return type}——现象是清理任务永远 FAILED。
     */
    @Select("""
            SELECT coalesce(ref_count, 0) FROM media_asset
             WHERE id = #{mediaId}
            """)
    long countReferences(@Param("mediaId") Long mediaId);

    /** 对象键（清理时要拿它去删对象存储；已被软删也读得到）。 */
    @Select("""
            SELECT object_key FROM media_asset
             WHERE id = #{mediaId}
            """)
    String findObjectKey(@Param("mediaId") Long mediaId);

    /**
     * 清理专用：不依赖 {@code tenant_id} 把行标成 DELETED。
     *
     * <p>为什么不用 {@code softDelete}：那条语句要求
     * {@code tenant_id = #{tenantId}}，而系统扫描器建的清理任务
     * {@code media_cleanup_task.tenant_id} 是 null（V4:434 允许为空）。
     * 按租户过滤会让这类任务永远删不掉行。
     */
    @Update("""
            UPDATE media_asset
               SET status = 'DELETED', deleted_at = now(), updated_at = now(),
                   ref_count = 0
             WHERE id = #{mediaId} AND deleted_at IS NULL
            """)
    int markDeleted(@Param("mediaId") Long mediaId, @Param("tenantId") Long tenantId);
}
