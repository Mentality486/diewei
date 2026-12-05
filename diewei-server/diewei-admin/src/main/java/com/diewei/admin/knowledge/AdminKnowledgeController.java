package com.diewei.admin.knowledge;

import com.diewei.application.admin.AdminJobService;
import com.diewei.application.admin.AdminStorageService;
import com.diewei.application.admin.AdminViews;
import com.diewei.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * 后台知识库运维接口（契约 §28 的三个只读端点）。
 *
 * <p><b>为什么放在 {@code diewei-admin} 而不是 {@code diewei-api}</b>：
 * {@code AdminOrUserTokenFilter} 按路径前缀 {@code /api/v1/admin/**} 校验
 * 管理员令牌，两个模块都注册在同一个 Spring 上下文里，路径一视同仁；
 * 分模块是为了让「后台代码不得碰聊天正文」成为一条<b>可被 ArchUnit 检查</b>
 * 的结构约束（AR-07 查的正是 {@code com.diewei.admin..} 下的 record 字段名）。
 * 放错模块，这条规则就失效了。
 *
 * <p><b>这三个接口没有 {@code @RequirePermission}</b>：项目里还没有
 * {@code PermissionAspect}（第 9 批随 RBAC 落地）。当前的权限边界是
 * 「只有持 {@code aud=ADMIN} 令牌的调用方能过过滤器」，比契约要求的
 * {@code content:read} 更粗但更严——粗在没有按角色细分，严在
 * 普通用户令牌完全进不来。差异登记在 {@code RISK_REGISTER} R-SEC-11。
 *
 * <p><b>没有 {@code tenantId} 参数取自登录态</b>：管理员身份没有租户
 * （{@code TenantPrincipal.tenantId} 为 null），{@code TenantContext.tenantId()}
 * 在管理员上下文里会抛 {@code FORBIDDEN}。所以这里的 {@code tenantId}
 * 只作为筛选条件出现，不传即全部租户。
 */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminKnowledgeController {

    private final AdminJobService jobService;
    private final AdminStorageService storageService;

    /**
     * 文档处理任务（契约 {@code GET /admin/knowledge/jobs}）。
     *
     * <p>只含 {@code DOC_PARSE} 与 {@code DOC_EMBED} 两类。注意库里的
     * {@code EMBEDDING} 同时承载记忆向量化，出口时按载荷细分成
     * {@code DOC_EMBED} / {@code MEMORY_EMBED}，所以此列表会有少量
     * 记忆任务混入——这是数据的真实形状（见 {@code AdminJobService} 注释），
     * 按 {@code jobType=DOC_EMBED} 显式筛选可以排除。
     */
    @GetMapping("/knowledge/jobs")
    public ApiResponse<AdminViews.JobList> knowledgeJobs(
            @RequestParam(required = false) String jobType,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(jobService.listKnowledgeJobs(
                jobType, status, tenantId, userId, from, to, page, size));
    }

    /** 知识库存储统计（契约 {@code GET /admin/knowledge/storage}，**不含正文**）。 */
    @GetMapping("/knowledge/storage")
    public ApiResponse<AdminViews.StoragePage> storage(
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) Long agentId,
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "20") Integer size) {
        return ApiResponse.ok(storageService.list(tenantId, agentId, page, size));
    }
}
