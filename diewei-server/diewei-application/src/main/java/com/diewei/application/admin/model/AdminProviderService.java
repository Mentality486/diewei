package com.diewei.application.admin.model;

import com.diewei.application.admin.AdminAudit;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.model.entity.ModelProvider;
import com.diewei.domain.model.mapper.ModelProviderMapper;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.mapper.AppUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 后台「模型供应商」服务（第 9 批）。
 *
 * <p><b>为什么供应商只能改、不能删</b>：{@code model_definition.provider_id} 是指向
 * {@code model_provider} 的外键，删供应商会连带让挂在它下面的模型失去归属。
 * 契约也只给了 {@code GET / POST / PATCH}——停用一个供应商的正确做法是
 * {@code PATCH status=DISABLED}，它的模型自然不可用，历史 {@code model_usage} 也还指得到原供应商。
 * 所以这里刻意不提供删除入口。
 *
 * <p><b>列表为什么不分页</b>：契约 {@code GET /admin/model-providers} 没有
 * {@code page/size} 参数，返回的是 {@code ProviderList}。供应商是运营手工维护的少量数据
 * （现网 3 个），分页反而让前端多一次「翻页才能看到全部」的坑。
 *
 * <p><b>为什么列表要返回 DISABLED 的供应商</b>：如果只列启用的，管理员停用某个供应商后
 * 就再也看不到它、也就不能再改回来——「看不见所以改不了」是后台最常见的自锁形态。
 * 因此列表走 {@code listAll()} 而不是 {@code listEnabled()}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminProviderService {

    private final ModelProviderMapper providerMapper;
    private final AppUserMapper appUserMapper;
    private final AdminAudit adminAudit;

    /** 审计动作码：创建供应商。 */
    private static final String ACTION_CREATE = "admin.provider-create";

    /** 审计动作码：修改供应商。 */
    private static final String ACTION_UPDATE = "admin.provider-update";

    private static final String RESOURCE_TYPE = "model_provider";

    /**
     * 列出全部供应商（含已停用）。
     *
     * @param status  契约状态（{@code ACTIVE/DISABLED}），可空表示不过滤
     * @param keyword 匹配 {@code code} 或 {@code name} 的关键词，可空
     */
    public AdminModelViews.ProviderList list(String status, String keyword) {
        String dbStatus = null;
        if (AdminModelViews.trimToNull(status) != null) {
            dbStatus = AdminModelViews.dbProviderStatus(status);
        }
        String kw = AdminModelViews.trimToNull(keyword);
        List<ModelProvider> rows = (dbStatus == null && kw == null)
                ? providerMapper.listAll()
                : providerMapper.listPage(dbStatus, kw, Integer.MAX_VALUE, 0L);
        return AdminModelViews.ProviderList.of(rows);
    }

    /**
     * 新建供应商。
     *
     * <p>{@code code} 在库里由 {@code ux_model_provider_code} 保证唯一（{@code deleted_at IS NULL} 的部分索引）。
     * 这里先查一遍给出可读的 1006，再靠 {@code DuplicateKeyException} 兜底——
     * 两个管理员同时提交同一个 code 时，先查后插必然双双通过，唯一索引才是真正的裁决者。
     */
    @Transactional
    public AdminModelViews.ProviderView create(AdminModelViews.ProviderUpsertCommand command, Long adminId) {
        if (command == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        String code = AdminModelViews.requireText(command.code(), "code");
        String name = AdminModelViews.requireText(command.name(), "name");
        String baseUrl = AdminModelViews.requireText(command.baseUrl(), "baseUrl");
        // 协议必填：库上 protocol 是 NOT NULL 且没有默认值，不填就是 500
        String protocol = AdminModelViews.dbProtocol(AdminModelViews.requireText(command.protocol(), "protocol"));

        if (providerMapper.findByCode(code) != null) {
            throw new BizException(ErrorCode.CONFLICT, "供应商 code 已存在：" + code,
                    Map.of("field", "code", "code", code));
        }

        ModelProvider entity = new ModelProvider();
        entity.setCode(code);
        entity.setName(name);
        entity.setProtocol(protocol);
        entity.setBaseUrl(baseUrl);
        entity.setApiPath(AdminModelViews.trimToNull(command.apiPath()));
        entity.setAuthType(defaultIfNull(AdminModelViews.dbAuthType(command.authType()), "BEARER"));
        entity.setTimeoutMs(requireRange(command.timeoutMs(), 1_000, 300_000, "timeoutMs", 120_000));
        entity.setMaxRetries(requireRange(command.maxRetries(), 0, 5, "maxRetries", 2));
        entity.setSupportsStream(command.supportsStream() == null ? Boolean.TRUE : command.supportsStream());
        entity.setStatus(defaultIfNull(AdminModelViews.dbProviderStatus(command.status()), ModelProvider.STATUS_ENABLED));
        entity.setSortOrder(command.sortOrder() == null ? 0 : command.sortOrder());

        // 原因先校验（非法就直接 2012/1001，一行都不写库），再落审计
        String reason = AdminModelViews.optionalReason(command.reason());

        try {
            providerMapper.insert(entity);
        } catch (DuplicateKeyException e) {
            // 并发下先查到「不存在」、插入时被唯一索引拦下：这就是契约里的 CONFLICT，不是 500
            throw new BizException(ErrorCode.CONFLICT, "供应商 code 已存在：" + code,
                    Map.of("field", "code", "code", code));
        }

        adminAudit.record(null, adminId, actorName(adminId), ACTION_CREATE, RESOURCE_TYPE, entity.getId(),
                AuditLog.RESULT_SUCCESS, reason, detailOf(entity));
        log.info("管理员新建模型供应商 id={} code={} protocol={} adminId={}", entity.getId(), code, protocol, adminId);
        return AdminModelViews.ProviderView.of(entity);
    }

    /**
     * 局部更新供应商：只覆盖请求里出现的字段。
     *
     * <p>{@code code} 一经创建不可改（契约明写），所以这里直接忽略入参里的 code，
     * 也不因为传了 code 就报错——前端表单常把整行回传，若因此 400 是纯粹的摩擦。
     */
    @Transactional
    public AdminModelViews.ProviderView patch(Long id, AdminModelViews.ProviderUpsertCommand command, Long adminId) {
        if (id == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "供应商 id 不能为空");
        }
        if (command == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        ModelProvider entity = providerMapper.findById(id);
        if (entity == null) {
            throw new BizException(ErrorCode.PROVIDER_NOT_FOUND, "模型供应商不存在：id=" + id,
                    Map.of("id", id));
        }

        Map<String, Object> changes = new LinkedHashMap<>();
        // 原因先校验：非法入参不该走到写库之后才发现
        String reason = AdminModelViews.optionalReason(command.reason());
        String name = AdminModelViews.trimToNull(command.name());
        if (name != null) {
            entity.setName(name);
            changes.put("name", name);
        }
        String protocol = AdminModelViews.dbProtocol(command.protocol());
        if (protocol != null) {
            entity.setProtocol(protocol);
            changes.put("protocol", AdminModelViews.apiProtocol(protocol));
        }
        String baseUrl = AdminModelViews.trimToNull(command.baseUrl());
        if (baseUrl != null) {
            entity.setBaseUrl(baseUrl);
            // 换地址后旧连接是否还通没人知道，审计里记下来，便于把「改完就 401」的工单对应上
            changes.put("baseUrl", baseUrl);
        }
        if (command.apiPath() != null) {
            String apiPath = AdminModelViews.trimToNull(command.apiPath());
            entity.setApiPath(apiPath);
            changes.put("apiPath", apiPath);
        }
        String authType = AdminModelViews.dbAuthType(command.authType());
        if (authType != null) {
            entity.setAuthType(authType);
            changes.put("authType", authType);
        }
        if (command.timeoutMs() != null) {
            Integer timeoutMs = requireRange(command.timeoutMs(), 1_000, 300_000, "timeoutMs", 120_000);
            entity.setTimeoutMs(timeoutMs);
            changes.put("timeoutMs", timeoutMs);
        }
        if (command.maxRetries() != null) {
            Integer maxRetries = requireRange(command.maxRetries(), 0, 5, "maxRetries", 2);
            entity.setMaxRetries(maxRetries);
            changes.put("maxRetries", maxRetries);
        }
        if (command.supportsStream() != null) {
            entity.setSupportsStream(command.supportsStream());
            changes.put("supportsStream", command.supportsStream());
        }
        String status = AdminModelViews.dbProviderStatus(command.status());
        if (status != null) {
            entity.setStatus(status);
            changes.put("status", AdminModelViews.apiProviderStatus(status));
        }
        if (command.sortOrder() != null) {
            entity.setSortOrder(command.sortOrder());
            changes.put("sortOrder", command.sortOrder());
        }
        if (changes.isEmpty()) {
            // 没有任何字段需要改：直接返回现状，不写库、不产出「改了 0 行」的假审计
            return AdminModelViews.ProviderView.of(entity);
        }

        providerMapper.updateById(entity);

        adminAudit.record(null, adminId, actorName(adminId), ACTION_UPDATE, RESOURCE_TYPE, id,
                AuditLog.RESULT_SUCCESS, reason, changes);
        log.info("管理员修改模型供应商 id={} 字段={} adminId={}", id, changes.keySet(), adminId);
        return AdminModelViews.ProviderView.of(entity);
    }

    // =========================================================================
    // 内部
    // =========================================================================

    /** 取管理员展示名写审计；查不到也不影响主流程（审计丢名字好过整单失败）。 */
    private String actorName(Long adminId) {
        if (adminId == null) {
            return null;
        }
        AppUser user = appUserMapper.findById(adminId);
        return AdminModelViews.actorNameOf(user);
    }

    private static Map<String, Object> detailOf(ModelProvider entity) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", entity.getCode());
        detail.put("name", entity.getName());
        detail.put("protocol", AdminModelViews.apiProtocol(entity.getProtocol()));
        detail.put("baseUrl", entity.getBaseUrl());
        detail.put("authType", entity.getAuthType());
        detail.put("status", AdminModelViews.apiProviderStatus(entity.getStatus()));
        return detail;
    }

    /** 数值字段的范围校验：越界给 1001 而不是让数据库 CHECK 约束变成 500。 */
    private static Integer requireRange(Integer value, int min, int max, String field, Integer fallback) {
        if (value == null) {
            return fallback;
        }
        if (value < min || value > max) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    field + " 取值必须在 " + min + "~" + max + " 之间，实际：" + value,
                    Map.of("field", field, "min", min, "max", max));
        }
        return value;
    }

    private static String defaultIfNull(String value, String fallback) {
        return value == null ? fallback : value;
    }
}
