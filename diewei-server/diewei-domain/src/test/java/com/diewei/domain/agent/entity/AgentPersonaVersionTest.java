package com.diewei.domain.agent.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 人格版本 {@code change_type} 的两套词表映射测试。
 *
 * <p><b>为什么需要这个映射</b>：库上 CHECK 只允许
 * {@code CREATE / USER_EDIT / SYSTEM_ADJUST / ROLLBACK}（V2:92），
 * 而客户端契约 {@code PersonaVersionDto.changeType} 的枚举是
 * {@code GUIDED / MANUAL_EDIT / REGENERATE / ROLLBACK}（api_schemas.py:436）。
 * 两套词表只有 {@code ROLLBACK} 是交集。
 *
 * <p>以库为准（不改已交付的迁移，MG-09），出口处映射成契约词表。
 * 这个映射一旦错了，客户端按 {@code GUIDED} 分支渲染的逻辑会全部落到 else 里，
 * 表现是「版本历史里全是空白标签」，而不是报错。
 */
class AgentPersonaVersionTest {

    @Test
    @DisplayName("库值映射到契约值")
    void mapsToContractVocabulary() {
        assertEquals("GUIDED", AgentPersonaVersion.toContractChangeType("CREATE"));
        assertEquals("MANUAL_EDIT", AgentPersonaVersion.toContractChangeType("USER_EDIT"));
        assertEquals("REGENERATE", AgentPersonaVersion.toContractChangeType("SYSTEM_ADJUST"));
        assertEquals("ROLLBACK", AgentPersonaVersion.toContractChangeType("ROLLBACK"));
    }

    @Test
    @DisplayName("已是契约值或未知值原样返回（不吞掉、不猜）")
    void unknownPassesThrough() {
        // 原样透传而非返回 null：客户端至少还能显示原始值，
        // 而返回 null 会让 changeType 变成 undefined，前端渲染直接抛。
        assertEquals("GUIDED", AgentPersonaVersion.toContractChangeType("GUIDED"));
        assertEquals("SOMETHING_NEW", AgentPersonaVersion.toContractChangeType("SOMETHING_NEW"));
        assertEquals(null, AgentPersonaVersion.toContractChangeType(null));
    }

    @Test
    @DisplayName("常量值必须落在库上 CHECK 允许的集合内")
    void constantsAreWithinDbCheck() {
        // 这条断言的意义：如果谁改了常量（比如手改成 "MANUAL_EDIT" 想省掉映射），
        // 写库时会被 ck_persona_version_change 拒绝，但那时是运行期 500。
        // 这里在编译期就把「常量必须是库认识的值」钉住。
        for (String v : new String[]{
                AgentPersonaVersion.CHANGE_CREATE,
                AgentPersonaVersion.CHANGE_USER_EDIT,
                AgentPersonaVersion.CHANGE_SYSTEM_ADJUST,
                AgentPersonaVersion.CHANGE_ROLLBACK}) {
            assertEquals(true,
                    java.util.Set.of("CREATE", "USER_EDIT", "SYSTEM_ADJUST", "ROLLBACK").contains(v),
                    "change_type 常量不在库上 CHECK 允许的集合内：" + v);
        }
    }
}
