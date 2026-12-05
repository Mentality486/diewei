package com.diewei.domain.media.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.media.entity.MediaAnalysis;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 图片分析结果访问。
 *
 * <p><b>upsert 的 ON CONFLICT 必须逐字复述部分唯一索引的条件</b>（D-076 的同类坑）：
 * 库上是 {@code ux_media_analysis (media_id, analysis_type) WHERE deleted_at IS NULL}，
 * 那么 {@code ON CONFLICT (media_id, analysis_type) WHERE deleted_at IS NULL} 才能命中它。
 * 漏掉 {@code WHERE} 会报
 * {@code there is no unique or exclusion constraint matching the ON CONFLICT specification}。
 *
 * <p><b>为什么不建实体就写 SQL</b>：本表有实体（要读出来展示），所以这里用
 * {@link BaseMapper} 的 {@code insert} 走实体映射，只有 upsert 这种 MyBatis-Plus
 * 不支持的语句才手写。
 */
@Mapper
public interface MediaAnalysisMapper extends BaseMapper<MediaAnalysis> {

    /**
     * 写入或覆盖一次分析结果。
     *
     * <p>{@code result_json} 是 jsonb 列，手写 SQL 不经过实体 typeHandler，
     * 必须 {@code CAST(#{resultJson} AS jsonb)}。
     */
    @Insert("""
            INSERT INTO media_analysis
                (tenant_id, media_id, analysis_type, model_id, result_text, result_json,
                 status, error_message, latency_ms)
            VALUES (#{tenantId}, #{mediaId}, #{analysisType}, #{modelId}, #{resultText},
                    CAST(#{resultJson} AS jsonb), #{status}, #{errorMessage}, #{latencyMs})
            ON CONFLICT (media_id, analysis_type) WHERE deleted_at IS NULL
            DO UPDATE SET
                model_id = EXCLUDED.model_id,
                result_text = EXCLUDED.result_text,
                result_json = EXCLUDED.result_json,
                status = EXCLUDED.status,
                error_message = EXCLUDED.error_message,
                latency_ms = EXCLUDED.latency_ms,
                updated_at = now()
            """)
    int upsert(MediaAnalysis analysis);

    /** 取某媒体的某种分析（不存在返回 null）。 */
    @Select("""
            SELECT * FROM media_analysis
             WHERE tenant_id = #{tenantId} AND media_id = #{mediaId}
               AND analysis_type = #{analysisType} AND deleted_at IS NULL
            """)
    MediaAnalysis findOne(@Param("tenantId") Long tenantId,
                          @Param("mediaId") Long mediaId,
                          @Param("analysisType") String analysisType);

    /**
     * 分页列出某媒体的全部分析（游标 + 类型过滤）。
     *
     * <p>手写 SQL 读 jsonb 必须 {@code result_json::text AS result_json}，
     * 否则静默 null（不报错）——这是第 6 批实测过的坑。
     */
    @Select("""
            <script>
            SELECT id, tenant_id, media_id, analysis_type, model_id, result_text,
                   result_json::text AS result_json, status, error_message, latency_ms,
                   created_at, updated_at, deleted_at
              FROM media_analysis
             WHERE tenant_id = #{tenantId} AND media_id = #{mediaId} AND deleted_at IS NULL
            <if test="analysisType != null"> AND analysis_type = #{analysisType} </if>
            <if test="cursorAt != null"> AND (created_at, id) &lt; (#{cursorAt}, #{cursorId}) </if>
             ORDER BY created_at DESC, id DESC
             LIMIT #{limit}
            </script>
            """)
    List<MediaAnalysis> listPage(@Param("tenantId") Long tenantId,
                                 @Param("mediaId") Long mediaId,
                                 @Param("analysisType") String analysisType,
                                 @Param("cursorAt") Instant cursorAt,
                                 @Param("cursorId") Long cursorId,
                                 @Param("limit") int limit);

    /** 软删某媒体的全部分析（媒体删除时级联）。 */
    @Update("""
            UPDATE media_analysis
               SET deleted_at = now(), updated_at = now()
             WHERE media_id = #{mediaId} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int softDeleteByMedia(@Param("tenantId") Long tenantId, @Param("mediaId") Long mediaId);
}
