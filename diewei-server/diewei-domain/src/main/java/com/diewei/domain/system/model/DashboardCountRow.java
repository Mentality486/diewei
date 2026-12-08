package com.diewei.domain.system.model;

import lombok.Getter;
import lombok.Setter;

/**
 * 后台数据总览的聚合行（{@code GET /api/v1/admin/dashboard/overview}，第 9 批）。
 *
 * <p><b>为什么把八个计数塞进一行、而不是八个独立查询</b>：这个接口是后台首屏，
 * 每次进页面都会打一次。八次独立的 {@code count(*)} 意味着八次数据库往返、
 * 八次连接池借还；而这些数之间没有任何先后依赖，完全可以在一条 SQL 里算完。
 * 一次往返也让八个数字落在同一个 MVCC 快照上——分开查会出现
 * 「用户数比 5 秒前多 1，而消息数还是旧值」这种后台对不上账的观感。
 *
 * <p><b>为什么用一条带标量子查询的 SELECT 而不是八次 JOIN 再聚合</b>：
 * 这些表彼此无关（用户、Agent、消息、用量、任务、注销申请），JOIN 会退化成
 * 笛卡尔积，然后要靠 {@code count(DISTINCT)} 去重——那是 O(n²) 的写法。
 * 标量子查询各自走各自的索引/分区裁减，互不影响，是这类「多源单值」统计的标准形态。
 *
 * <p><b>错误率为什么按「消息」而不是按「上游调用」算</b>：这块看板的主语是
 * 用户看到的东西——「今天有三成消息是失败的」才是运营要的动作信号。
 * 上游调用数会把一次失败重试记成两次，也会把后台的 embedding 调用算进来，
 * 那个比例的分子分母都不在用户视角上。所以错误率 = {@code message_failed_today}
 * ÷ {@code message_total_today}，两个字段就在同一行里，不用为了它再查一次。
 *
 * <p>别名一律 snake_case：全局开着 {@code map-underscore-to-camel-case}，
 * PG 会把不加引号的别名折成小写，两下正好对上（写 camelCase 别名会被折成
 * {@code usertotal}，映射不上，静默得到 null）。
 */
@Getter
@Setter
public class DashboardCountRow {

    /** 平台端用户总数（{@code user_type='END_USER'}，不含管理员、不含已注销）。 */
    private Long userTotal;

    /** 今日活跃用户数：以 {@code app_user.last_login_at} 落在今日窗口内为准。 */
    private Long userActiveToday;

    /** 平台 Agent 总数（只要 {@code ACTIVE}：归档与已删的不算「在用」）。 */
    private Long agentTotal;

    /** 今日消息总数（跨全部租户，含失败消息——失败也是一次请求）。 */
    private Long messageTotalToday;

    /** 今日失败消息数（{@code status='FAILED'}）。 */
    private Long messageFailedToday;

    /** 今日消耗 token 总数（{@code model_usage.total_tokens} 求和）。 */
    private Long tokenUsedToday;

    /** 需要人看的失败任务数（{@code FAILED} 与 {@code DEAD_LETTER} 都算，两者都卡住了业务）。 */
    private Long jobFailedCount;

    /** 冷静期中、还可能被撤销的注销申请数（{@code PENDING} 与 {@code SCHEDULED}）。 */
    private Long pendingDeletionCount;
}
