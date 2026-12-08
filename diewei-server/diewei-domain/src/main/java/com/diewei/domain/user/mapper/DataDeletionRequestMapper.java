package com.diewei.domain.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.user.entity.DataDeletionRequest;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 账号注销申请访问。
 *
 * <p><b>为什么没有 {@code deleteById}</b>：这张表是合规证据。用户撤销后记录仍要留着
 * （「什么时候申请过、什么时候撤的」），所以只软删、不改状态历史。真正要清的理由只有
 * 「用户行已被物理删除且保留期满」，那是独立的运维动作，不该出现在业务代码里。
 */
@Mapper
public interface DataDeletionRequestMapper extends BaseMapper<DataDeletionRequest> {

    /**
     * 取当前进行中的申请。
     *
     * <p>依赖部分唯一索引 {@code ux_deletion_active}——同一用户最多一条进行中，
     * 所以这里 {@code LIMIT 1} 不会丢数据，只是让 SQL 明确它只可能有一条。
     */
    @Select("""
            SELECT * FROM data_deletion_request
             WHERE tenant_id = #{tenantId} AND user_id = #{userId}
               AND status IN ('PENDING', 'SCHEDULED', 'RUNNING')
               AND deleted_at IS NULL
             ORDER BY id DESC
             LIMIT 1
            """)
    DataDeletionRequest findActive(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /** 取最近一条（含已结束的），用于撤销后回显状态。 */
    @Select("""
            SELECT * FROM data_deletion_request
             WHERE tenant_id = #{tenantId} AND user_id = #{userId} AND deleted_at IS NULL
             ORDER BY id DESC
             LIMIT 1
            """)
    DataDeletionRequest findLatest(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /** 按 id 取并限租户（跨租户一律当不存在，由调用方返 1904）。 */
    @Select("""
            SELECT * FROM data_deletion_request
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    DataDeletionRequest findOwned(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /**
     * 按 id 取，不限租户（执行器专用）。
     *
     * <p><b>为什么不复用 {@code findOwned}</b>：执行器拿到的只有 {@code requestId}，
     * 它在 {@code async_job} 里跑、没有 HTTP 身份上下文；而按 id + tenantId 查就需要
     * 先把 tenantId 从载荷里读出来，再拿它去校验——那等于自己校验自己。
     * 真正的隔离边界在「谁能投递这条任务」：只有 {@code AccountDeletionSweeper}
     * 会投，而它只扫自己的库。检索路径上多一个租户条件在这里不增加安全性，
     * 只会让「载荷漏了 tenantId」变成静默跳过。
     *
     * <p>返回的行里带着真实的 {@code tenant_id / user_id}，后者是清除的主体；
     * 若两列为 NULL（上一次执行把用户删掉了），调用方必须拒绝执行——
     * 按 tenantId 删会误删同租户的其它成员。
     */
    @Select("""
            SELECT * FROM data_deletion_request
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    DataDeletionRequest findById(@Param("id") Long id);

    /**
     * 插入，撞唯一索引时静默跳过。
     *
     * <p>用 {@code ON CONFLICT DO NOTHING} 而不是先查后插：连点两次提交在「查到没有」与
     * 「插入」之间有一个窗口，两次都会进到插入，第二次就会撞 {@code ux_deletion_active} 抛异常。
     * 返回 0 表示已有进行中的申请，调用方据此返 1906。
     */
    @Insert("""
            INSERT INTO data_deletion_request
                (tenant_id, user_id, subject_hash, scope_type, reason, status,
                 requested_at, execute_at, step_status)
            VALUES
                (#{tenantId}, #{userId}, #{subjectHash}, #{scopeType}, #{reason}, #{status},
                 #{requestedAt}, #{executeAt}, '{}'::jsonb)
            ON CONFLICT DO NOTHING
            """)
    int insertIgnoreActive(DataDeletionRequest request);

    /**
     * 撤销：PENDING/SCHEDULED → CANCELLED。
     *
     * <p>{@code WHERE status IN ('PENDING','SCHEDULED')} 是硬边界：进入 RUNNING 之后
     * 数据已经在删了，此时「撤销」只能给出一个半删的账号。返回 0 表示已开始执行，调用方返 1905。
     */
    @Update("""
            UPDATE data_deletion_request
               SET status = 'CANCELLED', cancelled_at = #{now}, updated_at = now()
             WHERE id = #{id} AND status IN ('PENDING', 'SCHEDULED')
            """)
    int cancel(@Param("id") Long id, @Param("now") Instant now);

    /**
     * 抢占到期任务：PENDING → SCHEDULED（排期）再 RUNNING 由执行器推进。
     *
     * <p>两步而不是一步：排期与执行之间隔着一次「把 job 投进队列」的写库操作，
     * 如果直接置 RUNNING 而投递失败，任务会永远停在 RUNNING 且没人重试。
     * 置 SCHEDULED 之后即使投递失败，下一轮扫描还能再捞到它。
     */
    @Update("""
            UPDATE data_deletion_request
               SET status = 'SCHEDULED', updated_at = now()
             WHERE id = #{id} AND status = 'PENDING'
            """)
    int markScheduled(@Param("id") Long id);

    /** 执行器抢占：SCHEDULED → RUNNING。返回 0 表示别人先抢到了。 */
    @Update("""
            UPDATE data_deletion_request
               SET status = 'RUNNING', started_at = now(), updated_at = now()
             WHERE id = #{id} AND status = 'SCHEDULED'
            """)
    int claim(@Param("id") Long id);

    /**
     * 到期待执行的申请（每日扫描器的取数）。
     *
     * <p>走 {@code ix_deletion_due} 部分索引——它的条件就写死
     * {@code status IN ('PENDING','SCHEDULED') AND deleted_at IS NULL}，
     * 所以这里必须用同样的条件才能命中索引；否则 16 个分区式的全表扫会随用户量线性变慢。
     */
    @Select("""
            SELECT * FROM data_deletion_request
             WHERE status IN ('PENDING', 'SCHEDULED')
               AND execute_at <= #{now} AND deleted_at IS NULL
             ORDER BY execute_at
             LIMIT #{limit}
            """)
    List<DataDeletionRequest> listDue(@Param("now") Instant now, @Param("limit") int limit);

    /** 收尾（成功）。 */
    @Update("""
            UPDATE data_deletion_request
               SET status = 'SUCCEEDED', finished_at = #{now}, updated_at = now(),
                   error_message = NULL
             WHERE id = #{id}
            """)
    int markSucceeded(@Param("id") Long id, @Param("now") Instant now);

    /** 收尾（失败）。失败不回退到 PENDING：留下的半删状态需要人工介入，自动重来会重复删。 */
    @Update("""
            UPDATE data_deletion_request
               SET status = 'FAILED', finished_at = #{now}, updated_at = now(),
                   error_message = #{error}
             WHERE id = #{id}
            """)
    int markFailed(@Param("id") Long id, @Param("error") String error, @Param("now") Instant now);

    /** 记录断点：执行器每完成一步写一次 {@code step_status}，失败重试时从断点继续。 */
    @Update("""
            UPDATE data_deletion_request
               SET step_status = #{stepStatus}::jsonb, updated_at = now()
             WHERE id = #{id}
            """)
    int updateStepStatus(@Param("id") Long id, @Param("stepStatus") String stepStatus);

    // ------------------------------------------------------------------
    // 第 9 批（后台接口）新增。上面已有的方法一律不改。
    // ------------------------------------------------------------------

    /**
     * 后台注销申请分页列表（{@code GET /api/v1/admin/deletion-requests}）。
     *
     * <p>不带 {@code tenant_id}：后台是跨租户视图，按状态与时间看全平台。
     *
     * <p><b>默认排序把「还在冷静期里」的排前面</b>：用
     * {@code CASE WHEN status IN ('PENDING','SCHEDULED') THEN 0 ELSE 1 END}
     * 做第一排序键，再按 {@code execute_at} 升序。
     * 理由是这两类状态<b>还能被用户撤销</b>，是唯一需要运营关注是否会误删的窗口；
     * 已 {@code SUCCEEDED} 的记录只是合规证据，翻出来看一眼就够了。
     * 若按 {@code id DESC} 排，一个刚注销成功的账号会把这批待执行的压在后面。
     *
     * <p>{@code execute_at} 可能为 null（申请刚创建、还没排期），
     * 用 {@code NULLS LAST} 让它们沉底，不要因为「没有时间」就排在最前面干扰判断。
     */
    @Select("""
            <script>
            SELECT * FROM data_deletion_request
            WHERE deleted_at IS NULL
            <if test="status != null and status != ''">
              AND status = #{status}
            </if>
            <if test="userId != null">
              AND user_id = #{userId}
            </if>
            ORDER BY CASE WHEN status IN ('PENDING', 'SCHEDULED') THEN 0 ELSE 1 END ASC,
                     execute_at ASC NULLS LAST,
                     id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<DataDeletionRequest> listPage(@Param("status") String status,
                                       @Param("userId") Long userId,
                                       @Param("limit") int limit,
                                       @Param("offset") long offset);

    /** 与 {@link #listPage} 同条件的总数。 */
    @Select("""
            <script>
            SELECT COUNT(*) FROM data_deletion_request
            WHERE deleted_at IS NULL
            <if test="status != null and status != ''">
              AND status = #{status}
            </if>
            <if test="userId != null">
              AND user_id = #{userId}
            </if>
            </script>
            """)
    long countPage(@Param("status") String status, @Param("userId") Long userId);
}
