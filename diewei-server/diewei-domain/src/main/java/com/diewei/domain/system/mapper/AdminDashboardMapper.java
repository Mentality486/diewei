package com.diewei.domain.system.mapper;

import com.diewei.domain.system.model.DashboardCountRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;

/**
 * 后台数据总览与系统探活专用的只读查询（第 9 批）。
 *
 * <p><b>为什么不复用各域自己的 Mapper</b>：这个接口要的八个计数分散在六张表上
 * （{@code app_user} / {@code agent} / {@code message} / {@code model_usage} /
 * {@code async_job} / {@code data_deletion_request}），而那些 Mapper 的方法全都是
 * 「带租户、带用户、带游标」的用户侧口径，没有一个能跨租户算总量。往它们里面加
 * 「后台专用」方法会把用户侧接口和后台统计揉进同一个文件，而且那几个文件是
 * 基础层分片在并行改的——同一文件两边改必然互相覆盖，最后谁的字都留不下来。
 *
 * <p><b>为什么不给每张表各写一个方法、在 Java 里拼</b>：八次往返换八个数字，
 * 而且八个数字落在八个不同的 MVCC 快照上，后台会出现「用户数已经变了、消息数还是旧的」
 * 这种对不上账的观感。一条 SQL 里的八个标量子查询共用一个快照，控制台看到的就是
 * 同一个瞬间的真相。
 */
@Mapper
public interface AdminDashboardMapper {

    /**
     * 一次取回总览要的八个计数（其中 {@code message_failed_today} 与
     * {@code message_total_today} 是「分子/分母」关系，用于算今日错误率）。
     *
     * <p><b>八个标量子查询而不是 JOIN</b>：这六张表彼此没有外键关系可依托，
     * JOIN 会退化成笛卡尔积，之后必须靠 {@code count(DISTINCT)} 去重，
     * 数据量一大就是 O(n²)。标量子查询各自走各自的索引，也各自能吃到分区裁减
     * （{@code message} 按 {@code tenant_id} 哈希分区、{@code model_usage} 按
     * {@code created_at} 范围分区，两者都是先裁分区再计数）。
     *
     * <p><b>时间窗用参数传、不在 SQL 里写 {@code now()}</b>：调用方用
     * {@code Clock} 算出「今日」的起止再传进来，一是全仓统一 UTC、二是
     * 测试与回放时能钉住窗口。在 SQL 里写 {@code now()} 会把时区决定权交给数据库
     * 会话设置，那是个在容器里经常是 UTC、在开发者机器上经常是本地时区的坑。
     *
     * <p><b>{@code deleted_at IS NULL} 每张表都写全</b>：这几个表的软删列都有，
     * 但手写 SQL 不走 {@code @TableLogic}（那只对 MyBatis-Plus 生成的语句生效），
     * 漏写就会把已删的账号、已删的消息算进总量。
     *
     * <p>别名一律 snake_case：全局开着 {@code map-underscore-to-camel-case}，
     * PG 会把不加引号的别名折成小写，写 camelCase 别名会被折成 {@code usertotal}
     * 而映射不上，静默得到 null。
     *
     * @param todayStart   今日起点（含）
     * @param tomorrowStart 明日起点（不含）
     */
    @Select("""
            SELECT
              (SELECT count(*) FROM app_user
                WHERE user_type = 'END_USER' AND deleted_at IS NULL) AS user_total,

              (SELECT count(*) FROM app_user
                WHERE user_type = 'END_USER' AND deleted_at IS NULL
                  AND last_login_at >= #{todayStart} AND last_login_at < #{tomorrowStart}) AS user_active_today,

              (SELECT count(*) FROM agent
                WHERE status = 'ACTIVE' AND deleted_at IS NULL) AS agent_total,

              (SELECT count(*) FROM message
                WHERE deleted_at IS NULL
                  AND created_at >= #{todayStart} AND created_at < #{tomorrowStart}) AS message_total_today,

              (SELECT count(*) FROM message
                WHERE deleted_at IS NULL AND status = 'FAILED'
                  AND created_at >= #{todayStart} AND created_at < #{tomorrowStart}) AS message_failed_today,

              (SELECT COALESCE(SUM(total_tokens), 0) FROM model_usage
                WHERE deleted_at IS NULL
                  AND created_at >= #{todayStart} AND created_at < #{tomorrowStart}) AS token_used_today,

              (SELECT count(*) FROM async_job
                WHERE deleted_at IS NULL AND status IN ('FAILED', 'DEAD_LETTER')) AS job_failed_count,

              (SELECT count(*) FROM data_deletion_request
                WHERE deleted_at IS NULL AND status IN ('PENDING', 'SCHEDULED')) AS pending_deletion_count
            """)
    DashboardCountRow countOverview(@Param("todayStart") Instant todayStart,
                                    @Param("tomorrowStart") Instant tomorrowStart);

    /**
     * 数据库探活：一条最轻的往返。
     *
     * <p>刻意不用 {@code count(*)} 或任何触表的查询：{@code health} 端点要回答的是
     * 「数据库这条连接还能不能通」，不是「库里有几行」。触表的查询在锁冲突或
     * 大表统计时可能慢到超时，从而把一次「数据库其实是好的」误报成 DOWN。
     *
     * <p>连接池拿不到连接会在这里抛异常——那是真实的 DOWN，由调用方捕获后
     * 记成组件失败，不能吞掉当 UP。
     */
    @Select("SELECT 1")
    int ping();
}
