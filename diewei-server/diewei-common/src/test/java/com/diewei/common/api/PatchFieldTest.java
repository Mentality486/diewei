package com.diewei.common.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link PatchField} 的 PATCH 三态语义。
 *
 * <p>这组用例的存在理由：三态（缺席 / 显式 null / 有值）里「缺席」那条曾经是错的——
 * {@code getNullValue} 被同时用于两种场景，导致「只改 themeMode」被当成
 * 「同时把 fontScale 清空」，报出毫不相干的越界错误。这种错误单看一个字段永远发现不了，
 * 必须用「一条 JSON 里只有部分字段」的样例去测。
 */
@DisplayName("PatchField 三态语义")
class PatchFieldTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    /** 模拟真实调用点：一个含多个 PatchField 的请求体。 */
    public record Sample(
            PatchField<String> name,
            PatchField<Integer> limit,
            PatchField<BigDecimal> ratio) {
    }

    @Test
    @DisplayName("字段缺席 → 保持 null（不改）")
    void absentStaysNull() throws Exception {
        Sample s = mapper.readValue("{\"name\":\"张三\"}", Sample.class);
        assertThat(s.name()).isNotNull();
        assertThat(s.name().value()).isEqualTo("张三");
        // 关键断言：没提 limit 就不能被当成 cleared()
        assertThat(s.limit()).isNull();
        assertThat(s.ratio()).isNull();
    }

    @Test
    @DisplayName("显式 null → cleared()（清空）")
    void explicitNullClears() throws Exception {
        Sample s = mapper.readValue("{\"name\":null,\"limit\":7}", Sample.class);
        assertThat(s.name()).isNotNull();
        assertThat(s.name().isCleared()).isTrue();
        assertThat(s.limit().value()).isEqualTo(7);
        assertThat(s.ratio()).isNull();
    }

    @Test
    @DisplayName("有值 → value() 且按声明类型解析，不统统收成字符串")
    void presentValueKeepsType() throws Exception {
        Sample s = mapper.readValue("{\"limit\":42,\"ratio\":0.750}", Sample.class);
        assertThat(s.limit().value()).isEqualTo(42);
        assertThat(s.ratio().value()).isEqualByComparingTo(new BigDecimal("0.750"));
    }

    @Test
    @DisplayName("空对象 → 三个字段全部缺席")
    void emptyObject() throws Exception {
        Sample s = mapper.readValue("{}", Sample.class);
        assertThat(s.name()).isNull();
        assertThat(s.limit()).isNull();
        assertThat(s.ratio()).isNull();
    }

    @Test
    @DisplayName("cleared() 的 isCleared 为真、value 为 null；of(null) 同样视为清空")
    void factoryMethods() {
        assertThat(PatchField.cleared().isCleared()).isTrue();
        assertThat(PatchField.cleared().value()).isNull();
        assertThat(PatchField.of("x").isCleared()).isFalse();
        assertThat(PatchField.of(null).isCleared()).isTrue();
        assertThat(PatchField.of("x").orElse("fallback")).isEqualTo("x");
        assertThat(PatchField.<String>cleared().orElse("fallback")).isEqualTo("fallback");
    }
}
