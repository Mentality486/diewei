package com.diewei.domain.billing.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

/**
 * 管理员人工调整额度的写入（第 9 批，{@code POST /admin/users/{id}/quota/adjust}）。
 *
 * <p><b>为什么不复用 {@code QuotaAccountMapper#grant}</b>：那个方法只会
 * {@code total_granted + amount}，是给「系统发放」（注册赠送、套餐发放、对账补齐）用的。
 * 人工调整有两种方向——补发（加）与回收（减）——而且要求
 * <b>同步 {@code used_amount}</b>：运营「补 1000 token 给他的本月用量」
 * 与「把他的可用额度从 5000 调到 6000」在账上不是一回事。
 * 契约要求人工调整同时体现为「授予增加」与「已用减少」两侧的动作，
 * {@code grant} 的表达力不够。
 *
 * <p><b>为什么不写进 {@code QuotaAccountMapper}</b>：那个文件是基础层分片在改的
 * （它要加 {@code listPage}/{@code countPage}/{@code listAnomalies}），
 * 并行修改同一文件必然互相覆盖。这是本分片自己的新文件，职责单一。
 *
 * <p><b>{@code version_no} 显式乐观锁</b>（不靠 MyBatis-Plus 的 {@code @Version}）：
 * 该插件只在 {@code updateById} 路径生效，而这里的 WHERE 带着
 * {@code used_amount >= ?} 这类业务条件，必须与版本判断放进同一条语句才有原子性。
 * 冲突表现为 0 行受影响，由 service 重读重试。
 *
 * <p><b>{@code available_amount} 不在这里写</b>：库上的触发器
 * {@code trg_quota_account_guard} 会在每次 UPDATE 后重算它。
 * 应用层再算一遍，两处口径一旦不同就会互相覆盖——触发器中招时也不会有人发现。
 */
@Mapper
public interface AdminQuotaAdjustMapper {

    /**
     * 补发额度：{@code total_granted += amount}（并清掉 EXHAUSTED）。
     *
     * <p>{@code status = CASE WHEN 'EXHAUSTED' THEN 'ACTIVE'}` 是必须的：
     * 额度耗尽的账户 {@code status} 是 {@code EXHAUSTED}，补发后若状态不改，
     * 后端其它判定（{@code QuotaAccount#canReserve}）会继续按「已耗尽」处理，
     * 表现是「运营补了额度但用户还是发不出消息」。
     *
     * @return 受影响行数；0 表示版本已变（并发调整），调用方须重读重试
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
    int grantMore(@Param("id") Long id,
                  @Param("amount") long amount,
                  @Param("expectedVersion") long expectedVersion,
                  @Param("now") Instant now);

    /**
     * 回收额度：{@code used_amount += deducted}（即把可用额度减掉）。
     *
     * <p><b>{@code used_amount + deducted <= total_granted}</b> 是硬闸：
     * {@code quota_account} 上有 {@code ck_quota_nonneg}（{@code used_amount >= 0}）
     * 与触发器对 {@code available_amount} 的重算，回收过量会让
     * {@code available_amount} 变成负数，触发器直接抛
     * {@code ck_quota_nonneg} 违反，请求变成 500 而不是一个可读的错误。
     * 用 WHERE 条件把它变成「0 行受影响」，service 就能给出
     * 「回收幅度超过可用额度」这种明确提示。
     *
     * <p>同时把 {@code reserved_amount} 保持在原值：回收的是<b>尚未预扣</b>的部分，
     * 已经开始的那一轮对话该按原样结算，不能被运营的一次回收打断记账。
     */
    @Update("""
            UPDATE quota_account
               SET used_amount = used_amount + #{deducted},
                   version_no  = version_no + 1,
                   updated_at  = #{now}
             WHERE id = #{id}
               AND version_no = #{expectedVersion}
               AND used_amount + #{deducted} <= total_granted
               AND deleted_at IS NULL
            """)
    int consumeMore(@Param("id") Long id,
                    @Param("deducted") long deducted,
                    @Param("expectedVersion") long expectedVersion,
                    @Param("now") Instant now);
}
