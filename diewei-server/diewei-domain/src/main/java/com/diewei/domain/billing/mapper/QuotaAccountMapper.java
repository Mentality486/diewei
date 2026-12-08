package com.diewei.domain.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.billing.entity.QuotaAccount;
import com.diewei.domain.billing.model.QuotaAccountAdminRow;
import com.diewei.domain.billing.model.QuotaAnomalyRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 额度账户 Mapper。
 *
 * <p><b>{@code available_amount} 不要在这里算</b>：库上有触发器
 * {@code trg_quota_account_guard}，每次 INSERT/UPDATE 都会把它重算为
 * {@code total_granted - used_amount - reserved_amount}。应用层再算一遍是多余的，
 * 而且两处口径一旦不同（比如应用层漏掉 reserved）就会互相覆盖。
 * 所以本类只改三个源头列，结果列交给触发器。
 *
 * <p>{@code version_no} 用「读-改-写 + WHERE version_no = ?」显式实现乐观锁，
 * 而不是靠 MyBatis-Plus 的 {@code @Version} 插件：插件只在{@code updateById} 路径生效，
 * 而本类的关键路径是自定义 {@code @Update}。
 */
@Mapper
public interface QuotaAccountMapper extends BaseMapper<QuotaAccount> {

    /** 按用户与类型查账户。 */
    @Select("""
            SELECT * FROM quota_account
             WHERE tenant_id = #{tenantId}
               AND user_id = #{userId}
               AND quota_type = #{quotaType}
               AND deleted_at IS NULL
            """)
    QuotaAccount findOne(@Param("tenantId") Long tenantId,
                         @Param("userId") Long userId,
                         @Param("quotaType") String quotaType);

    /**
     * 锁住某用户的额度账户行，直到当前事务结束。
     *
     * <p><b>为什么需要它</b>：{@code settle} 与 {@code release} 用的是
     * 「读流水判断是否已终结 → 改账户 → 写流水」这三步，而它们分处不同事务、
     * 不同线程（SSE 线程收尾 vs 用户点取消的 HTTP 线程）。{@code version_no}
     * 乐观锁只能保证「单次 UPDATE 不丢」，管不住「两边各自读到『还没终结』，
     * 然后一个 settle 一个 release 都成功」——那会让 {@code reserved_amount}
     * 被多减一次，减掉的是<b>别的并发轮次</b>的预扣（实测 2048 就这么丢的）。
     *
     * <p>所以判断与执行必须在同一把行锁下串行化。粒度是单个账户，
     * 也就是「同一用户的两次对话不并发结算」，这个代价可以接受：
     * 结算只是一条 UPDATE 的时长，不是上游调用的时长。
     *
     * <p>只 SELECT 主键列：{@code FOR UPDATE} 锁的是整行，没必要把 JSON 宽列捞回来。
     */
    @Select("""
            SELECT id FROM quota_account
             WHERE tenant_id = #{tenantId}
               AND user_id = #{userId}
               AND quota_type = #{quotaType}
               AND deleted_at IS NULL
             FOR UPDATE
            """)
    Long lockAccount(@Param("tenantId") Long tenantId,
                     @Param("userId") Long userId,
                     @Param("quotaType") String quotaType);

    /** 某用户全部额度账户（GET /me 的额度摘要用）。 */
    @Select("""
            SELECT * FROM quota_account
             WHERE tenant_id = #{tenantId}
               AND user_id = #{userId}
               AND deleted_at IS NULL
            """)
    List<QuotaAccount> listOfUser(@Param("tenantId") Long tenantId, @Param("userId") Long userId);

    /**
     * 发放额度（注册赠送 / 后台调整）。
     *
     * <p>只加 {@code total_granted}，{@code available_amount} 由触发器重算。
     * 用 {@code version_no = version_no + 1} 同时兼任乐观锁的版本推进。
     *
     * @return 受影响行数；0 表示版本已变，调用方须重读重试
     */
    @Update("""
            UPDATE quota_account
               SET total_granted = total_granted + #{amount},
                   version_no    = version_no + 1,
                   status        = CASE WHEN status = 'EXHAUSTED' THEN 'ACTIVE' ELSE status END,
                   updated_at    = #{now}
             WHERE id = #{id}
               AND version_no = #{expectedVersion}
               AND deleted_at IS NULL
            """)
    int grant(@Param("id") Long id,
              @Param("amount") long amount,
              @Param("expectedVersion") long expectedVersion,
              @Param("now") Instant now);

    /**
     * 预扣：把金额从 available 挪到 reserved。
     *
     * <p>幂等性由调用方的 {@code quota_transaction} 唯一键保证；
     * 这里用 {@code available_amount >= amount} 作为 WHERE 条件，
     * 让「余额不足」表现为 0 行受影响而不是把余额减成负数（{@code ck_quota_nonneg} 会直接抛）。
     *
     * @return 受影响行数；0 表示余额不足或版本冲突
     */
    @Update("""
            UPDATE quota_account
               SET reserved_amount = reserved_amount + #{amount},
                   version_no      = version_no + 1,
                   updated_at      = #{now}
             WHERE id = #{id}
               AND version_no = #{expectedVersion}
               AND total_granted - used_amount - reserved_amount >= #{amount}
               AND deleted_at IS NULL
            """)
    int reserve(@Param("id") Long id,
                @Param("amount") long amount,
                @Param("expectedVersion") long expectedVersion,
                @Param("now") Instant now);

    /**
     * 结算：把预扣转成实际消耗（{@code used_amount} 增加、{@code reserved_amount} 归还）。
     *
     * <p>{@code actualAmount} 可以小于预扣额（实际用量少于预估），差额自动退回
     * {@code available_amount}——这正是 {@link #release} 不需要被单独调用的原因。
     *
     * @param reservedAmount 当初预扣了多少
     * @param actualAmount   实际消耗多少
     */
    @Update("""
            UPDATE quota_account
               SET used_amount     = used_amount + #{actualAmount},
                   reserved_amount = GREATEST(reserved_amount - #{reservedAmount}, 0),
                   version_no      = version_no + 1,
                   status          = CASE
                                       WHEN total_granted - (used_amount + #{actualAmount})
                                            - GREATEST(reserved_amount - #{reservedAmount}, 0) <= 0
                                       THEN 'EXHAUSTED' ELSE status END,
                   updated_at      = #{now}
             WHERE id = #{id}
               AND version_no = #{expectedVersion}
               AND deleted_at IS NULL
            """)
    int settle(@Param("id") Long id,
               @Param("reservedAmount") long reservedAmount,
               @Param("actualAmount") long actualAmount,
               @Param("expectedVersion") long expectedVersion,
               @Param("now") Instant now);

    /** 释放预扣（调用失败、模型报错时用）。 */
    @Update("""
            UPDATE quota_account
               SET reserved_amount = GREATEST(reserved_amount - #{amount}, 0),
                   version_no      = version_no + 1,
                   updated_at      = #{now}
             WHERE id = #{id}
               AND version_no = #{expectedVersion}
               AND deleted_at IS NULL
            """)
    int release(@Param("id") Long id,
                @Param("amount") long amount,
                @Param("expectedVersion") long expectedVersion,
                @Param("now") Instant now);

    // ------------------------------------------------------------------
    // 第 9 批（后台接口）新增。上面已有的方法一律不改。
    // ------------------------------------------------------------------

    /**
     * 后台额度账户列表的投影列。别名全 snake_case，映射到 {@code QuotaAccountAdminRow}。
     *
     * <p><b>末尾那个空格是必需的</b>：这一串会被直接拼在 {@code SELECT} 与 {@code FROM}
     * 之间。拼进 SQL 的下一段是文本块，而文本块会剥离每行尾随空格，
     * 所以不能指望下一段自带前导空白——少这一个空格就拼出
     * {@code ... updated_at AS updated_atFROM quota_account}，编译期看不出来，
     * 运行到这个接口才报语法错。
     */
    String ADMIN_COLUMNS = "id AS account_id, "
            + "tenant_id AS tenant_id, "
            + "user_id AS user_id, "
            + "quota_type AS quota_type, "
            + "total_granted AS total_granted, "
            + "used_amount AS used_amount, "
            + "reserved_amount AS reserved_amount, "
            + "available_amount AS available_amount, "
            + "period_start AS period_start, "
            + "period_end AS period_end, "
            + "storage_used_bytes AS storage_used_bytes, "
            + "storage_quota_bytes AS storage_quota_bytes, "
            + "status AS status, "
            + "updated_at AS updated_at ";

    /**
     * 后台额度账户分页列表（{@code GET /api/v1/admin/quota/accounts}）。
     *
     * <p>{@code lowBalance} 的口径是「剩余不足总量的 10%」，用
     * {@code available_amount * 10 < total_granted} 表达，而不是一个写死的绝对阈值。
     * <b>为什么是比例而不是绝对值</b>：套餐之间的额度差了好几个数量级（免费版几万、
     * 专业版几百万），写死「低于 1000 算低额」会让专业版用户永远不进这个名单，
     * 而免费版用户一注册就全线告警。比例口径对两种用户都成立。
     *
     * <p>{@code available_amount} 为 0 时必然满足该条件（0 < 任何正数），
     * 这正是想要的：额度耗尽是最需要关注的状态。
     *
     * <p>排序按 {@code available_amount} 升序：最缺额度的排最前，
     * 运营从上往下看就是待处理顺序。
     */
    @Select("<script>SELECT " + ADMIN_COLUMNS + """
            FROM quota_account
            WHERE deleted_at IS NULL
            <if test="userId != null">
              AND user_id = #{userId}
            </if>
            <if test="quotaType != null and quotaType != ''">
              AND quota_type = #{quotaType}
            </if>
            <if test="lowBalance">
              AND total_granted &gt; 0
              AND available_amount * 10 &lt; total_granted
            </if>
            ORDER BY available_amount ASC, id ASC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<QuotaAccountAdminRow> listPage(@Param("userId") Long userId,
                                        @Param("quotaType") String quotaType,
                                        @Param("lowBalance") boolean lowBalance,
                                        @Param("limit") int limit,
                                        @Param("offset") long offset);

    /** 与 {@link #listPage} 同条件的总数。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM quota_account
            WHERE deleted_at IS NULL
            <if test="userId != null">
              AND user_id = #{userId}
            </if>
            <if test="quotaType != null and quotaType != ''">
              AND quota_type = #{quotaType}
            </if>
            <if test="lowBalance">
              AND total_granted &gt; 0
              AND available_amount * 10 &lt; total_granted
            </if>
            </script>
            """)
    long countPage(@Param("userId") Long userId,
                   @Param("quotaType") String quotaType,
                   @Param("lowBalance") boolean lowBalance);

    /**
     * 额度异常账户（{@code GET /api/v1/admin/quota/anomalies}）。
     *
     * <p><b>三种异常共用一条 SQL</b>，用 {@code CASE} 分出类型，而不是发三条查询
     * 再合并：三条查询各自分页会让 {@code total} 无法一次算准（要么多查一遍
     * 三个 COUNT，要么在校验层拼装 list），而这三类异常本质是同一次全表扫描
     * 里的三个互斥分支。
     *
     * <p>{@code CASE} 的优先级是「先看负余额，再看超发，最后才是对不上」：
     * 负余额是最严重的（记账已经错了），超发次之（多发额度但账还平），
     * 单纯对不上（{@code SETTLE_MISMATCH}）最轻——{@code trg_quota_account_guard}
     * 重算过一次就可能出现这类瞬时偏差。
     *
     * <p><b>第一个分支只判 {@code available_amount < 0}，不能再带
     * {@code total - used - reserved < 0}</b>：后者与第二个分支的
     * {@code used + reserved > total} 在代数上完全等价，一旦并进第一个分支，
     * {@code CASE} 从上往下取第一个命中，{@code OVER_GRANT} 就永远轮不到
     * ——三类异常会静默塌成两类（自检时用虚拟行实测到过：一条
     * {@code total=500 used=400 reserved=200} 的超发记录被判成了 NEGATIVE_BALANCE）。
     * 两者必须互斥才能各自可达：一个看「落库的余额列是否为负」，
     * 一个看「消耗是否超过授予」。
     *
     * <p>三个数都带 {@code COALESCE(..., 0)}：这三列在 DDL 里是
     * {@code NOT NULL DEFAULT 0}，理论上不会为 null，但算异常时如果真碰上 null，
     * {@code NULL < 0} 会变成 {@code UNKNOWN} 而静默漏掉这条记录——
     * 恰恰是最该被抓出来的那条。
     *
     * <p>异常用 {@code diff <> 0} 而非 {@code < 0}：正偏差同样是问题，
     * 「凭空多出额度」与「额度凭空少了」都要有人看。
     */
    @Select("""
            SELECT id AS account_id,
                   tenant_id AS tenant_id,
                   user_id AS user_id,
                   quota_type AS quota_type,
                   CASE
                     WHEN COALESCE(available_amount, 0) < 0
                       THEN 'NEGATIVE_BALANCE'
                     WHEN COALESCE(used_amount, 0) + COALESCE(reserved_amount, 0)
                          > COALESCE(total_granted, 0)
                       THEN 'OVER_GRANT'
                     ELSE 'SETTLE_MISMATCH'
                   END AS anomaly_type,
                   COALESCE(available_amount, 0) AS balance,
                   COALESCE(total_granted, 0) - COALESCE(used_amount, 0)
                     - COALESCE(reserved_amount, 0) AS expected,
                   COALESCE(available_amount, 0) - (COALESCE(total_granted, 0)
                     - COALESCE(used_amount, 0) - COALESCE(reserved_amount, 0)) AS diff,
                   updated_at AS detected_at
            FROM quota_account
            WHERE deleted_at IS NULL
              AND (
                    COALESCE(available_amount, 0) <> (COALESCE(total_granted, 0)
                      - COALESCE(used_amount, 0) - COALESCE(reserved_amount, 0))
                 OR COALESCE(used_amount, 0) + COALESCE(reserved_amount, 0)
                      > COALESCE(total_granted, 0)
                 OR COALESCE(available_amount, 0) < 0
              )
            ORDER BY ABS(COALESCE(available_amount, 0) - (COALESCE(total_granted, 0)
                      - COALESCE(used_amount, 0) - COALESCE(reserved_amount, 0))) DESC,
                     id ASC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<QuotaAnomalyRow> listAnomalies(@Param("limit") int limit, @Param("offset") long offset);

    /**
     * 与 {@link #listAnomalies} 完全同口径的总数。
     *
     * <p>这里必须把三个判定条件原样重写一遍，不能简化成只判断「账对不上」：
     * 超发（{@code used + reserved > total}）在个别参数组合下账仍可能对得上，
     * 漏掉它会让 total 小于实际返回的行数，前端翻到最后一页看到空页。
     */
    @Select("""
            SELECT COUNT(*)
            FROM quota_account
            WHERE deleted_at IS NULL
              AND (
                    COALESCE(available_amount, 0) <> (COALESCE(total_granted, 0)
                      - COALESCE(used_amount, 0) - COALESCE(reserved_amount, 0))
                 OR COALESCE(used_amount, 0) + COALESCE(reserved_amount, 0)
                      > COALESCE(total_granted, 0)
                 OR COALESCE(available_amount, 0) < 0
              )
            """)
    long countAnomalies();
}
