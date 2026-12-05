package com.diewei.domain.media.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.media.entity.AudioProcessingJob;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 音频处理任务访问。
 */
@Mapper
public interface AudioProcessingJobMapper extends BaseMapper<AudioProcessingJob> {

    /** 取某媒体进行中的 ASR 任务（用于「已有任务时返回它」的幂等）。 */
    @Select("""
            SELECT * FROM audio_processing_job
             WHERE tenant_id = #{tenantId} AND media_id = #{mediaId}
               AND job_type = 'ASR' AND status IN ('PENDING', 'RUNNING')
               AND deleted_at IS NULL
             ORDER BY id DESC LIMIT 1
            """)
    AudioProcessingJob findInProgressAsr(@Param("tenantId") Long tenantId,
                                         @Param("mediaId") Long mediaId);

    /** 取一个任务并校验租户。 */
    @Select("""
            SELECT * FROM audio_processing_job
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    AudioProcessingJob findOwned(@Param("tenantId") Long tenantId,
                                 @Param("id") Long id);

    /** 置进行中。 */
    @Update("""
            UPDATE audio_processing_job
               SET status = 'RUNNING', started_at = COALESCE(started_at, now()),
                   attempts = attempts + 1, updated_at = now()
             WHERE id = #{id} AND status IN ('PENDING', 'RUNNING') AND deleted_at IS NULL
            """)
    int markRunning(@Param("id") Long id);

    /** 置成功。 */
    @Update("""
            UPDATE audio_processing_job
               SET status = 'SUCCEEDED', finished_at = now(), updated_at = now()
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    int markSucceeded(@Param("id") Long id);

    /** 置失败。 */
    @Update("""
            UPDATE audio_processing_job
               SET status = 'FAILED', finished_at = now(), error_message = #{error},
                   updated_at = now()
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    int markFailed(@Param("id") Long id, @Param("error") String error);
}
