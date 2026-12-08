package com.diewei.domain.billing.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 计费规则（{@code billing_rule}，V4__model_media_channel_billing.sql:560）。
 *
 * <p>本表在 V4 建好之后<b>一直没有 Java 代码引用</b>——计费此前直接读
 * {@code model_definition.input_price_per_1k / output_price_per_1k} 现算。
 * 第 9 批把它接上后台，是因为运营需要能改价、能给非 token 的计费项
 * （STT/TTS/IMAGE/STORAGE/SUBSCRIPTION）定价，而这些信息在 {@code model_definition}
 * 里没有位置。
 *
 * <p><b>{@code unit_price NUMERIC(14,6)} 的精度是硬约束</b>：V12 曾把 per-token 单价
 * 写进 per-1K 列导致小 1000 倍，根因之一就是「小数位不够」——{@code 1.5e-10}
 * 这种 per-token 价在 6 位小数里存不下。所以这里的单价一律按 <b>unit 声明的单位</b>
 * 记价（{@code TOKEN} 时是每 token 价、{@code CALL} 时是每次调用价），
 * 不要把 per-token 价自行换算成 per-1K 再存。
 *
 * <p><b>{@code rule_type} 七个值</b>（{@code MODEL_INPUT} / {@code MODEL_OUTPUT} /
 * {@code STT} / {@code TTS} / {@code IMAGE} / {@code STORAGE} / {@code SUBSCRIPTION}）
 * 是库上的 {@code ck_billing_rule_type} 强约束；契约 {@code QuotaRuleDto.ruleType}
 * 只有 {@code BILLING} / {@code CREDIT} 两值，两者的映射由出口视图负责，
 * 实体这里必须原样保留库值，否则写回时会撞约束。
 *
 * <p>{@code status} 只有 {@code ACTIVE} / {@code DISABLED}（无 {@code ARCHIVED}），
 * 与 {@code subscription_plan} 不同；下架计费规则用 {@code DISABLED}。
 */
@Getter
@Setter
@TableName("billing_rule")
public class BillingRule {

    /** 输入 token 计费。 */
    public static final String TYPE_MODEL_INPUT = "MODEL_INPUT";

    /** 输出 token 计费。 */
    public static final String TYPE_MODEL_OUTPUT = "MODEL_OUTPUT";

    /** 语音转写计费。 */
    public static final String TYPE_STT = "STT";

    /** 语音合成计费。 */
    public static final String TYPE_TTS = "TTS";

    /** 图片理解/生成计费。 */
    public static final String TYPE_IMAGE = "IMAGE";

    /** 存储计费。 */
    public static final String TYPE_STORAGE = "STORAGE";

    /** 套餐（订阅）计费。 */
    public static final String TYPE_SUBSCRIPTION = "SUBSCRIPTION";

    /** 生效中。 */
    public static final String STATUS_ACTIVE = "ACTIVE";

    /** 已停用（下架的唯一表达方式，本表没有 ARCHIVED）。 */
    public static final String STATUS_DISABLED = "DISABLED";

    @TableId
    private Long id;

    /** 规则 code，全局唯一（{@code ux_billing_rule_code}）。 */
    private String code;

    private String name;

    /** 见 {@code TYPE_*} 常量，受 {@code ck_billing_rule_type} 约束。 */
    private String ruleType;

    /** 针对具体模型时为模型 id；为 null 表示「不限模型」的通用规则。 */
    private Long modelId;

    /** 针对具体套餐时为套餐 code；为 null 表示不绑套餐。 */
    private String planCode;

    /** TOKEN / CALL / MINUTE / MB_DAY / MONTH，受 {@code ck_billing_rule_unit} 约束。 */
    private String unit;

    /** 单价，{@code NUMERIC(14,6)}，按 {@link #unit} 声明的单位计价。 */
    private BigDecimal unitPrice;

    private String currency;

    /** 生效起点。 */
    private Instant effectiveFrom;

    /** 生效终点；为 null 表示长期有效。 */
    private Instant effectiveTo;

    /** 同类型规则冲突时的优先级，大者优先（{@code ix_billing_rule_lookup} 按它倒序）。 */
    private Integer priority;

    /** ACTIVE / DISABLED。 */
    private String status;

    private String remark;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 当前是否生效（状态为 ACTIVE）。 */
    public boolean isActive() {
        return STATUS_ACTIVE.equals(status);
    }
}
