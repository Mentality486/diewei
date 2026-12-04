package com.diewei.domain.memory.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 结构化长期记忆（{@code agent_memory}，V3__memory_and_knowledge.sql:27）。
 *
 * <p><b>{@code embedding} 列刻意不在实体里</b>：类型是 {@code halfvec(1536)}，JDBC 没有
 * 对应的 Java 类型，MyBatis 无法映射。所有涉及向量的读写都走
 * {@link com.diewei.domain.memory.mapper.AgentMemoryMapper} 里的显式 SQL，
 * 用 {@code CAST(#{embedding} AS halfvec)} 传文本形态。这样「实体只承载可读字段」
 * 与「向量只在检索路径上出现」两件事同时成立。
 *
 * <p><b>状态字段是三件事，不要混用</b>：
 * <ul>
 *   <li>{@code factStatus} —— 这条事实在世界上还成不成立（ACTIVE/SUPERSEDED/EXPIRED/DELETED）；</li>
 *   <li>{@code confirmationStatus} —— 用户有没有认可它（AUTO_SAVED/PENDING_CONFIRM/CONFIRMED/REJECTED）；</li>
 *   <li>{@code isLocked} —— 用户是否禁止自动改写（锁定后自动更新转待确认建议，C14）。</li>
 * </ul>
 * 「未确认的记忆不进入上下文」（FR-MEM-04）是 {@code confirmationStatus} 的事，
 * 与 {@code factStatus} 无关；把两者合成一个字段会让「已确认但已被新值取代」无法表达。
 */
@Getter
@Setter
@TableName("agent_memory")
public class AgentMemory {

    /** 事实状态：当前有效。 */
    public static final String FACT_ACTIVE = "ACTIVE";
    /** 事实状态：被新值取代（保留以便追溯）。 */
    public static final String FACT_SUPERSEDED = "SUPERSEDED";
    /** 事实状态：已过期。 */
    public static final String FACT_EXPIRED = "EXPIRED";
    /** 事实状态：已删除。 */
    public static final String FACT_DELETED = "DELETED";

    /** 确认状态：系统自动保存（置信度高且低风险的偏好类）。 */
    public static final String CONFIRM_AUTO_SAVED = "AUTO_SAVED";
    /** 确认状态：待用户确认，<b>不进上下文</b>。 */
    public static final String CONFIRM_PENDING = "PENDING_CONFIRM";
    /** 确认状态：用户已确认。 */
    public static final String CONFIRM_CONFIRMED = "CONFIRMED";
    /** 确认状态：用户已拒绝。 */
    public static final String CONFIRM_REJECTED = "REJECTED";

    /** 来源：从消息中提取。 */
    public static final String SOURCE_MESSAGE = "MESSAGE";
    /** 来源：用户手动录入。 */
    public static final String SOURCE_MANUAL = "MANUAL";
    /** 来源：导入。 */
    public static final String SOURCE_IMPORT = "IMPORT";
    /** 来源：系统写入。 */
    public static final String SOURCE_SYSTEM = "SYSTEM";

    /** 层次：工作记忆。 */
    public static final String LAYER_WORKING = "WORKING";
    /** 层次：短期。 */
    public static final String LAYER_DAILY = "DAILY";
    /** 层次：长期（默认）。 */
    public static final String LAYER_LONG_TERM = "LONG_TERM";
    /** 层次：核心事实。 */
    public static final String LAYER_CORE = "CORE";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tenantId;

    private Long agentId;

    private String memoryType;

    /** 槽位键，如 {@code name} / {@code drink_preference}；可空。 */
    private String memoryKey;

    private String memoryContent;

    /** 置信度 0~1，列是 {@code NUMERIC(4,3)} —— 用 BigDecimal 而不是 double。 */
    private BigDecimal confidence;

    private String layerType;

    private String factStatus;

    private String confirmationStatus;

    private Long sourceMessageId;

    private String sourceType;

    private Boolean isLocked;

    private Boolean isSensitive;

    private Integer reinforceCount;

    private Instant lastReinforcedAt;

    private Instant lastAccessedAt;

    /**
     * 记忆版本号，从 1 起。
     *
     * <p>它同时是「用户编辑的乐观锁」：{@code PATCH /memories/{id}} 带 {@code versionNo}
     * 时，只有库里仍是这个版本才允许改。契约写的是「不一致返回 1204 语义的 1006」，
     * 本批按 1006 CONFLICT 实现（1006 是通用状态冲突码，1204 是人格专用）。
     */
    private Integer versionNo;

    private String embeddingModel;

    private Instant expiresAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否对用户可见（未被软删）。 */
    public boolean isLive() {
        return deletedAt == null && !FACT_DELETED.equals(factStatus);
    }

    /** 未确认的记忆不进上下文（FR-MEM-04）。 */
    public boolean injectable() {
        return isLive()
                && FACT_ACTIVE.equals(factStatus)
                && !CONFIRM_PENDING.equals(confirmationStatus)
                && !CONFIRM_REJECTED.equals(confirmationStatus);
    }
}
