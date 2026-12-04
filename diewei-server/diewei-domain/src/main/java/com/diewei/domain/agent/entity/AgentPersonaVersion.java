package com.diewei.domain.agent.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 人格历史版本（{@code agent_persona_version}，V2__agent_and_conversation.sql:85）。
 *
 * <p><b>只追加</b>：库上挂了 {@code trg_agent_persona_version_append_only}（V5:355），
 * UPDATE 与 DELETE 一律被拒。所以本实体不提供任何「改历史」的操作，业务上也不需要
 * ——回滚是「把旧快照当成新内容再写一条新版本」，历史永远不截断。
 *
 * <h3>两套词表必须映射</h3>
 *
 * <p>库里 {@code ck_persona_version_change} 只允许
 * {@code CREATE / USER_EDIT / SYSTEM_ADJUST / ROLLBACK}（V2:90），
 * 而契约 {@code PersonaVersionDto.changeType} 只允许
 * {@code GUIDED / MANUAL_EDIT / REGENERATE / ROLLBACK}（api_schemas.py:489）。
 * 两者只有 {@code ROLLBACK} 重合。
 *
 * <p>取舍：<b>以库为准存库，出口时映射成契约词表</b>。理由是改 DDL 要写 V9，
 * 而这张表已挂着追加型保护触发器、也已入库，为改一个枚举值去动已交付的迁移
 * 违反「已交付的迁移只增不改」；映射是纯展示层的事，写在代码里一处即可。
 */
@Getter
@Setter
@TableName(value = "agent_persona_version", autoResultMap = true)
public class AgentPersonaVersion {

    /** 首次创建（对应契约 GUIDED）。 */
    public static final String CHANGE_CREATE = "CREATE";

    /** 用户手工编辑（对应契约 MANUAL_EDIT）。 */
    public static final String CHANGE_USER_EDIT = "USER_EDIT";

    /** 系统自动调整 / 重新生成（对应契约 REGENERATE）。 */
    public static final String CHANGE_SYSTEM_ADJUST = "SYSTEM_ADJUST";

    /** 回滚（两套词表同名）。 */
    public static final String CHANGE_ROLLBACK = "ROLLBACK";

    @TableId
    private Long id;

    private Long tenantId;

    private Long agentId;

    private Integer versionNo;

    /**
     * 该版本的人格全量 JSON 快照。
     *
     * <p>是 {@code jsonb} 列，必须挂 {@code JsonbStringTypeHandler} 且类上要有
     * {@code autoResultMap = true}——否则 PG 报
     * {@code column "snapshot" is of type jsonb but expression is of type character varying}。
     */
    @TableField(typeHandler = com.diewei.domain.system.typehandler.JsonbStringTypeHandler.class)
    private String snapshot;

    private String changeType;

    private Long changedBy;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    /**
     * 把库里的 {@code change_type} 翻译成契约词表。
     *
     * <p>未知值原样返回而不是抛异常：将来若有人在 V9 里加了新的 change_type，
     * 旧的客户端拿到一个没见过的字符串，总好过整个版本列表 500。
     */
    public static String toContractChangeType(String dbChangeType) {
        if (dbChangeType == null) {
            return null;
        }
        return switch (dbChangeType) {
            case CHANGE_CREATE -> "GUIDED";
            case CHANGE_USER_EDIT -> "MANUAL_EDIT";
            case CHANGE_SYSTEM_ADJUST -> "REGENERATE";
            case CHANGE_ROLLBACK -> "ROLLBACK";
            default -> dbChangeType;
        };
    }
}
