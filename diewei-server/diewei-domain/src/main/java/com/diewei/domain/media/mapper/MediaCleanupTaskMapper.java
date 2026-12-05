package com.diewei.domain.media.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.media.entity.MediaCleanupTask;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 媒体清理任务访问。
 *
 * <p><b>后台列表不能强制按 {@code tenant_id} 过滤</b>：系统级扫描产生的任务
 * {@code tenant_id} 为 null，强制过滤会把它们整个藏起来。所以
 * {@link #listPage} 的 {@code tenantId} 是可选的 <b>null 表示「全部租户」</b>，
 * 只有后台（{@code content:read} 权限）才会传 null。
 */
@Mapper
public interface MediaCleanupTaskMapper extends BaseMapper<MediaCleanupTask> {

    /** 后台分页（tenantId 为 null 表示所有租户）。 */
    @Select("""
            <script>
            SELECT * FROM media_cleanup_task
             WHERE deleted_at IS NULL
            <if test="tenantId != null"> AND tenant_id = #{tenantId} </if>
            <if test="status != null"> AND status = #{status} </if>
             ORDER BY id DESC
             LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<MediaCleanupTask> listPage(@Param("tenantId") Long tenantId,
                                    @Param("status") String status,
                                    @Param("limit") int limit,
                                    @Param("offset") long offset);

    /** 配套计数（同条件）。 */
    @Select("""
            <script>
            SELECT count(*) FROM media_cleanup_task
             WHERE deleted_at IS NULL
            <if test="tenantId != null"> AND tenant_id = #{tenantId} </if>
            <if test="status != null"> AND status = #{status} </if>
            </script>
            """)
    long countPage(@Param("tenantId") Long tenantId,
                   @Param("status") String status);

    /** 到期待执行的任务。 */
    @Select("""
            SELECT * FROM media_cleanup_task
             WHERE status = 'PENDING' AND execute_at &lt;= now() AND deleted_at IS NULL
             ORDER BY execute_at ASC LIMIT #{limit}
            """)
    List<MediaCleanupTask> listDue(@Param("limit") int limit);

    /** 认领（只认 PENDING，防两个 worker 同时清同一个对象）。 */
    @Update("""
            UPDATE media_cleanup_task
               SET status = 'RUNNING', started_at = COALESCE(started_at, now()), updated_at = now()
             WHERE id = #{id} AND status = 'PENDING' AND deleted_at IS NULL
            """)
    int claim(@Param("id") Long id);

    @Update("""
            UPDATE media_cleanup_task
               SET status = 'SUCCEEDED', finished_at = now(),
                   before_count = #{beforeCount}, after_count = #{afterCount}, updated_at = now()
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    int markSucceeded(@Param("id") Long id,
                      @Param("beforeCount") Integer beforeCount,
                      @Param("afterCount") Integer afterCount);

    @Update("""
            UPDATE media_cleanup_task
               SET status = 'FAILED', finished_at = now(), error_message = #{error},
                   updated_at = now()
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    int markFailed(@Param("id") Long id, @Param("error") String error);

    @Update("""
            UPDATE media_cleanup_task
               SET status = 'SKIPPED', finished_at = now(), error_message = #{reason},
                   updated_at = now()
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    int markSkipped(@Param("id") Long id, @Param("reason") String reason);

    /** 某媒体是否有未完成的清理任务（避免重复入队）。 */
    @Select("""
            SELECT count(*) FROM media_cleanup_task
             WHERE media_id = #{mediaId} AND status IN ('PENDING', 'RUNNING')
               AND deleted_at IS NULL
            """)
    long countInProgress(@Param("mediaId") Long mediaId);

    /** 统计清理完成情况（后台存储概览用）。 */
    @Select("""
            SELECT count(*) FROM media_cleanup_task
             WHERE status = 'SUCCEEDED' AND deleted_at IS NULL AND finished_at >= #{since}
            """)
    long countSucceededSince(@Param("since") Instant since);
}
