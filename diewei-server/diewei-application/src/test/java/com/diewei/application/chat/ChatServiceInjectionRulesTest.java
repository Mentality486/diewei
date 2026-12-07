package com.diewei.application.chat;

import com.diewei.domain.agent.entity.AgentSetting;
import com.diewei.domain.memory.entity.AgentMemory;
import com.diewei.domain.memory.mapper.AgentMemoryMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 记忆注入系统提示的规则。
 *
 * <p><b>为什么这块必须钉</b>：记忆注入是「记忆功能有没有用」的唯一出口——
 * 记忆建得再准，如果不进系统提示，模型依然对用户一无所知，而界面上
 * 记忆列表一切正常，没有任何地方会报错。反过来，注入得太宽（把待确认、
 * 敏感记忆也塞进去）会把用户没点头的事实当成已知条件，或者把隐私信息
 * 发到上游——这两件都不会让任何测试变红。
 *
 * <p>SQL 层的口径（ACTIVE + 已确认 + 非敏感）由 {@code listInjectable} 的语句保证，
 * 这里用桩只验证「注入了什么、什么时候不注入」这层判断。
 */
class ChatServiceInjectionRulesTest {

    /**
     * 只实现 {@code listInjectable} 的桩。
     *
     * <p>用动态代理而不是「实现全部 17 个 BaseMapper 方法」：MyBatis 的 Mapper 接口
     * 每次升级都可能加方法，逐个实现会让测试在无关变更里编译失败。
     */
    private static AgentMemoryMapper stubMapper(List<AgentMemory> rows, RuntimeException failure) {
        return (AgentMemoryMapper) Proxy.newProxyInstance(
                AgentMemoryMapper.class.getClassLoader(),
                new Class<?>[]{AgentMemoryMapper.class},
                (proxy, method, args) -> {
                    if ("listInjectable".equals(method.getName())) {
                        if (failure != null) {
                            throw failure;
                        }
                        return rows;
                    }
                    // 其余方法本测试不会走到；返回类型兜底由调用方保证不使用
                    return null;
                });
    }

    private static AgentMemory memory(String content) {
        AgentMemory m = new AgentMemory();
        m.setId(1L);
        m.setMemoryContent(content);
        m.setMemoryType("PREFERENCE");
        return m;
    }

    private static AgentSetting setting(boolean memoryEnabled) {
        AgentSetting s = new AgentSetting();
        s.setMemoryEnabled(memoryEnabled);
        return s;
    }

    private static ChatService chatService(AgentMemoryMapper mapper) {
        // 18 个构造参数，只有第 7 个（AgentMemoryMapper）参与本测试；
        // appendMemories 不碰其余依赖，故全部传 null。
        return new ChatService(null, null, null, null, null, null, mapper, null,
                null, null, null, null, null, null, null, null, null, null);
    }

    private static String appendMemories(ChatService service, Long tenantId, Long agentId,
                                         AgentSetting setting) {
        StringBuilder sb = new StringBuilder();
        try {
            Method m = ChatService.class.getDeclaredMethod("appendMemories",
                    StringBuilder.class, Long.class, Long.class, AgentSetting.class);
            m.setAccessible(true);
            m.invoke(service, sb, tenantId, agentId, setting);
        } catch (NoSuchMethodException | IllegalAccessException e) {
            throw new AssertionError("appendMemories 签名变了，测试需同步", e);
        } catch (InvocationTargetException e) {
            // 方法内部自己吞掉了记忆表异常，走到这里说明吞异常的逻辑被改掉了
            throw new AssertionError("appendMemories 不应抛出异常", e.getCause());
        }
        return sb.toString();
    }

    @Test
    @DisplayName("记忆开关关闭时整段不注入")
    void skippedWhenDisabled() {
        ChatService service = chatService(stubMapper(List.of(memory("用户喜欢喝美式")), null));

        String prompt = appendMemories(service, 9L, 11L, setting(false));

        assertFalse(prompt.contains("已知事实"), "关掉记忆开关就不该出现记忆段");
        assertFalse(prompt.contains("用户喜欢喝美式"), "关掉记忆开关就不该注入任何一条记忆");
    }

    @Test
    @DisplayName("开关打开时注入桩返回的记忆，并带引导语")
    void injectedWhenEnabled() {
        ChatService service = chatService(stubMapper(List.of(memory("用户喜欢喝美式")), null));

        String prompt = appendMemories(service, 9L, 11L, setting(true));

        assertTrue(prompt.contains("【关于用户的已知事实】"), "缺标题会让模型不知道这段是什么");
        assertTrue(prompt.contains("- 用户喜欢喝美式"), "记忆正文必须逐条列出");
        assertTrue(prompt.contains("不要逐条复述"), "缺这句模型会把记忆原样念给用户听");
    }

    @Test
    @DisplayName("没有记忆时不注入空标题")
    void noSectionWhenEmpty() {
        ChatService service = chatService(stubMapper(List.of(), null));

        String prompt = appendMemories(service, 9L, 11L, setting(true));

        assertFalse(prompt.contains("【关于用户的已知事实】"),
                "空列表还打标题会让模型以为「没有任何已知事实」是一件重要信息");
    }

    @Test
    @DisplayName("记忆表查询失败不阻断对话，只是本轮不注入")
    void failureDoesNotBreakTurn() {
        ChatService service = chatService(
                stubMapper(null, new IllegalStateException("relation \"agent_memory\" does not exist")));

        String prompt = appendMemories(service, 9L, 11L, setting(true));

        assertFalse(prompt.contains("【关于用户的已知事实】"), "查询失败时应静默跳过");
    }

    @Test
    @DisplayName("空内容记忆不会在提示里留下空破折号")
    void blankContentSkipped() {
        List<AgentMemory> rows = new ArrayList<>();
        rows.add(memory("   "));
        rows.add(memory("用户喜欢喝美式"));
        ChatService service = chatService(stubMapper(rows, null));

        String prompt = appendMemories(service, 9L, 11L, setting(true));

        assertFalse(prompt.contains("- \n"), "空白记忆会渲染成孤立破折号");
        assertTrue(prompt.contains("- 用户喜欢喝美式"));
    }
}
