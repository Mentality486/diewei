package com.diewei.domain.user.mapper;

import com.diewei.domain.user.model.DeletionRequestAdminRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 后台注销申请的专用写入与联表查询（第 9 批）。
 *
 * <p><b>为什么不复用 {@code DataDeletionRequestMapper}</b>：那个文件是基础层分片在改的
 * （它加了 {@code listPage}/{@code countPage}），并行改同一文件必然互相覆盖。
 * 而本分片需要的三件事它都没有：
 * <ol>
 *   <li><b>列表要显示脱敏邮箱</b>——{@code data_deletion_request} 上只有 {@code user_id}，
 *       邮箱要 join {@code app_user}。分两次查（先查申请、再按 user_id 批量查邮箱）
 *       会多一次往返，而且注销完成后 {@code app_user} 行已被物理删除，
 *       第二次查询会静默漏掉一批（看起来像「邮箱字段有 bug」）。用一个 LEFT JOIN 一次取回。</li>
 *   <li><b>「立即执行」需要把 {@code execute_at} 提前到 now</b>——这是本批新增的语义，
 *       既有 Mapper 里没有任何一条能改写执行时刻的 SQL。</li>
 *   <li><b>执行前要按 {@code subject_hash} 做二次确认</b>——需要一条只读的单行查询，
 *       且必须能读到<b>已软删</b>的行（用户撤销后又申请的场景）。</li>
 * </ol>
 */
@Mapper
public interface AdminDeletionQueryMapper {

    /**
     * 后台注销申请分页列表（{@code GET /api/v1/admin/deletion-requests}）。
     *
     * <p><b>{@code LEFT JOIN} 而不是内连接</b>：注销执行成功后 {@code app_user}
     * 行被物理删除，{@code user_id} 被 {@code ON DELETE SET NULL} 置空。
     * 这类历史记录恰恰是合规证据，必须留在列表里（{@code userEmail} 显示为空）。
     * 内连接会让它们从后台彻底消失——运营查「这个账号到底删没删」时查不到任何记录。
     *
     * <p><b>排序与 {@code DataDeletionRequestMapper#listPage} 保持一致</b>：
     * 冷静期内的（{@code PENDING}/{@code SCHEDULED}）排最前，因为那是唯一
     * 「还可能被撤销、可能误删」的窗口；已完成的只是证据，排在后面。
     */
    @Select("""
            <script>
            SELECT r.id AS id,
                   r.user_id AS user_id,
                   u.email AS user_email,
                   r.scope_type AS scope_type,
                   r.status AS status,
                   r.requested_at AS requested_at,
                   r.execute_at AS execute_at,
                   r.started_at AS started_at,
                   r.finished_at AS finished_at,
                   r.cancelled_at AS cancelled_at,
                   r.step_status::text AS step_status,
                   r.error_message AS error_message,
                   r.subject_hash AS subject_hash
              FROM data_deletion_request r
              LEFT JOIN app_user u ON u.id = r.user_id
             WHERE r.deleted_at IS NULL
            <if test="statuses != null and statuses.size() > 0">
               AND r.status IN
               <foreach collection="statuses" item="st" open="(" separator="," close=")">
                 #{st}
               </foreach>
            </if>
            <if test="userId != null">
               AND r.user_id = #{userId}
            </if>
             ORDER BY CASE WHEN r.status IN ('PENDING', 'SCHEDULED') THEN 0 ELSE 1 END ASC,
                      r.execute_at ASC NULLS LAST,
                      r.id DESC
             LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<DeletionRequestAdminRow> listPage(@Param("statuses") List<String> statuses,
                                           @Param("userId") Long userId,
                                           @Param("limit") int limit,
                                           @Param("offset") long offset);

    /** 与 {@link #listPage} 完全同条件的总数。 */
    @Select("""
            <script>
            SELECT COUNT(*)
              FROM data_deletion_request r
             WHERE r.deleted_at IS NULL
            <if test="statuses != null and statuses.size() > 0">
               AND r.status IN
               <foreach collection="statuses" item="st" open="(" separator="," close=")">
                 #{st}
               </foreach>
            </if>
            <if test="userId != null">
               AND r.user_id = #{userId}
            </if>
            </script>
            """)
    long countPage(@Param("statuses") List<String> statuses,
                   @Param("userId") Long userId);

    /** 按 id 取一条（含软删），供执行前的二次确认比对 {@code subject_hash}。 */
    @Select("""
            SELECT r.id AS id,
                   r.user_id AS user_id,
                   u.email AS user_email,
                   r.scope_type AS scope_type,
                   r.status AS status,
                   r.requested_at AS requested_at,
                   r.execute_at AS execute_at,
                   r.started_at AS started_at,
                   r.finished_at AS finished_at,
                   r.cancelled_at AS cancelled_at,
                   r.step_status::text AS step_status,
                   r.error_message AS error_message,
                   r.subject_hash AS subject_hash
              FROM data_deletion_request r
              LEFT JOIN app_user u ON u.id = r.user_id
             WHERE r.id = #{id}
               AND r.deleted_at IS NULL
            """)
    DeletionRequestAdminRow findById(@Param("id") Long id);

    /**
     * 把执行时刻提前到 {@code now}，让扫描器下一轮就把它捞走。
     *
     * <p><b>只改 {@code execute_at}，不直接置 RUNNING、也不删任何数据</b>：
     * 真正的删除由 {@code AccountDeletionSweeper} → {@code JobType.DELETION} →
     * {@code AccountPurgeService} 跑（四十多张表、几分钟，不能在任何 HTTP 线程里做）。
     * 后台这个端点做的是「把 7 天冷静期缩短到 0」，之后完全复用同一条链路——
     * 这样「后台强删」与「到期自然删」走的是同一套级联逻辑，
     * 不会出现「后台删漏了两张表」这种只在合规审计时才发现的窟窿。
     *
     * <p>{@code WHERE status IN ('PENDING','SCHEDULED')} 是并发闸：
     * 两个管理员同时点「立即执行」，第二个会拿到 0 行，接口层据此返回
     * 1905（已开始执行）而不是再排一次期。
     *
     * <p>走 {@code ix_deletion_due}（{@code execute_at} 上的部分索引，条件写死
     * {@code status IN ('PENDING','SCHEDULED')}）：这里改的正是该索引的键，
     * 条件与该索引谓词一致，不会造成整表重写。
     *
     * @return 受影响行数；0 表示状态已不是可执行的两种之一
     */
    @Update("""
            UPDATE data_deletion_request
               SET execute_at = #{now},
                   updated_at = now()
             WHERE id = #{id}
               AND status IN ('PENDING', 'SCHEDULED')
               AND deleted_at IS NULL
            """)
    int expedite(@Param("id") Long id, @Param("now") Instant now);

    /**
     * 记录「由哪个管理员发起了强制注销」。
     *
     * <p>写进 {@code reason} 而不是新加列：这张表的 {@code reason} 是「为什么删」，
     * 后台强删的原因本身就属于它；管理员 id 放 {@code audit_log} 里（{@code AdminAudit} 负责），
     * 表结构不动（第 9 批不开新迁移列）。
     *
     * <p>只在 {@code reason} 为空时补写（{@code COALESCE}）：用户自己填过的注销原因
     * 比运营的操作备注更有价值，不能被覆盖掉。
     */
    @Update("""
            UPDATE data_deletion_request
               SET reason = COALESCE(reason, #{reason}),
                   updated_at = now()
             WHERE id = #{id}
            """)
    int noteAdminReason(@Param("id") Long id, @Param("reason") String reason);
}
