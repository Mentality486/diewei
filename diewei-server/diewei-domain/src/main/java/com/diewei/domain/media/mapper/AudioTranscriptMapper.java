package com.diewei.domain.media.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.media.entity.AudioTranscript;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 音频转写访问。
 *
 * <p>与 {@link MediaAnalysisMapper} 同一套 upsert 口径：库上的
 * {@code ux_audio_transcript_media (media_id) WHERE deleted_at IS NULL}
 * 决定了 {@code ON CONFLICT (media_id) WHERE deleted_at IS NULL} 的写法。
 */
@Mapper
public interface AudioTranscriptMapper extends BaseMapper<AudioTranscript> {

    @Insert("""
            INSERT INTO audio_transcript
                (tenant_id, media_id, model_id, language, transcript, segments,
                 duration_ms, confidence, status, error_message)
            VALUES (#{tenantId}, #{mediaId}, #{modelId}, #{language}, #{transcript},
                    CAST(#{segments} AS jsonb), #{durationMs}, #{confidence},
                    #{status}, #{errorMessage})
            ON CONFLICT (media_id) WHERE deleted_at IS NULL
            DO UPDATE SET
                model_id = EXCLUDED.model_id,
                language = EXCLUDED.language,
                transcript = EXCLUDED.transcript,
                segments = EXCLUDED.segments,
                duration_ms = EXCLUDED.duration_ms,
                confidence = EXCLUDED.confidence,
                status = EXCLUDED.status,
                error_message = EXCLUDED.error_message,
                updated_at = now()
            """)
    int upsert(AudioTranscript transcript);

    /** 取某媒体的转写（不存在返回 null）。jsonb 列必须 {@code ::text}。 */
    @Select("""
            SELECT id, tenant_id, media_id, model_id, language, transcript,
                   segments::text AS segments, duration_ms, confidence, status,
                   error_message, created_at, updated_at, deleted_at
              FROM audio_transcript
             WHERE tenant_id = #{tenantId} AND media_id = #{mediaId} AND deleted_at IS NULL
             LIMIT 1
            """)
    AudioTranscript findByMedia(@Param("tenantId") Long tenantId,
                                @Param("mediaId") Long mediaId);
}
