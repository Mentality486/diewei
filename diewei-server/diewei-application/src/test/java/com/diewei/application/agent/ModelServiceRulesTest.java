package com.diewei.application.agent;

import com.diewei.common.api.BizException;
import com.diewei.domain.agent.entity.AgentModelConfig;
import com.diewei.domain.model.entity.ModelCapability;
import com.diewei.domain.model.entity.ModelDefinition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ModelService} 里几组「不查库也能判对」的纯规则。
 *
 * <p>为什么挑这几组而不是端到端：它们每条都能被一次参数疏忽打穿，而打穿后的
 * 表现全在客户端——要么「切换成功但模型不对」，要么「明明支持视觉却提示不支持」。
 * 用真库验这些要起完整服务，而这些规则与库无关，单独钉住更快也更准。
 *
 * <p>用反射而非放宽可见性：把这些方法改成 public / 包私有，是为了「测试方便」
 * 而不是「生产需要」，那会让 API 面替测试买单。反射在这里只碰两个入口
 * （一个静态字段、几个纯函数），成本远低于修改封装。
 */
class ModelServiceRulesTest {

    /** 所有依赖都可为 null —— 本测试只调用不触碰依赖的纯函数。 */
    private static final ModelService SERVICE = newInstance();

    private static ModelService newInstance() {
        // @RequiredArgsConstructor 的 8 个参数全为 null：下面的用例没有一个会真的用到 mapper。
        return new ModelService(null, null, null, null, null, null, null, null);
    }

    // ------------------------------------------------------------------
    // 常量表
    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static Map<String, String> purposeModelType() throws Exception {
        Field f = ModelService.class.getDeclaredField("PURPOSE_MODEL_TYPE");
        f.setAccessible(true);
        return (Map<String, String>) f.get(null);
    }

    @SuppressWarnings("unchecked")
    private static Set<String> auxPurposes() throws Exception {
        Field f = ModelService.class.getDeclaredField("AUX_PURPOSES");
        f.setAccessible(true);
        return (Set<String>) f.get(null);
    }

    /**
     * 反射调用私有方法，把受检异常压成 RuntimeException。
     *
     * <p>刻意不声明 {@code throws Exception}：那会逼每个用例都写 throws，
     * 而 lambda 里又不能声明受检异常——一处测试用 lambda、一处不用，
     * 两种写法混在一起最容易在编译期才发现「unreported exception」。
     * 反射失败是测试自身写错的信号，压成 IllegalStateException 已经足够定位。
     */
    private static Object call(String name, Object... args) {
        for (Method m : ModelService.class.getDeclaredMethods()) {
            if (!m.getName().equals(name) || m.getParameterCount() != args.length) {
                continue;
            }
            m.setAccessible(true);
            try {
                return m.invoke(SERVICE, args);
            } catch (java.lang.reflect.InvocationTargetException e) {
                Throwable cause = e.getCause();
                if (cause instanceof RuntimeException re) {
                    throw re;
                }
                throw new IllegalStateException(cause);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("找不到方法：" + name + "/" + args.length);
    }

    // ------------------------------------------------------------------
    // 用例
    // ------------------------------------------------------------------

    @Test
    @DisplayName("用途到模型类型的映射：SUMMARY / MEMORY_EXTRACT 都落在 CHAT")
    void purposeModelTypeMapping() throws Exception {
        // 库上 model_definition.model_type 没有 SUMMARY / MEMORY_EXTRACT 这两个值——
        // 它们的本质都是「让语言模型读文字再输出文字」，只能落到 CHAT。
        // 若改成去查一个不存在的类型，表现是这两个用途永远配不上模型（1604），
        // 而且是「摘要功能静默失效」这种最难发现的形态。
        Map<String, String> map = purposeModelType();
        assertEquals(ModelDefinition.TYPE_CHAT, map.get("CHAT"));
        assertEquals(ModelDefinition.TYPE_CHAT, map.get("SUMMARY"));
        assertEquals(ModelDefinition.TYPE_CHAT, map.get("MEMORY_EXTRACT"));
        assertEquals(ModelDefinition.TYPE_EMBEDDING, map.get("EMBEDDING"));
        assertEquals(ModelDefinition.TYPE_ASR, map.get("ASR"));
        assertEquals(ModelDefinition.TYPE_TTS, map.get("TTS"));
    }

    @Test
    @DisplayName("辅助用途集合不含 CHAT（CHAT 必须走带能力校验的入口）")
    void chatIsNotAuxiliary() throws Exception {
        Set<String> aux = auxPurposes();
        // CHAT 混进来就能绕过 1605 的「历史有图但新模型看不见」这道闸。
        assertFalse(aux.contains("CHAT"), "CHAT 混进辅助用途即可绕过 1605 视觉校验");
        assertTrue(aux.contains("EMBEDDING"));
        assertTrue(aux.contains("MEMORY_EXTRACT"));
        assertEquals(5, aux.size());
    }

    @Test
    @DisplayName("能力名出口小写，且 NONE 行保留")
    @SuppressWarnings("unchecked")
    void capabilityExport() throws Exception {
        ModelCapability vision = new ModelCapability();
        vision.setCapability("VISION");
        vision.setLevel("FULL");

        ModelCapability audio = new ModelCapability();
        audio.setCapability("AUDIO_OUTPUT");
        audio.setLevel("NONE");
        audio.setRemark("未实现");

        List<ModelCapabilityView> views =
                (List<ModelCapabilityView>) call("toCapabilityViews", List.of(vision, audio));

        assertEquals(2, views.size());
        // 客户端按契约写死 caps.includes('vision')；收大写永远 false，
        // 表现为「明明支持视觉却提示不支持」。
        assertEquals("vision", views.get(0).capability());
        assertEquals("FULL", views.get(0).level());
        assertEquals("audio_output", views.get(1).capability());
        // NONE 必须保留：缺省会让「到底支不支持音频」只能去查文档。
        assertEquals("NONE", views.get(1).level());
        assertEquals("未实现", views.get(1).remark());
    }

    @Test
    @DisplayName("能力判定：PARTIAL 算可用，NONE 不算")
    void capabilityAvailability() {
        assertTrue(cap("FULL"));
        // PARTIAL 算可用：long_context 的 PARTIAL 是「能读但不如宣传的多」，
        // 把它当不可用会让 64K 模型被判成完全读不了长文。
        assertTrue(cap("PARTIAL"));
        assertFalse(cap("NONE"));
    }

    private static boolean cap(String level) {
        ModelCapability c = new ModelCapability();
        c.setCapability("VISION");
        c.setLevel(level);
        return c.isAvailable();
    }

    @Test
    @DisplayName("temperature：null 直通，越界抛 1001")
    void temperatureBounds() {
        assertNull(call("requireTemperature", new Object[]{null}));
        assertEquals(new BigDecimal("0.70"), call("requireTemperature", new BigDecimal("0.70")));

        BizException high = assertThrows(BizException.class,
                () -> call("requireTemperature", new BigDecimal("2.01")));
        assertEquals("1001", high.errorCode().code());

        BizException low = assertThrows(BizException.class,
                () -> call("requireTemperature", new BigDecimal("-0.01")));
        assertEquals("1001", low.errorCode().code());
    }

    @Test
    @DisplayName("credentialMode 归一：null 按 PLATFORM，大小写笔误不放过")
    void credentialModeNormalization() {
        assertEquals(AgentModelConfig.CREDENTIAL_PLATFORM, call("normalizeCredentialMode", new Object[]{null}));
        assertEquals(AgentModelConfig.CREDENTIAL_PLATFORM, call("normalizeCredentialMode", "PLATFORM"));
        assertEquals(AgentModelConfig.CREDENTIAL_BYOK, call("normalizeCredentialMode", "BYOK"));

        // 不放小写：credentialMode 直接决定「花谁的钱」，
        // 接受 "byok" 会让前端某次大小写笔误变成「用户自己的 Key 被悄悄用掉」。
        BizException e = assertThrows(BizException.class,
                () -> call("normalizeCredentialMode", "byok"));
        assertEquals("1001", e.errorCode().code());
    }

    @Test
    @DisplayName("modelType 过滤：IMAGE 与 VISION 都收（契约与库各写一个）")
    void modelTypeNormalization() {
        assertNull(call("normalizeModelType", new Object[]{null}));
        assertEquals("CHAT", call("normalizeModelType", "CHAT"));
        // 契约 ModelType 写 IMAGE，库上 ck_model_type 写 VISION（D-074）。
        // 只收一个会让另一边的过滤永远返回空列表。
        assertEquals("IMAGE", call("normalizeModelType", "IMAGE"));
        assertEquals("VISION", call("normalizeModelType", "VISION"));

        BizException e = assertThrows(BizException.class,
                () -> call("normalizeModelType", "VIDEO"));
        assertEquals("1001", e.errorCode().code());
    }

    @Test
    @DisplayName("credentialMode 出口三态：纯 BYOK 标 BYOK，有 Key 的平台模型标 BOTH")
    void credentialModeExport() {
        ModelDefinition platformModel = new ModelDefinition();
        platformModel.setProviderId(1L);
        platformModel.setIsPlatform(true);
        assertEquals("BOTH", call("credentialModeOf", platformModel, Set.of(1L)));
        assertEquals("PLATFORM", call("credentialModeOf", platformModel, Set.of()));

        ModelDefinition pureByok = new ModelDefinition();
        pureByok.setProviderId(2L);
        pureByok.setIsPlatform(false);
        // 平台不供给的模型只能靠用户自己的 Key，哪怕该供应商下有 Key 也不是 BOTH——
        // 标 BOTH 会让客户端以为「平台也出钱」，实际调用必然失败。
        assertEquals("BYOK", call("credentialModeOf", pureByok, Set.of(2L)));
    }
}
