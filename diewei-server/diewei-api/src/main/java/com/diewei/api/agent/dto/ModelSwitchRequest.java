package com.diewei.api.agent.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;

import java.math.BigDecimal;

/**
 * 切换模型的请求体（契约 {@code ModelSwitchRequest}，api_schemas.py:985）。
 *
 * <p>一个 DTO 同时服务 {@code PATCH /agents/{id}/model} 与
 * {@code PATCH /agents/{id}/model-configs/{purpose}}：契约给这两个端点用的是
 * <b>同一个 schema</b>，分开写两份 DTO 只会让「哪天一边改了字段」长期不同步。
 *
 * <p><b>不在这里校验 {@code credentialMode=BYOK} 必须带 {@code userApiKeyId}</b>：
 * 跨字段校验用 {@code @AssertTrue} 也能做，但错误会落成笼统的 1001，
 * 而应用层要把它说清楚（「BYOK 时必须提供 userApiKeyId」）。
 * 字段级校验只兜住「单字段越界」这类明确的事。
 *
 * <p>{@code temperature} 用 {@code BigDecimal}：库列是
 * {@code NUMERIC(3,2)}，用 double 传 {@code 0.7} 会变成 0.6999999999999999，
 * 落库被四舍五入成 0.70 看似没事，但请求值与存储值不等会让「回读校验」类测试
 * 随机失败。
 */
public record ModelSwitchRequest(
        @NotBlank(message = "modelCode 不能为空")
        String modelCode,

        String credentialMode,

        Long userApiKeyId,

        @DecimalMin(value = "0", message = "temperature 不能小于 0")
        @DecimalMax(value = "2", message = "temperature 不能大于 2")
        BigDecimal temperature) {
}
