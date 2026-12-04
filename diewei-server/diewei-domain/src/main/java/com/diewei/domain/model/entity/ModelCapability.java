package com.diewei.domain.model.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 模型能力矩阵（{@code model_capability}，V4__model_media_channel_billing.sql:106）。
 *
 * <p>表注释原文：「运行期所有能力判断只读本表，<b>禁止依据模型名称推断</b>」（FR-MODEL-02）。
 * 这条禁令是有代价的：{@code claude-sonnet-4} 这个名字里没有任何「vision」字样，
 * 但它支持视觉；反过来 {@code deepseek-reasoner} 名字里带 reason，它确实支持推理，
 * 却不支持工具调用。按名字猜一定错。
 *
 * <p>{@code level} 三档语义（表注释）：{@code FULL} 完全支持 /
 * {@code PARTIAL} 部分支持（需降级）/ {@code NONE} 不支持。
 * <b>未登记的能力行视为 NONE</b>（缺省即不支持，fail-closed）——所以
 * 「查不到 VISION 行」与「VISION=NONE」在业务上等价，代码里不要写成两套判断。
 *
 * <p>库上的能力名是<b>大写常量</b>（{@code ck_capability_name} 限定 9 个值），
 * 而契约 {@code ModelCapabilityDto.capability} 的示例是小写（{@code vision / tool_call}）。
 * 出口时由应用层小写化，见 {@code ModelService}。
 */
@Getter
@Setter
@TableName("model_capability")
public class ModelCapability {

    /** 视觉能力。切换模型时用于 1605 判定。 */
    public static final String CAP_VISION = "VISION";

    public static final String LEVEL_FULL = "FULL";

    public static final String LEVEL_PARTIAL = "PARTIAL";

    public static final String LEVEL_NONE = "NONE";

    @TableId
    private Long id;

    /** 跨域引用 {@code model_definition(id)}，DDL 上有 ON DELETE CASCADE。 */
    private Long modelId;

    private String capability;

    private String level;

    private String remark;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /**
     * 是否「这条能力可用」。
     *
     * <p>把 {@code FULL} 与 {@code PARTIAL} 都算可用：{@code PARTIAL} 的含义是
     * 「部分支持（需降级）」，由调用方决定怎么降级，而不是「不能用」。
     * 只有显式 {@code NONE} 与 null 才算不可用——与「未登记即 NONE」的 fail-closed 一致。
     */
    public boolean isAvailable() {
        return LEVEL_FULL.equals(level) || LEVEL_PARTIAL.equals(level);
    }
}
