package com.diewei.domain.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.billing.entity.BillingRule;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 计费规则 Mapper。
 *
 * <p>{@code billing_rule} 自 V4 建表以来<b>没有任何 Java 引用</b>，本批（第 9 批）
 * 才把后台的「额度规则」接上它。所以这里的方法命名刻意贴近后台用法
 * （分页、按类型过滤），而不是照其他 Mapper 的领域语义命名。
 *
 * <p><b>为什么「当前生效」的判定要带时间窗</b>：{@code effective_from} /
 * {@code effective_to} 让规则可以预置和退役。只判 {@code status='ACTIVE'} 会在
 * 「已预置但还没到生效日」的规则上给出错误答案——那时候按它算价，用的是未来的价格。
 * 判定条件统一是 {@code effective_from <= now AND (effective_to IS NULL OR effective_to >= now)}。
 *
 * <p><b>为什么按 {@code priority DESC, id DESC} 排序</b>：{@code ix_billing_rule_lookup}
 * 就是按 {@code (rule_type, model_id, priority DESC)} 建的，排序与之对齐才能走索引；
 * 加 {@code id DESC} 只是为了让「同优先级」有确定的顺序，便于复现。
 */
@Mapper
public interface BillingRuleMapper extends BaseMapper<BillingRule> {

    /** 列清单。 */
    String COLUMNS = """
            id, code, name, rule_type, model_id, plan_code, unit, unit_price, currency,
            effective_from, effective_to, priority, status, remark,
            created_at, updated_at, deleted_at
            """;

    /** 按 code 查规则；不存在或已删返回 null。 */
    @Select("SELECT " + COLUMNS + " FROM billing_rule WHERE code = #{code} AND deleted_at IS NULL")
    BillingRule findByCode(@Param("code") String code);

    /**
     * 取某类型、某模型在给定时刻生效的规则（可能有多条，按优先级排序）。
     *
     * <p>{@code modelId} 为 null 时同时匹配「绑定该模型」与「通用（model_id IS NULL）」，
     * 这正是运营需要的语义：先找专属价、找不到退回通用价。调用方取第一条即可。
     */
    @Select("<script>"
            + "SELECT " + COLUMNS + " FROM billing_rule"
            + " WHERE deleted_at IS NULL AND status = 'ACTIVE'"
            + " AND rule_type = #{ruleType}"
            + " AND effective_from &lt;= #{at}"
            + " AND (effective_to IS NULL OR effective_to &gt;= #{at})"
            + "<if test=\"modelId != null\"> AND (model_id = #{modelId} OR model_id IS NULL)</if>"
            + " ORDER BY priority DESC, id DESC"
            + "</script>")
    List<BillingRule> listEffective(@Param("ruleType") String ruleType,
                                    @Param("modelId") Long modelId,
                                    @Param("at") Instant at);

    /**
     * 后台分页列表。
     *
     * <p>三个过滤条件都可为 null，走 {@code <if>} 而不是「调用方拼 SQL」。
     * {@code status} 这里不过滤 {@code ACTIVE}：后台要看得到已停用的规则，
     * 否则停用之后就再也改不回来了。
     */
    @Select("<script>"
            + "SELECT " + COLUMNS + " FROM billing_rule WHERE deleted_at IS NULL"
            + "<if test=\"ruleType != null and ruleType != ''\"> AND rule_type = #{ruleType}</if>"
            + "<if test=\"status != null and status != ''\"> AND status = #{status}</if>"
            + "<if test=\"keyword != null and keyword != ''\">"
            + " AND (code ILIKE '%' || #{keyword} || '%' OR name ILIKE '%' || #{keyword} || '%')</if>"
            + " ORDER BY priority DESC, id DESC"
            + " LIMIT #{limit} OFFSET #{offset}"
            + "</script>")
    List<BillingRule> listPage(@Param("ruleType") String ruleType,
                               @Param("status") String status,
                               @Param("keyword") String keyword,
                               @Param("limit") int limit,
                               @Param("offset") long offset);

    /** 与 {@link #listPage} 同条件的总数。 */
    @Select("<script>"
            + "SELECT COUNT(*) FROM billing_rule WHERE deleted_at IS NULL"
            + "<if test=\"ruleType != null and ruleType != ''\"> AND rule_type = #{ruleType}</if>"
            + "<if test=\"status != null and status != ''\"> AND status = #{status}</if>"
            + "<if test=\"keyword != null and keyword != ''\">"
            + " AND (code ILIKE '%' || #{keyword} || '%' OR name ILIKE '%' || #{keyword} || '%')</if>"
            + "</script>")
    long countPage(@Param("ruleType") String ruleType,
                   @Param("status") String status,
                   @Param("keyword") String keyword);

    /**
     * 改规则的启停状态。
     *
     * <p>不用 {@code updateById}：{@code status} 是本表少数允许原地改的列，
     * 而 {@code updateById} 会把调用方手里的整行写回去，包括可能已过期的
     * {@code unit_price}。改价与启停是两个不同权限级别的动作，必须分开写。
     *
     * @return 影响行数；0 表示规则不存在或已删
     */
    @Update("""
            UPDATE billing_rule
            SET status = #{status}, updated_at = now()
            WHERE code = #{code}
              AND deleted_at IS NULL
            """)
    int updateStatus(@Param("code") String code, @Param("status") String status);
}
