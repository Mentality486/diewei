package com.diewei.domain.user.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.diewei.domain.system.typehandler.JsonbStringTypeHandler;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 用户设置（{@code user_setting}，V1__extensions_and_identity.sql:159）。
 *
 * <p>{@code autoResultMap = true} 是为 {@link #extra} 的 JSONB 类型处理器注册结果映射，
 * 缺了它 MyBatis-Plus 会忽略 {@code @TableField(typeHandler = ...)}。
 */
@Getter
@Setter
@TableName(value = "user_setting", autoResultMap = true)
public class UserSetting {

    @TableId
    private Long id;

    private Long tenantId;

    private Long userId;

    private String themeMode;

    private BigDecimal fontScale;

    private Boolean notificationEnabled;

    private Boolean streamEnabled;

    private Boolean autoPlayTts;

    private Boolean memoryAutoSave;

    private BigDecimal memoryConfirmThreshold;

    private Integer contextMessageLimit;

    private Long defaultModelId;

    private String language;

    /**
     * {@code extra} 是 JSONB。
     *
     * <p>这里用 {@code String} 承载而非 Map：V1 阶段 {@code extra} 没有任何业务读路径
     * （V1__extensions_and_identity.sql 注释亦未定义键），用 String 保证读写不炸。
     *
     * <p><b>必须挂 {@link JsonbStringTypeHandler}</b>：本实体走的是
     * {@code updateById} 全字段更新，读出来是 {@code "{}"}、写回去按 varchar 绑定，
     * PG 报 {@code column "extra" is of type jsonb but expression is of type character varying}，
     * 表现是「改主题失败、报 500」——阶段 6 冒烟第 19 步就是这个错。
     */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String extra;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
