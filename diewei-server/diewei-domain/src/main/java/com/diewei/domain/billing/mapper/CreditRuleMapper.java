package com.diewei.domain.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.billing.entity.CreditRule;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 积分规则 Mapper（配置表，只读）。
 *
 * <p>只在 {@code diewei-domain} 里出现（ARCHITECTURE AR-04）。
 */
@Mapper
public interface CreditRuleMapper extends BaseMapper<CreditRule> {

    /**
     * 按事件码查规则。
     *
     * <p>加 {@code deleted_at IS NULL}：手写 SQL 不受 {@code @TableLogic} 管辖。
     * 同一事件理论上只有一条启用规则，用 {@code LIMIT 1} 兜住数据被人工加脏的情况。
     */
    @Select("""
            SELECT * FROM credit_rule
             WHERE trigger_event = #{triggerEvent}
               AND status = 'ACTIVE'
               AND deleted_at IS NULL
             ORDER BY id
             LIMIT 1
            """)
    CreditRule findActiveByEvent(@Param("triggerEvent") String triggerEvent);

    /** 按唯一编码查（种子码如 {@code cr:signup}）。 */
    @Select("""
            SELECT * FROM credit_rule
             WHERE code = #{code}
               AND deleted_at IS NULL
             LIMIT 1
            """)
    CreditRule findByCode(@Param("code") String code);
}
