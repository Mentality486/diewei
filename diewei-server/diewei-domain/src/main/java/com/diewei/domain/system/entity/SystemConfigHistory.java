package com.diewei.domain.system.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 系统配置变更历史（{@code system_config_history}，V5__system_and_triggers.sql:46）。
 *
 * <p><b>本表只追加，不可改不可删</b>：库上挂了 {@code trg_system_config_history_append_only}
 * 触发器，任何 {@code UPDATE} / {@code DELETE} 都会被它抛异常拒绝。因此这里
 * <b>刻意不写 {@code @TableLogic deletedAt}</b>，也不写 {@code updatedAt}——
 * 表上根本没有这两列（写上去会让 MyBatis-Plus 的 {@code updateById} 生成
 * 指向不存在列的 SQL，运行时才炸）。
 *
 * <p>{@code old_value} 允许为 NULL：首次创建某个配置项时没有「旧值」，
 * 用 NULL 表达「此前不存在」比用空串更准确（空串是合法的配置值）。
 *
 * <p>{@code request_id} 贯穿审计：同一个请求改了多项配置时，靠它把散落的
 * 历史行重新串成一次操作。
 */
@Getter
@Setter
@TableName("system_config_history")
public class SystemConfigHistory {

    @TableId
    private Long id;

    private String configKey;

    /** 变更前的值；首次创建为 null。 */
    private String oldValue;

    /** 变更后的值。 */
    private String newValue;

    /** 操作人（管理员 id）。 */
    private Long changedBy;

    /** 变更原因，后台强制填写。 */
    private String changeReason;

    private String requestId;

    /** 只有创建时间，没有 updated_at。 */
    private Instant createdAt;
}
