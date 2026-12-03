package com.diewei.domain.user.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 用户设置（{@code user_setting}，V1__extensions_and_identity.sql:159）。
 */
@Getter
@Setter
@TableName("user_setting")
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
     * <p>这里用 {@code String} 承载而非 Map：MyBatis 对 JSONB 的读写需要类型处理器，
     * 而 V1 阶段 {@code extra} 没有任何业务读路径（V1__extensions_and_identity.sql 注释亦未定义键）。
     * 用 String 保证读写不炸，且不会有人误以为它已在用。真正需要时再加 TypeHandler。
     */
    private String extra;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
