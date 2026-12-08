package com.diewei.domain.system.model;

import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 后台失败调用行（{@code GET /api/v1/admin/model-failures}）。
 *
 * <p><b>为什么不复用 {@code ModelUsage} 实体</b>：契约 {@code ModelFailureDto}
 * 要 {@code modelCode} 而不是 {@code modelId}，要 {@code userId} 但要脱敏后展示，
 * 且明确<b>不返回 {@code requestId} 之外的任何载荷字段</b>（不泄露提示词）。
 * 用专用行类可以把「后台可见字段」钉死在这里，避免有人给实体加字段时
 * 顺手让后台接口多返一个。
 *
 * <p>行里保留 {@code requestId}：这是运维定位问题的唯一入口，
 * 拿它可以去 {@code audit_log} 与上游日志里对齐同一次调用。
 */
@Getter
@Setter
public class ModelFailureRow {

    private Long id;

    private String modelCode;

    private Long userId;

    private String errorCode;

    /** 上游耗时；失败也可能有值（超时类失败必然有）。 */
    private Integer latencyMs;

    private String requestId;

    private Instant createdAt;
}
