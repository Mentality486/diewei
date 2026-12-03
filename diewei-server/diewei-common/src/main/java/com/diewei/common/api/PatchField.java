package com.diewei.common.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.BeanProperty;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.deser.ContextualDeserializer;

import java.io.IOException;

/**
 * PATCH 请求里的「这个字段到底有没有出现」。
 *
 * <p>契约对 {@code PATCH /me/profile} 与 {@code PATCH /me/settings} 的要求是
 * <b>「只传要改的字段：null 表示清空，不传表示不改」</b>。这两件事在 Java 里靠
 * {@code String nickname} 无法区分——不传和传 {@code null} 都会得到 {@code null}。
 *
 * <p>所以字段类型用它包装一层：
 * <ul>
 *   <li>字段没有出现在 JSON 里 → {@code patch} 本身为 {@code null}（不修改）</li>
 *   <li>字段出现且值为 {@code null} → {@link #cleared()} 为真（清空）</li>
 *   <li>字段出现且有值 → {@link #value()}（修改为该值）</li>
 * </ul>
 *
 * <p><b>为什么不用 {@code Optional} 承载</b>：Jackson 把「缺省」与「显式 null」都映射成
 * {@code Optional.empty()}，同样无法区分；要区分只能自己接管反序列化，也就是本类。
 *
 * @param <T> 字段原始类型
 */
@JsonDeserialize(using = PatchField.Deserializer.class)
public final class PatchField<T> {

    private static final PatchField<?> CLEARED = new PatchField<>(null);

    private final T value;

    private PatchField(T value) {
        this.value = value;
    }

    /** 显式传了 null：把字段清空。 */
    public static <T> PatchField<T> cleared() {
        @SuppressWarnings("unchecked")
        PatchField<T> cleared = (PatchField<T>) CLEARED;
        return cleared;
    }

    public static <T> PatchField<T> of(T value) {
        return new PatchField<>(value);
    }

    /** 字段值；显式 null 清空时为 {@code null}。 */
    public T value() {
        return value;
    }

    /** 是否表示「清空」。 */
    public boolean isCleared() {
        return value == null;
    }

    /**
     * 只要字段出现过就返回它（清空时返回 {@code null} 值），
     * 便于调用方写 {@code if (patch != null) apply(patch.value());}。
     */
    public T orElse(T fallback) {
        return value == null ? fallback : value;
    }

    /**
     * 按声明类型的反序列化器工作，从而支持 {@code PatchField<Integer>}、
     * {@code PatchField<BigDecimal>} 等任意字段类型，而不是统统收成字符串。
     *
     * <p>必须是 {@code public}：Jackson 通过反射实例化它，
     * 包私有类会在运行期抛 {@code IllegalAccessException}（编译期发现不了）。
     */
    public static final class Deserializer extends JsonDeserializer<PatchField<?>>
            implements ContextualDeserializer {

        private final JavaType valueType;

        Deserializer() {
            this(null);
        }

        private Deserializer(JavaType valueType) {
            this.valueType = valueType;
        }

        @Override
        public JsonDeserializer<?> createContextual(DeserializationContext ctx, BeanProperty property) {
            JavaType wrapper = ctx.getContextualType();
            JavaType contained = wrapper != null && wrapper.containedTypeCount() > 0
                    ? wrapper.containedType(0)
                    : null;
            return new Deserializer(contained);
        }
        @Override
        public PatchField<?> deserialize(JsonParser p, DeserializationContext ctx) throws IOException {
            JsonNode node = p.readValueAsTree();
            if (node == null || node.isNull()) {
                return cleared();
            }
            if (valueType == null) {
                return of(ctx.readTreeAsValue(node, Object.class));
            }
            return of(ctx.readTreeAsValue(node, valueType));
        }

        /** 显式 null 也要进到 {@code deserialize}，否则没法区分「不传」与「传 null」。 */
        @Override
        public PatchField<?> getNullValue(DeserializationContext ctx) {
            return cleared();
        }

        /**
         * 字段<b>没有出现</b>时返回真正的 {@code null}，而不是 {@link #cleared()}。
         *
         * <p>这是本类能成立的关键，也是第一次真跑冒烟时抓到的问题：record 的规范构造器
         * 由 Jackson 按参数逐个填充，<b>缺席的参数走的是 {@code getNullValue} 这条路径</b>
         * （{@code PropertyValueBuffer._findMissing} 直接调 {@code deser.getNullValue}），
         * 于是「不传」与「传 null」被压成同一个 {@code cleared()}，
         * 表现是「只改 themeMode，却报 fontScale 越界」——因为 fontScale 也被当成了清空。
         *
         * <p>Jackson 为此单独开了 {@code getAbsentValue}：只在这种「参数缺席」时调用。
         * 返回 {@code null} 让 record 字段保持 {@code null}，业务侧
         * {@code if (patch.fontScale() != null)} 才是正确的「有没有传」判定。
         */
        @Override
        public Object getAbsentValue(DeserializationContext ctx) {
            return null;
        }
    }
}
