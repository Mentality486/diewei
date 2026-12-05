package com.diewei.domain.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.system.entity.JobExecutionLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 任务执行明细访问。
 *
 * <p><b>为什么写入要 {@code ON CONFLICT DO NOTHING}</b>：workers 会用
 * {@code attempt_no} 做幂等键。任务重投时同一 {@code attempt_no} 可能被写两次
 * （ack 后重投、或 PEL 回收），撞上 {@code ux_job_exec_attempt} 就跳过，
 * 而不是让整个任务失败。
 */
@Mapper
public interface JobExecutionLogMapper extends BaseMapper<JobExecutionLog> {

    /** 开始一次尝试。 */
    @Insert("""
            INSERT INTO job_execution_log
                (tenant_id, job_id, attempt_no, worker_id, status, started_at)
            VALUES (#{tenantId}, #{jobId}, #{attemptNo}, #{workerId}, 'RUNNING', now())
            ON CONFLICT (job_id, attempt_no) DO NOTHING
            """)
    int insertAttempt(JobExecutionLog log);

    /** 结束一次尝试。 */
    @Update("""
            UPDATE job_execution_log
               SET status = #{status}, finished_at = now(),
                   duration_ms = CAST(EXTRACT(EPOCH FROM (now() - started_at)) * 1000 AS INTEGER),
                   error_message = #{errorMessage}, stack_digest = #{stackDigest},
                   updated_at = now()
             WHERE job_id = #{jobId} AND attempt_no = #{attemptNo} AND deleted_at IS NULL
            """)
    int finishAttempt(@Param("jobId") Long jobId,
                      @Param("attemptNo") int attemptNo,
                      @Param("status") String status,
                      @Param("errorMessage") String errorMessage,
                      @Param("stackDigest") String stackDigest);

    /** 某任务的全部尝试（后台详情用，倒序）。 */
    @Select("""
            SELECT * FROM job_execution_log
             WHERE job_id = #{jobId} AND deleted_at IS NULL
             ORDER BY attempt_no DESC
            """)
    List<JobExecutionLog> listByJob(@Param("jobId") Long jobId);
}
