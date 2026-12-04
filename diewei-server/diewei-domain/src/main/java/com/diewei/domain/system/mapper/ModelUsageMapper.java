package com.diewei.domain.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.system.entity.ModelUsage;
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
}
