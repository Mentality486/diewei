package com.diewei.domain.memory.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.diewei.domain.system.typehandler.JsonbStringTypeHandler;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 待确认记忆的确认请求（{@code memory_confirmation}，V3:177）。
 *
 * <p>存在的意义是界面上的「因为你说过这句话，我记住了……对吗？」——
 * {@code sourceExcerpt} 让用户看到证据，{@code questionText} 是问句。
 * 未确认期间该记忆的 {@code confirmation_status} 是 {@code PENDING_CONFIRM}，
 * 因此不会进上下文（FR-MEM-04）。
 *
 * <p>{@code candidate} 是 JSONB，用 String 承承载 + {@code JsonbStringTypeHandler}
 * + {@code autoResultMap = true}（缺一样都会在写入时报
 * {@code column "candidate" is of type jsonb but expression is of type character varying}）。
 */
@Getter
@Setter
@TableName(value = "memory_confirmation", autoResultMap = true)
public class MemoryConfirmation {

    /** 等待用户回答。 */
    public static final String STATUS_PENDING = "PENDING";
    /** 用户确认。 */
    public static final String STATUS_CONFIRMED = "CONFIRMED";
    /** 用户拒绝。 */
    public static final String STATUS_REJECTED = "REJECTED";
    /** 用户改后再确认。 */
    public static final String STATUS_EDITED = "EDITED";
    /** 超时未回答。 */
    public static final String STATUS_EXPIRED = "EXPIRED";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private Long agentId;

    private Long memoryId;

    private Long conflictId;

    private String questionText;

    /** JSON 文本，含 memoryType/slot/value/confidence。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String candidate;

    private String status;

    private Instant answeredAt;

    private String answerText;

    private Instant expiresAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;
}
