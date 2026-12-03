package com.diewei.domain.user.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 用户资料（{@code user_profile}，V1__extensions_and_identity.sql:133）。
 *
 * <p>只映射接口实际用到的列。{@code created_at/updated_at} 由数据库 DEFAULT 与触发器维护，
 * 这里仍保留字段声明是因为 MyBatis-Plus 的 {@code updateById} 会把非 null 的 {@code updatedAt}
 * 写回去，与触发器双写同一列不会冲突（同值）。
 *
 * <p><b>不使用 {@code @Data}</b>：AGENTS.md §6 允许 Lombok 的 {@code @Getter/@Setter}，
 * 禁止 {@code @Data}（它会生成 {@code equals/hashCode}，对含可变字段的实体是陷阱）。
 */
@Getter
@Setter
@TableName("user_profile")
public class UserProfile {

    @TableId
    private Long id;

    private Long tenantId;

    private Long userId;

    private String nickname;

    /** 希望被如何称呼；Context Builder 优先于 nickname（MEMORY_DESIGN §4）。 */
    private String preferredName;

    /** 跨域引用 media_asset(id)，不建外键。 */
    private Long avatarMediaId;

    private String bio;

    private String occupation;

    private String timezone;

    private String locale;

    @TableField(insertStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER,
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER,
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
