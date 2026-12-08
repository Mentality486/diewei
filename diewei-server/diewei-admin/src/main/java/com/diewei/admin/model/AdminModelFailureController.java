package com.diewei.admin.model;

import com.diewei.application.admin.model.AdminModelFailureService;
import com.diewei.application.admin.model.AdminModelViews;
import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.PageQuery;
import com.diewei.common.security.PermissionCode;
import com.diewei.common.security.RequirePermission;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * 后台「模型调用失败记录」接口（第 9 批）。
 *
 * <p>数据取自 {@code model_usage}，不含 prompt 与回复正文——管理员默认不可读
 * 用户私人内容，失败排障只需要「谁、何时、哪个模型、什么错误、多慢」。
 *
 * <p><b>{@code from}/{@code to} 用 {@code java.time.Instant} 直接绑定</b>：
 * {@code model_usage} 是按 {@code created_at} 月分区的表，查询必须带时间范围才能命中分区。
 * Spring 会把 ISO-8601 字符串（如 {@code 2026-12-07T00:00:00Z}）转成 {@code Instant}，
 * 与库里 {@code timestamptz} 的 UTC 语义一致；转不了的字符串走参数绑定异常，
 * 与「区间非法」是两回事。
 */
@RestController
@RequestMapping("/api/v1/admin/model-failures")
@RequiredArgsConstructor
public class AdminModelFailureController {

    private final AdminModelFailureService failureService;

    /**
     * 分页查询失败的模型调用。
     *
     * <p>不传 {@code from}/{@code to} 时服务层按最近 24 小时兜底，避免全分区扫描。
     */
    @GetMapping
    @RequirePermission(PermissionCode.MODEL_READ)
    public ApiResponse<AdminModelViews.ModelFailureList> list(
            @RequestParam(required = false) String modelCode,
            @RequestParam(required = false) String errorCode,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(failureService.list(modelCode, errorCode, from, to, PageQuery.of(page, size)));
    }
}
