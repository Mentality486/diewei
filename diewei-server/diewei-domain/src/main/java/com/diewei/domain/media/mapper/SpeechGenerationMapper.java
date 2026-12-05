package com.diewei.domain.media.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.media.entity.SpeechGeneration;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 语音合成记录访问。
 */
@Mapper
public interface SpeechGenerationMapper extends BaseMapper<SpeechGeneration> {

    /** 某消息最近一次合成（契约：同一消息已有 READY 直接返回）。 */
    @Select("""
            SELECT * FROM speech_generation
             WHERE tenant_id = #{tenantId} AND message_id = #{messageId} AND user_id = #{userId}
               AND deleted_at IS NULL
             ORDER BY id DESC LIMIT 1
            """)
    SpeechGeneration findLatestByMessage(@Param("tenantId") Long tenantId,
                                         @Param("userId") Long userId,
                                         @Param("messageId") Long messageId);

    /** 某消息进行中的合成（用于「已有排队中任务」的幂等）。 */
    @Select("""
            SELECT * FROM speech_generation
             WHERE tenant_id = #{tenantId} AND message_id = #{messageId} AND user_id = #{userId}
               AND status IN ('PENDING', 'GENERATING') AND deleted_at IS NULL
             ORDER BY id DESC LIMIT 1
            """)
    SpeechGeneration findInProgress(@Param("tenantId") Long tenantId,
                                    @Param("userId") Long userId,
                                    @Param("messageId") Long messageId);

    /** 取一条并校验归属。 */
    @Select("""
            SELECT * FROM speech_generation
             WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId}
               AND deleted_at IS NULL
            """)
    SpeechGeneration findOwned(@Param("tenantId") Long tenantId,
                               @Param("userId") Long userId,
                               @Param("id") Long id);

    @Update("""
            UPDATE speech_generation
               SET status = 'GENERATING', updated_at = now()
             WHERE id = #{id} AND status IN ('PENDING', 'GENERATING') AND deleted_at IS NULL
            """)
    int markGenerating(@Param("id") Long id);

    @Update("""
            UPDATE speech_generation
               SET status = 'READY', output_media_id = #{outputMediaId},
                   latency_ms = #{latencyMs}, updated_at = now()
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    int markReady(@Param("id") Long id,
                  @Param("outputMediaId") Long outputMediaId,
                  @Param("latencyMs") Integer latencyMs);

    @Update("""
            UPDATE speech_generation
               SET status = 'FAILED', error_message = #{error}, latency_ms = #{latencyMs},
                   updated_at = now()
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    int markFailed(@Param("id") Long id,
                   @Param("error") String error,
                   @Param("latencyMs") Integer latencyMs);

    /** 待处理的合成任务（worker 兜底扫描）。 */
    @Select("""
            SELECT * FROM speech_generation
             WHERE status = 'PENDING' AND deleted_at IS NULL
             ORDER BY id ASC LIMIT #{limit}
            """)
    List<SpeechGeneration> listPending(@Param("limit") int limit);
}
