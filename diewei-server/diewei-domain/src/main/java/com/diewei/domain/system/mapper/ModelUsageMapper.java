package com.diewei.domain.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.system.entity.ModelUsage;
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
}
