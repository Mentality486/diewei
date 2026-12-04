package com.diewei.domain.system.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.diewei.domain.system.typehandler.InetStringTypeHandler;
import com.diewei.domain.system.typehandler.JsonbStringTypeHandler;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 审计日志（{@code audit_log}，V5__system_and_triggers.sql:253）。
 *
 * <p><b>主键是 {@code (id, created_at)} 复合键</b>（按 created_at 月分区），
 * 所以这里只用 {@code @TableId} 标注 {@code id}，并且<b>只做插入</b>——
 * 表上挂了 {@code trg_audit_log_append_only} 触发器，UPDATE/DELETE 会被数据库拒绝。
 *
 * <p>{@code detail} 是 JSONB。用 String 承载：写入方是各用例自己拼的 JSON，
 * 没有任何读路径需要把它反序列化成对象树（后台详情页原样展示）。
 *
 * <p><b>{@code autoResultMap = true} 不可省</b>：只有开了它，MyBatis-Plus 才会把
 * {@code @TableField(typeHandler = ...)} 注册进结果映射；关着的话写入侧仍按
 * {@code varchar} 绑参数，PG 报
 * {@code column "detail" is of type jsonb but expression is of type character varying}。
 * 这是阶段 6 首次真跑冒烟抓到的缺陷（{@code AuthTx.logAudit} 全部失败）。
 */
@Getter
@Setter
@TableName(value = "audit_log", autoResultMap = true)
public class AuditLog {

    public static final String ACTOR_USER = "USER";

    public static final String ACTOR_ADMIN = "ADMIN";

    public static final String ACTOR_SYSTEM = "SYSTEM";

    public static final String RESULT_SUCCESS = "SUCCESS";

    public static final String RESULT_FAILURE = "FAILURE";

    public static final String RESULT_DENIED = "DENIED";

    @TableId
    private Long id;

    private Long tenantId;

    private String actorType;

    private Long actorId;

    private String actorName;

    private String action;

    private String resourceType;

    private Long resourceId;

    private String result;

    private String reason;

    /**
     * JSON 文本；为空时写 "{}"。
     *
     * <p>列类型是 {@code jsonb}，必须经 {@link JsonbStringTypeHandler} 以
     * {@code Types.OTHER} 绑定，否则 PG 按 varchar 处理直接拒绝。
     */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String detail;

    /**
     * 客户端 IP。
     *
     * <p><b>不能靠 PG 隐式转换</b>：列类型是 {@code inet}，JDBC 把 Java String 默认按
     * {@code VARCHAR} 绑定，PG 直接报
     * {@code column "ip_address" is of type inet but expression is of type character varying}。
     * 这条错误在阶段 6 第 2 批实测到过，修法是给它挂 {@link InetStringTypeHandler}
     * （与 {@code jsonb} 用 {@link JsonbStringTypeHandler} 是同一类问题的两个受害者）。
     */
    @TableField(typeHandler = InetStringTypeHandler.class)
    private String ipAddress;

    private String userAgent;

    private String requestId;

    private Instant createdAt;
}
