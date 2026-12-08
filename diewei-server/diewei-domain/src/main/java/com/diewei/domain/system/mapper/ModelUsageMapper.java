package com.diewei.domain.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.system.entity.ModelUsage;
import com.diewei.domain.system.model.ModelFailureRow;
import com.diewei.domain.system.model.UsageAggregateRow;
import com.diewei.domain.system.model.UsageByModelRow;
import com.diewei.domain.system.model.UsageSummaryRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

/**
 * 模型用量访问。
 *
 * <p>表按 {@code created_at} 月分区，<b>任何查询都必须带 created_at 范围</b>，
 * 否则扫全部 14 个分区 + default 分区。分区裁剪靠常量折叠，
 * 所以范围参数必须是绑定变量而不是字符串拼进去的时间常量表达式。
 */
@Mapper
public interface ModelUsageMapper extends BaseMapper<ModelUsage> {

    /** 某用户某时间窗的用量合计（后台报表用）。 */
    @Select("""
            SELECT COUNT(*) AS calls,
                   COALESCE(SUM(prompt_tokens), 0) AS promptTokens,
                   COALESCE(SUM(completion_tokens), 0) AS completionTokens,
                   COALESCE(SUM(amount), 0) AS amount
              FROM model_usage
             WHERE tenant_id = #{tenantId}
               AND created_at >= #{from} AND created_at < #{to}
            """)
    java.util.Map<String, Object> summarize(@Param("tenantId") Long tenantId,
                                            @Param("from") Instant from,
                                            @Param("to") Instant to);

    /** 某条消息产生的用量（同一消息可能有多条：主模型 + 抽取）。 */
    @Select("""
            SELECT * FROM model_usage
             WHERE tenant_id = #{tenantId} AND message_id = #{messageId}
               AND created_at >= #{from}
             ORDER BY id ASC
            """)
    List<ModelUsage> listOfMessage(@Param("tenantId") Long tenantId,
                                   @Param("messageId") Long messageId,
                                   @Param("from") Instant from);

    /**
     * 某用户某时间窗的用量合计（{@code GET /usage/summary}）。
     *
     * <p><b>为什么必须带 {@code user_id}</b>：{@link #summarize} 是后台报表口径（整个租户），
     * 直接拿来给用户看会把同租户其他人的用量算进去。这张表里 {@code user_id} 是可空的
     * （系统任务如知识库向量化没有用户），那些行不该计入「我的用量」，故过滤条件写
     * {@code user_id = #{userId}} 而不是 {@code user_id IS NULL OR user_id = #{userId}}。
     *
     * <p>失败率单独计：{@code success_calls} 与 {@code calls} 分开取，让调用方能算
     * {@code (calls-success)/calls}——SQL 里直接除会遇到除零，且调用方可能想只展示分子。
     *
     * <p><b>别名一律 snake_case</b>：PG 会把不带引号的别名折成小写，而
     * {@code map-underscore-to-camel-case=true} 只认「下划线分词」。写成 {@code AS promptTokens}
     * 会被折成 {@code prompttokens}，再映射不到 {@code promptTokens} 属性，结果是静默的 null。
     */
    @Select("""
            SELECT COUNT(*) AS calls,
                   COUNT(*) FILTER (WHERE u.status = 'SUCCESS') AS success_calls,
                   COALESCE(SUM(u.prompt_tokens), 0) AS prompt_tokens,
                   COALESCE(SUM(u.completion_tokens), 0) AS completion_tokens,
                   COALESCE(SUM(u.total_tokens), 0) AS total_tokens,
                   COALESCE(SUM(
                       COALESCE(u.prompt_tokens, 0) / 1000.0 * COALESCE(d.input_price_per_1k, 0)
                     + COALESCE(u.completion_tokens, 0) / 1000.0 * COALESCE(d.output_price_per_1k, 0)
                   ), 0) AS cost
              FROM model_usage u
              LEFT JOIN model_definition d ON d.id = u.model_id
             WHERE u.tenant_id = #{tenantId} AND u.user_id = #{userId}
               AND u.created_at >= #{from} AND u.created_at < #{to}
            """)
    UsageSummaryRow summarizeOfUser(@Param("tenantId") Long tenantId,
                                    @Param("userId") Long userId,
                                    @Param("from") Instant from,
                                    @Param("to") Instant to);

    /**
     * 某用户某时间窗按模型聚合（{@code GET /usage/by-model}）。
     *
     * <p>join {@code model_definition} 取 {@code code/display_name}：{@code model_usage}
     * 只存 {@code model_id}，而契约要的是模型代码与展示名。用 {@code LEFT JOIN} 而不是
     * {@code JOIN}——模型下线后 {@code model_definition} 行会被软删或改成 DISABLED，
     * 内连接会让历史用量整块消失（用户看到本月用量比上月少，其实是模型下架了）。
     * 取不到时用 {@code COALESCE} 兜一个占位串，前端至少能显示「已下线模型」。
     *
     * <p>按总 token 降序：用户最关心「谁最费」，token 比次数更有说服力。
     * 排序表达式必须重写一遍而不是引用别名 {@code total_tokens}——别名与
     * {@code u.total_tokens} 同名，PG 在 ORDER BY 里会优先解析输出列，
     * 但同一个名字两种含义读起来太容易误判，宁可多写一遍。
     */
    @Select("""
            SELECT COALESCE(d.code, 'unknown') AS model_code,
                   COALESCE(d.display_name, '已下线模型') AS model_name,
                   COUNT(*) AS calls,
                   COALESCE(SUM(u.total_tokens), 0) AS total_tokens,
                   COALESCE(SUM(
                       COALESCE(u.prompt_tokens, 0) / 1000.0 * COALESCE(d.input_price_per_1k, 0)
                     + COALESCE(u.completion_tokens, 0) / 1000.0 * COALESCE(d.output_price_per_1k, 0)
                   ), 0) AS cost
              FROM model_usage u
              LEFT JOIN model_definition d ON d.id = u.model_id
             WHERE u.tenant_id = #{tenantId} AND u.user_id = #{userId}
               AND u.created_at >= #{from} AND u.created_at < #{to}
             GROUP BY d.code, d.display_name
             ORDER BY COALESCE(SUM(u.total_tokens), 0) DESC, COALESCE(d.code, 'unknown')
            """)
    List<UsageByModelRow> byModelOfUser(@Param("tenantId") Long tenantId,
                                        @Param("userId") Long userId,
                                        @Param("from") Instant from,
                                        @Param("to") Instant to);

    // ------------------------------------------------------------------
    // 第 9 批（后台接口）新增。上面已有的方法一律不改。
    // ------------------------------------------------------------------

    /**
     * 成本表达式（后台统一口径）。
     *
     * <p><b>为什么每个聚合都要重写一遍它</b>：PG 不允许在同一个 {@code SELECT} 里
     * 引用输出列别名再参与聚合，而这里的三处成本（总计 / 按维度聚合 / 按天聚合）
     * 又必须完全同口径——一旦某处少了个 {@code COALESCE}，后台就会看到
     * 「总计成本 ≠ 各天成本之和」这种没法解释的偏差。抽成常量至少能保证三处字面一致。
     *
     * <p>除数写 {@code 1000.0} 而不是 {@code 1000}：整数除法会把小额调用抹成 0，
     * 而这条链路本来就是给运营看小额成本的。
     *
     * <p>单价来自 {@code model_definition} 的<b>当前</b>值（第 8 批实测的口径），
     * 不是下单时的快照——{@code model_usage} 没有存单价列。所以这个成本是「按现价估算」。
     */
    String COST_EXPR = "COALESCE(u.prompt_tokens, 0) / 1000.0 * COALESCE(d.input_price_per_1k, 0)"
            + " + COALESCE(u.completion_tokens, 0) / 1000.0 * COALESCE(d.output_price_per_1k, 0)";

    /**
     * 后台用量总计（{@code GET /api/v1/admin/model-usage} 不带 {@code groupBy}）。
     *
     * <p><b>{@code created_at} 范围是硬约束不是优化</b>：这张表按 {@code created_at}
     * 月分区（14 个历史分区 + default），不带范围会扫全部分区。所以本类所有新增
     * 方法都<b>不接受「可空的 from/to」</b>——调用方必须给出时间窗，
     * 由 service 层负责把缺省值补成「本月」。
     *
     * <p>{@code tenantId} 可空：后台是跨租户视图，不传就是全平台。
     * 传了就按租户收窄（多租户并存时运营更常按租户看）。
     *
     * <p>失败数用 {@code COUNT(*) FILTER (WHERE ...)} 而不是再来一条查询：
     * 同一次分区扫描里能拿到两个计数，且两者必然处在同一快照下，
     * 「总计 100 次、失败 30 次」不会出现来自两个不同时刻的错配。
     */
    @Select("<script>"
            + "SELECT COUNT(*) AS request_count, "
            + "COUNT(*) FILTER (WHERE u.status &lt;&gt; 'SUCCESS') AS failure_count, "
            + "COALESCE(SUM(u.prompt_tokens), 0) AS prompt_tokens, "
            + "COALESCE(SUM(u.completion_tokens), 0) AS completion_tokens, "
            + "COALESCE(SUM(u.total_tokens), 0) AS total_tokens, "
            + "COALESCE(SUM(" + COST_EXPR + "), 0) AS estimated_cost, "
            + "COALESCE(MIN(d.currency), 'CNY') AS currency "
            + "FROM model_usage u "
            + "LEFT JOIN model_definition d ON d.id = u.model_id "
            + "WHERE u.created_at &gt;= #{from} AND u.created_at &lt; #{to} "
            + "<if test=\"tenantId != null\">AND u.tenant_id = #{tenantId} </if>"
            + "<if test=\"modelCode != null and modelCode != ''\">AND d.code = #{modelCode} </if>"
            + "</script>")
    UsageAggregateRow aggregate(@Param("tenantId") Long tenantId,
                                @Param("modelCode") String modelCode,
                                @Param("from") Instant from,
                                @Param("to") Instant to);

    /**
     * 按天聚合（{@code groupBy=DAY}）。
     *
     * <p>用 {@code date_trunc('day', u.created_at)} 而不是 {@code to_char(...)}：
     * 前者返回 {@code timestamptz}，按时间真实排序；后者是字符串，跨月比较会错，
     * 而且 {@code ORDER BY} 字符串在「10 月 vs 9 月」这种个位数月份上会排反。
     * 转换交给 MyBatis（{@code LocalDate} 字段直接接 {@code date_trunc} 的日期部分。
     * 这里显式 {@code ::date}，让驱动按日期而不是时间戳映射，避免时区二次解释）。
     *
     * <p><b>时区</b>：{@code created_at} 是 {@code timestamptz}，{@code date_trunc}
     * 依赖会话时区。库与 JVM 都跑 UTC，所以这里得到的是 UTC 日切；
     * 后台报表按 UTC 日、与库里其它时间口径一致，不引入第二套时区规则。
     *
     * <p>{@code key} 由 SQL 直接算成 ISO 日期串，前端拿它当分组标题，不必再格式化。
     */
    @Select("<script>"
            + "SELECT to_char(date_trunc('day', u.created_at)::date, 'YYYY-MM-DD') AS key, "
            + "date_trunc('day', u.created_at)::date AS day, "
            + "COUNT(*) AS request_count, "
            + "COUNT(*) FILTER (WHERE u.status &lt;&gt; 'SUCCESS') AS failure_count, "
            + "COALESCE(SUM(u.prompt_tokens), 0) AS prompt_tokens, "
            + "COALESCE(SUM(u.completion_tokens), 0) AS completion_tokens, "
            + "COALESCE(SUM(u.total_tokens), 0) AS total_tokens, "
            + "COALESCE(SUM(" + COST_EXPR + "), 0) AS estimated_cost, "
            + "COALESCE(MIN(d.currency), 'CNY') AS currency "
            + "FROM model_usage u "
            + "LEFT JOIN model_definition d ON d.id = u.model_id "
            + "WHERE u.created_at &gt;= #{from} AND u.created_at &lt; #{to} "
            + "<if test=\"tenantId != null\">AND u.tenant_id = #{tenantId} </if>"
            + "<if test=\"modelCode != null and modelCode != ''\">AND d.code = #{modelCode} </if>"
            + "GROUP BY date_trunc('day', u.created_at) "
            + "ORDER BY date_trunc('day', u.created_at) ASC "
            + "</script>")
    List<UsageAggregateRow> aggregateByDay(@Param("tenantId") Long tenantId,
                                           @Param("modelCode") String modelCode,
                                           @Param("from") Instant from,
                                           @Param("to") Instant to);

    /**
     * 按模型聚合（{@code groupBy=MODEL}）。
     *
     * <p>按 {@code model_id} 分组、取 {@code d.code} 作为键：直接按 {@code d.code}
     * 分组会让 {@code model_id} 不同但 {@code code} 相同的行（不同供应商的同名模型）
     * 被合并，而它们的单价可能不一样——合并后的成本是把两个单价混在一起的
     * 无意义数字。分组粒度对齐到 {@code model_id}，展示上再用 code 区分。
     *
     * <p>{@code LEFT JOIN} + {@code COALESCE}：模型被软删后历史用量仍然要出现在
     * 报表里（否则「本月总成本」会莫名其妙小于实际），取不到目录信息时兜 'unknown'。
     *
     * <p>排序按 {@code request_count} 降序：后台关心的是「哪个模型被用最多」，
     * 次数比 token 更直观（一次 ASR 调用可能 token 为 0 但次数很多）。
     */
    @Select("<script>"
            + "SELECT COALESCE(d.code, 'unknown') AS key, "
            + "COALESCE(d.code, 'unknown') AS model_code, "
            + "COALESCE(d.display_name, '已下线模型') AS model_name, "
            + "COUNT(*) AS request_count, "
            + "COUNT(*) FILTER (WHERE u.status &lt;&gt; 'SUCCESS') AS failure_count, "
            + "COALESCE(SUM(u.prompt_tokens), 0) AS prompt_tokens, "
            + "COALESCE(SUM(u.completion_tokens), 0) AS completion_tokens, "
            + "COALESCE(SUM(u.total_tokens), 0) AS total_tokens, "
            + "COALESCE(SUM(" + COST_EXPR + "), 0) AS estimated_cost, "
            + "COALESCE(MIN(d.currency), 'CNY') AS currency "
            + "FROM model_usage u "
            + "LEFT JOIN model_definition d ON d.id = u.model_id "
            + "WHERE u.created_at &gt;= #{from} AND u.created_at &lt; #{to} "
            + "<if test=\"tenantId != null\">AND u.tenant_id = #{tenantId} </if>"
            + "<if test=\"modelCode != null and modelCode != ''\">AND d.code = #{modelCode} </if>"
            + "GROUP BY u.model_id, d.code, d.display_name "
            + "ORDER BY COUNT(*) DESC, COALESCE(d.code, 'unknown') ASC "
            + "</script>")
    List<UsageAggregateRow> aggregateByModel(@Param("tenantId") Long tenantId,
                                             @Param("modelCode") String modelCode,
                                             @Param("from") Instant from,
                                             @Param("to") Instant to);

    /**
     * 按用户聚合（{@code groupBy=USER}）。
     *
     * <p><b>过滤 {@code user_id IS NOT NULL}</b>：系统任务（知识库向量化、记忆抽取）
     * 产生的用量没有归属用户。把它们的 {@code null} 当一个分组返出去，
     * 前端拼出来的 key 是字符串 "null"，运营看到一行「null 用户消耗了 30 万 token」
     * 只会以为数据坏了。这类用量该算进平台开销，不属于「按用户看」的口径。
     *
     * <p>总数按 {@code total_tokens} 降序：这里看的是「谁最费」，
     * 与按模型聚合的排序依据刻意不同（那边看频次，这边看体量）。
     */
    @Select("<script>"
            + "SELECT CAST(u.user_id AS varchar) AS key, "
            + "u.user_id AS user_id, "
            + "COUNT(*) AS request_count, "
            + "COUNT(*) FILTER (WHERE u.status &lt;&gt; 'SUCCESS') AS failure_count, "
            + "COALESCE(SUM(u.prompt_tokens), 0) AS prompt_tokens, "
            + "COALESCE(SUM(u.completion_tokens), 0) AS completion_tokens, "
            + "COALESCE(SUM(u.total_tokens), 0) AS total_tokens, "
            + "COALESCE(SUM(" + COST_EXPR + "), 0) AS estimated_cost, "
            + "COALESCE(MIN(d.currency), 'CNY') AS currency "
            + "FROM model_usage u "
            + "LEFT JOIN model_definition d ON d.id = u.model_id "
            + "WHERE u.created_at &gt;= #{from} AND u.created_at &lt; #{to} "
            + "  AND u.user_id IS NOT NULL "
            + "<if test=\"tenantId != null\">AND u.tenant_id = #{tenantId} </if>"
            + "<if test=\"modelCode != null and modelCode != ''\">AND d.code = #{modelCode} </if>"
            + "GROUP BY u.user_id "
            + "ORDER BY COALESCE(SUM(u.total_tokens), 0) DESC, u.user_id ASC "
            + "</script>")
    List<UsageAggregateRow> aggregateByUser(@Param("tenantId") Long tenantId,
                                            @Param("modelCode") String modelCode,
                                            @Param("from") Instant from,
                                            @Param("to") Instant to);

    /**
     * 失败调用列表（{@code GET /api/v1/admin/model-failures}）。
     *
     * <p>只取 {@code status <> 'SUCCESS'}：包括 {@code FAILED}（上游报错）与
     * {@code CANCELLED}（用户取消 / 超时）。取消也值得看——大量取消通常意味着
     * 上游变慢而不是用户挑剔，两种失败混在一起才看得出规律。
     *
     * <p>{@code errorCode} 可空：查特定错误码（比如「1604 上游超时」集中爆发）
     * 与「看全部失败」都是真实需求。
     *
     * <p>按 {@code created_at} 倒序：最新的失败最有诊断价值。
     *
     * <p>{@code created_at} 范围同样是硬约束（分区表），调用方必须给。
     */
    @Select("<script>"
            + "SELECT u.id AS id, "
            + "COALESCE(d.code, 'unknown') AS model_code, "
            + "u.user_id AS user_id, "
            + "u.error_code AS error_code, "
            + "u.latency_ms AS latency_ms, "
            + "u.request_id AS request_id, "
            + "u.created_at AS created_at "
            + "FROM model_usage u "
            + "LEFT JOIN model_definition d ON d.id = u.model_id "
            + "WHERE u.created_at &gt;= #{from} AND u.created_at &lt; #{to} "
            + "  AND u.status &lt;&gt; 'SUCCESS' "
            + "<if test=\"tenantId != null\">AND u.tenant_id = #{tenantId} </if>"
            + "<if test=\"modelCode != null and modelCode != ''\">AND d.code = #{modelCode} </if>"
            + "<if test=\"errorCode != null and errorCode != ''\">AND u.error_code = #{errorCode} </if>"
            + "ORDER BY u.created_at DESC, u.id DESC "
            + "LIMIT #{limit} OFFSET #{offset} "
            + "</script>")
    List<ModelFailureRow> listFailures(@Param("tenantId") Long tenantId,
                                       @Param("modelCode") String modelCode,
                                       @Param("errorCode") String errorCode,
                                       @Param("from") Instant from,
                                       @Param("to") Instant to,
                                       @Param("limit") int limit,
                                       @Param("offset") long offset);

    /** 与 {@link #listFailures} 同条件的总数。 */
    @Select("<script>"
            + "SELECT COUNT(*) "
            + "FROM model_usage u "
            + "LEFT JOIN model_definition d ON d.id = u.model_id "
            + "WHERE u.created_at &gt;= #{from} AND u.created_at &lt; #{to} "
            + "  AND u.status &lt;&gt; 'SUCCESS' "
            + "<if test=\"tenantId != null\">AND u.tenant_id = #{tenantId} </if>"
            + "<if test=\"modelCode != null and modelCode != ''\">AND d.code = #{modelCode} </if>"
            + "<if test=\"errorCode != null and errorCode != ''\">AND u.error_code = #{errorCode} </if>"
            + "</script>")
    long countFailures(@Param("tenantId") Long tenantId,
                       @Param("modelCode") String modelCode,
                       @Param("errorCode") String errorCode,
                       @Param("from") Instant from,
                       @Param("to") Instant to);
}
