package com.diewei.domain.system.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 系统配置项（{@code system_config}，V5__system_and_triggers.sql:19）。
 *
 * <p><b>{@code config_value} 一律以字符串存储，{@code value_type} 只声明如何解析</b>：
 * 表上只有一个 TEXT 列，没有按类型分列的 int/bool/json。这样做的好处是「新增一个
 * 配置项」不需要改 DDL；代价是类型错误只能在读取时暴露，所以写入前必须按
 * {@code value_type} 校验（NUMBER 必须能解析成数字、BOOLEAN 只能是 true/false、
 * JSON 必须能被解析），校验失败返 2009 而不是写进去再说。
 *
 * <p><b>{@code is_secret} 与 {@code editable} 是两件事</b>：
 * {@code is_secret=true} 表示「读出去要遮成 ***」（如第三方密钥），
 * {@code editable=false} 表示「后台界面不给改」（如启动时才能定的版本号）。
 * 两者互不蕴含。
 *
 * <p>注意列名是 {@code group_name} 而不是 {@code group}——{@code group} 是 SQL 保留字，
 * V5 建表时已避开，这里必须跟着写 {@code group_name}。
 */
@Getter
@Setter
@TableName("system_config")
public class SystemConfig {

    /** 字符串型。 */
    public static final String TYPE_STRING = "STRING";

    /** 数字型。 */
    public static final String TYPE_NUMBER = "NUMBER";

    /** 布尔型。 */
    public static final String TYPE_BOOLEAN = "BOOLEAN";

    /** JSON 型。 */
    public static final String TYPE_JSON = "JSON";

    /** 读取敏感配置时返回的占位串。 */
    public static final String SECRET_MASK = "***";

    @TableId
    private Long id;

    /** 全局唯一的配置键，形如 {@code security.password_min_length}。 */
    private String configKey;

    /** 配置值（字符串形态）。 */
    private String configValue;

    /** STRING / NUMBER / BOOLEAN / JSON。 */
    private String valueType;

    /** 分组名，后台按它折叠。列名是 {@code group_name}（{@code group} 是保留字）。 */
    private String groupName;

    private String description;

    /** TRUE 时读取接口返回 {@code ***}，原文永不出后台接口。 */
    private Boolean isSecret;

    /** FALSE 时后台不允许修改（如启动参数决定的项）。 */
    private Boolean editable;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /**
     * 读出时是否需要遮成 {@code ***}。
     *
     * <p>刻意<b>不</b>写成 {@code isSecret()}：字段名是 {@code isSecret}，Lombok 会生成
     * {@code getIsSecret()}，再手写一个 {@code isSecret()} 会让 MyBatis 的反射看到
     * 两个不同形态的 getter（{@code get*} 与 {@code is*}），历史上这个仓库踩过一次
     * {@code Illegal overloaded getter method} 导致整张实体映射静默失效。
     */
    public boolean requiresMask() {
        return Boolean.TRUE.equals(isSecret);
    }

    /** 后台是否允许修改这一项。 */
    public boolean allowsEdit() {
        return Boolean.TRUE.equals(editable);
    }
}
