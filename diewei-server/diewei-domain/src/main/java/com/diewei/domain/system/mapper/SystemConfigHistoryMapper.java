package com.diewei.domain.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.system.entity.SystemConfigHistory;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

/**
 * 配置变更历史 Mapper。
 *
 * <p><b>只有 insert 与 select</b>：库上 {@code trg_system_config_history_append_only}
 * 对 {@code UPDATE} / {@code DELETE} 直接抛异常。所以这个接口<b>刻意没有</b>
 * {@code update} / {@code delete} 方法，也不该用 {@code BaseMapper} 的
 * {@code updateById} / {@code deleteById}——它们在这里必然失败，而且是运行时才失败。
 *
 * <p><b>为什么 insert 手写而不是直接用 {@code BaseMapper.insert}</b>：
 * 本表的 {@code created_at} 有库默认值，但 {@code @TableId} 之外没有
 * {@code insertStrategy=NEVER} 的实体声明；手写一条明确的 INSERT 可以保证
 * 「不改库默认时间」，也顺便固定列顺序（历史表是按时间倒序被阅读的）。
 */
@Mapper
public interface SystemConfigHistoryMapper extends BaseMapper<SystemConfigHistory> {

    /** 列清单。 */
    String COLUMNS = """
            id, config_key, old_value, new_value, changed_by, change_reason, request_id, created_at
            """;

    /** 追加一条历史。返回影响行数（正常恒为 1）。 */
    @Insert("""
            INSERT INTO system_config_history
                (config_key, old_value, new_value, changed_by, change_reason, request_id)
            VALUES (#{configKey}, #{oldValue}, #{newValue}, #{changedBy}, #{changeReason}, #{requestId})
            """)
    int append(@Param("configKey") String configKey,
               @Param("oldValue") String oldValue,
               @Param("newValue") String newValue,
               @Param("changedBy") Long changedBy,
               @Param("changeReason") String changeReason,
               @Param("requestId") String requestId);

    /**
     * 按配置键分页查历史（新的在前）。
     *
     * <p>{@code configKey} 为 null 表示查全局（后台「全部变更」页）。
     * 用 {@code LIMIT/OFFSET} 而不是游标：历史行只在人工改配置时产生，
     * 量级远小于审计日志，且界面需要「跳到第 N 页」。
     */
    @Select("<script>"
            + "SELECT " + COLUMNS + " FROM system_config_history WHERE 1 = 1"
            + "<if test=\"configKey != null and configKey != ''\"> AND config_key = #{configKey}</if>"
            + "<if test=\"from != null\"> AND created_at &gt;= #{from}</if>"
            + "<if test=\"to != null\"> AND created_at &lt;= #{to}</if>"
            + " ORDER BY created_at DESC, id DESC"
            + " LIMIT #{limit} OFFSET #{offset}"
            + "</script>")
    List<SystemConfigHistory> listPage(@Param("configKey") String configKey,
                                       @Param("from") Instant from,
                                       @Param("to") Instant to,
                                       @Param("limit") int limit,
                                       @Param("offset") long offset);

    /** 与 {@link #listPage} 同条件的总数。 */
    @Select("<script>"
            + "SELECT COUNT(*) FROM system_config_history WHERE 1 = 1"
            + "<if test=\"configKey != null and configKey != ''\"> AND config_key = #{configKey}</if>"
            + "<if test=\"from != null\"> AND created_at &gt;= #{from}</if>"
            + "<if test=\"to != null\"> AND created_at &lt;= #{to}</if>"
            + "</script>")
    long countPage(@Param("configKey") String configKey,
                   @Param("from") Instant from,
                   @Param("to") Instant to);
}
