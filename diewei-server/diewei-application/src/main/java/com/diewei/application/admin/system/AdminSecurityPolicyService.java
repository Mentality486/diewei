package com.diewei.application.admin.system;

import com.diewei.application.admin.AdminAudit;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.entity.SystemConfig;
import com.diewei.domain.system.mapper.SystemConfigHistoryMapper;
import com.diewei.domain.system.mapper.SystemConfigMapper;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.mapper.AppUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 安全策略（契约 §29，第 9 批）。
 *
 * <p><b>为什么这个服务不直接读写 {@code SecurityPolicyDto} 的字段名</b>：
 * 契约用的是「驼峰语义名」（{@code loginFailLockThreshold}），库里存的是
 * {@code security.lock_minutes} 这样的点分键名。两者不是简单的大小写差异
 * （{@code loginFailLockThreshold} ↔ {@code security.login_fail_limit}、
 * {@code accessTokenTtlSeconds} ↔ {@code security.access_token_ttl_minutes}
 * 还带单位换算），所以映射必须显式写死在一处（{@link AdminSystemViews}），
 * 读和写共用同一份映射，否则一定会出现「读出来 15、写回去 900」这类分叉。
 *
 * <p><b>九个契约字段里只有四个在 {@code system_config} 已有载体</b>：
 * {@code login_fail_limit} / {@code lock_minutes} / {@code access_token_ttl_minutes}
 * / {@code refresh_token_ttl_days} 是 V3 就初始化好的行（库里另有
 * {@code deletion_grace_days}，但契约这九个字段里没有「注销冷静期天数」，
 * 所以它不进本视图）；另外五个（{@code password_min_length}、
 * {@code password_require_letter_digit}、{@code admin_session_ttl_hours}、
 * {@code admin_ip_whitelist}、{@code sensitive_op_require_confirm}）库里没有行，
 * 而它们的真实取值目前分别硬编码在 {@code Passwords}（密码最小长度）与 JWT 配置里。
 * 本批的做法是：<b>读的时候缺失键给契约默认值、写的时候插入新行</b>，不静默丢弃用户的修改，
 * 也不谎称「已经生效」——这些键真正被业务代码消费要等后续批次把硬编码改成读配置，
 * 这一点写在 {@link AdminSystemViews.SecurityPolicyView} 的注释里，避免被误读成
 * 「写进去了却没生效」的 bug。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminSecurityPolicyService {

    /** 契约默认值：库里缺行时用它，和 V3 初始化数据的取值保持一致。 */
    private static final int DEFAULT_PASSWORD_MIN_LENGTH = 10;
    private static final boolean DEFAULT_PASSWORD_REQUIRE_LETTER_DIGIT = true;
    private static final int DEFAULT_LOGIN_FAIL_LOCK_THRESHOLD = 5;
    private static final int DEFAULT_LOGIN_LOCK_MINUTES = 15;
    private static final int DEFAULT_ACCESS_TOKEN_TTL_SECONDS = 900;
    private static final int DEFAULT_REFRESH_TOKEN_TTL_DAYS = 30;
    private static final int DEFAULT_ADMIN_SESSION_TTL_HOURS = 8;
    private static final boolean DEFAULT_SENSITIVE_OP_REQUIRE_CONFIRM = false;

    private final SystemConfigMapper configMapper;
    private final SystemConfigHistoryMapper historyMapper;
    private final AdminAudit adminAudit;
    private final AppUserMapper userMapper;

    /** 读：{@code GET /admin/security-policy}。 */
    public AdminSystemViews.SecurityPolicyView get() {
        Map<String, String> values = loadValues();

        int passwordMinLength = intOrDefault(
                AdminSystemViews.KEY_PASSWORD_MIN_LENGTH, values, DEFAULT_PASSWORD_MIN_LENGTH);
        boolean passwordRequireLetterDigit = boolOrDefault(
                AdminSystemViews.KEY_PASSWORD_REQUIRE_LETTER_DIGIT, values,
                DEFAULT_PASSWORD_REQUIRE_LETTER_DIGIT);
        int loginFailLockThreshold = intOrDefault(
                AdminSystemViews.KEY_LOGIN_FAIL_LIMIT, values, DEFAULT_LOGIN_FAIL_LOCK_THRESHOLD);
        int loginLockMinutes = intOrDefault(
                AdminSystemViews.KEY_LOCK_MINUTES, values, DEFAULT_LOGIN_LOCK_MINUTES);
        // 库里存的是分钟（access_token_ttl_minutes=30），契约要的是秒（900）。
        // 单位换算集中在这里与 update() 的反向换算成对出现，别在视图上猜。
        // 兜底值要传「秒」而不是「分钟」：minutesToSeconds 的第二个参数是
        // 解析失败时直接返回的秒数，传 900/60=15 会让缺行时返回 15 秒，
        // 令牌 15 秒后过期——一个只有缺行时才暴露的致命默认值。
        int accessTokenTtlSeconds = AdminSystemViews.minutesToSeconds(
                values.get(AdminSystemViews.KEY_ACCESS_TOKEN_TTL_MINUTES),
                DEFAULT_ACCESS_TOKEN_TTL_SECONDS);
        int refreshTokenTtlDays = intOrDefault(
                AdminSystemViews.KEY_REFRESH_TOKEN_TTL_DAYS, values, DEFAULT_REFRESH_TOKEN_TTL_DAYS);
        int adminSessionTtlHours = intOrDefault(
                AdminSystemViews.KEY_ADMIN_SESSION_TTL_HOURS, values, DEFAULT_ADMIN_SESSION_TTL_HOURS);
        List<String> adminIpWhitelist = listOf(values.get(AdminSystemViews.KEY_ADMIN_IP_WHITELIST));
        boolean sensitiveOpRequireConfirm = boolOrDefault(
                AdminSystemViews.KEY_SENSITIVE_OP_REQUIRE_CONFIRM, values,
                DEFAULT_SENSITIVE_OP_REQUIRE_CONFIRM);

        return new AdminSystemViews.SecurityPolicyView(passwordMinLength, passwordRequireLetterDigit,
                loginFailLockThreshold, loginLockMinutes, accessTokenTtlSeconds, refreshTokenTtlDays,
                adminSessionTtlHours, adminIpWhitelist, sensitiveOpRequireConfirm);
    }

    /**
     * 写：{@code PUT /admin/security-policy}（全量覆盖语义）。
     *
     * <p>只处理请求里出现的字段（{@code null} = 不改），因为契约把九个字段
     * 全标成可选——前端只改一项时不该被迫把其余八项也回传一遍。
     * 「全量覆盖」体现在：一次请求里给的项会整体生效，不会出现半套配置。
     *
     * <p>每条实际变化的键都写 {@code system_config_history}（该表 append_only，
     * 只能 insert）。值没变就不写历史，否则翻历史会看到一堆「改了等于没改」。
     */
    @Transactional
    public AdminSystemViews.SecurityPolicyView update(AdminSystemViews.SecurityPolicyCommand command,
                                                      Long adminId) {
        if (command == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "请求体不能为空");
        }
        String reason = AdminConfigService.requireReason(command.reason());

        Map<String, String> values = loadValues();
        Map<String, String> pending = new LinkedHashMap<>();

        if (command.passwordMinLength() != null) {
            int v = command.passwordMinLength();
            if (v < 8 || v > 64) {
                throw invalid(AdminSystemViews.KEY_PASSWORD_MIN_LENGTH, "8~64", v);
            }
            pending.put(AdminSystemViews.KEY_PASSWORD_MIN_LENGTH, String.valueOf(v));
        }
        if (command.passwordRequireLetterDigit() != null) {
            pending.put(AdminSystemViews.KEY_PASSWORD_REQUIRE_LETTER_DIGIT,
                    String.valueOf(command.passwordRequireLetterDigit()));
        }
        if (command.loginFailLockThreshold() != null) {
            int v = command.loginFailLockThreshold();
            if (v < 1 || v > 50) {
                throw invalid(AdminSystemViews.KEY_LOGIN_FAIL_LIMIT, "1~50", v);
            }
            pending.put(AdminSystemViews.KEY_LOGIN_FAIL_LIMIT, String.valueOf(v));
        }
        if (command.loginLockMinutes() != null) {
            int v = command.loginLockMinutes();
            if (v < 1 || v > 1440) {
                throw invalid(AdminSystemViews.KEY_LOCK_MINUTES, "1~1440", v);
            }
            pending.put(AdminSystemViews.KEY_LOCK_MINUTES, String.valueOf(v));
        }
        if (command.accessTokenTtlSeconds() != null) {
            int v = command.accessTokenTtlSeconds();
            if (v < 60 || v > 86_400) {
                throw invalid(AdminSystemViews.KEY_ACCESS_TOKEN_TTL_MINUTES, "60~86400 秒", v);
            }
            // 契约秒 → 库分钟。库这一列的单位是分钟，所以只能按整分钟存：
            // 传 90 秒会落成 1 分钟（读回来是 60 秒）。这里不做四舍五入——
            // 宁可让令牌早一点过期，也不要让管理员以为设了 90 秒却拿到 120 秒。
            pending.put(AdminSystemViews.KEY_ACCESS_TOKEN_TTL_MINUTES,
                    String.valueOf(AdminSystemViews.secondsToMinutesValue(v)));
        }
        if (command.refreshTokenTtlDays() != null) {
            int v = command.refreshTokenTtlDays();
            if (v < 1 || v > 365) {
                throw invalid(AdminSystemViews.KEY_REFRESH_TOKEN_TTL_DAYS, "1~365", v);
            }
            pending.put(AdminSystemViews.KEY_REFRESH_TOKEN_TTL_DAYS, String.valueOf(v));
        }
        if (command.adminSessionTtlHours() != null) {
            int v = command.adminSessionTtlHours();
            if (v < 1 || v > 168) {
                throw invalid(AdminSystemViews.KEY_ADMIN_SESSION_TTL_HOURS, "1~168", v);
            }
            pending.put(AdminSystemViews.KEY_ADMIN_SESSION_TTL_HOURS, String.valueOf(v));
        }
        if (command.adminIpWhitelist() != null) {
            pending.put(AdminSystemViews.KEY_ADMIN_IP_WHITELIST,
                    AdminSystemViews.joinIpWhitelist(command.adminIpWhitelist()));
        }
        if (command.sensitiveOpRequireConfirm() != null) {
            pending.put(AdminSystemViews.KEY_SENSITIVE_OP_REQUIRE_CONFIRM,
                    String.valueOf(command.sensitiveOpRequireConfirm()));
        }

        List<String> changedKeys = new ArrayList<>();
        for (Map.Entry<String, String> entry : pending.entrySet()) {
            String key = entry.getKey();
            String newValue = entry.getValue();
            String oldValue = values.get(key);
            if (newValue.equals(oldValue)) {
                continue;
            }
            writeValue(key, oldValue, newValue, adminId, reason);
            changedKeys.add(key);
        }

        if (changedKeys.isEmpty()) {
            // 一项都没变：不写历史、不写审计。但也不报错——前端「打开就保存」
            // 是常见行为，拿 1001 回怼它没有意义。
            return get();
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("changedKeys", changedKeys);
        // 同时记一份契约字段名：审计是给后台的「操作记录」页看的，
        // 排障的人认 passwordMinLength，不一定认 security.password_min_length。
        List<String> changedFields = new ArrayList<>();
        for (String key : changedKeys) {
            changedFields.add(AdminSystemViews.fieldOfKey(key));
        }
        detail.put("changedFields", changedFields);
        detail.put("changedCount", changedKeys.size());
        // 审计里只记键名不记值：IP 白名单算是「谁被允许进后台」的敏感信息，
        // 但它不算密钥，所以只遮掉值不影响排障（改前改后都能在 history 里查）。
        adminAudit.record(null, adminId, actorNameOf(adminId), "ADMIN_SECURITY_POLICY_UPDATE",
                "system_config", null, AuditLog.RESULT_SUCCESS, reason, detail);

        log.info("安全策略被修改：adminId={} keys={}", adminId, changedKeys);
        return get();
    }

    /** 一次把九个键读回来（缺失的键不在 Map 里，由调用方走默认值）。 */
    private Map<String, String> loadValues() {
        List<SystemConfig> rows = configMapper.listByKeys(AdminSystemViews.SECURITY_KEYS);
        Map<String, String> values = new LinkedHashMap<>();
        if (rows != null) {
            for (SystemConfig row : rows) {
                values.put(row.getConfigKey(), row.getConfigValue());
            }
        }
        return values;
    }

    /**
     * 写一个键：有行就更新、没行就插入，两种情况都补一条历史。
     *
     * <p>{@code editable=false} 的键拒绝修改（返 2008）。安全策略这几项在
     * V3 里都是 editable=true，但库里的行是可以被人改成 false 的，
     * 那时按「不可编辑」处理比静默覆盖更符合这一列存在的意义。
     */
    private void writeValue(String configKey, String oldValue, String newValue,
                            Long adminId, String reason) {
        SystemConfig existing = configMapper.findByKey(configKey);
        if (existing != null && !Boolean.TRUE.equals(existing.getEditable())) {
            throw new BizException(ErrorCode.CONFIG_NOT_EDITABLE,
                    "配置项不可编辑：" + configKey,
                    Map.of("configKey", configKey));
        }
        if (existing == null) {
            SystemConfig created = new SystemConfig();
            created.setConfigKey(configKey);
            created.setConfigValue(newValue);
            created.setValueType(valueTypeOf(configKey));
            created.setGroupName("security");
            created.setDescription(descriptionOf(configKey));
            created.setIsSecret(Boolean.FALSE);
            created.setEditable(Boolean.TRUE);
            configMapper.insert(created);
        } else if (configMapper.updateValue(configKey, newValue) == 0) {
            // updateValue 返回 0 表示这一行在读了之后被删了（deleted_at 被置）。
            // 并发下这是可能的；此时明确报冲突，而不是当成功返回。
            throw new BizException(ErrorCode.CONFLICT,
                    "配置项在本次修改期间被删除，请刷新后重试",
                    Map.of("configKey", configKey));
        }
        historyMapper.append(configKey, oldValue, newValue, adminId, reason, null);
    }

    private static String valueTypeOf(String configKey) {
        return switch (configKey) {
            case AdminSystemViews.KEY_PASSWORD_REQUIRE_LETTER_DIGIT,
                 AdminSystemViews.KEY_SENSITIVE_OP_REQUIRE_CONFIRM -> SystemConfig.TYPE_BOOLEAN;
            case AdminSystemViews.KEY_ADMIN_IP_WHITELIST -> SystemConfig.TYPE_JSON;
            default -> SystemConfig.TYPE_NUMBER;
        };
    }

    private static String descriptionOf(String configKey) {
        return switch (configKey) {
            case AdminSystemViews.KEY_PASSWORD_MIN_LENGTH -> "密码最小长度";
            case AdminSystemViews.KEY_PASSWORD_REQUIRE_LETTER_DIGIT -> "密码是否需要同时包含字母与数字";
            case AdminSystemViews.KEY_ADMIN_SESSION_TTL_HOURS -> "后台管理员会话有效期（小时）";
            case AdminSystemViews.KEY_ADMIN_IP_WHITELIST -> "后台 IP 白名单（JSON 数组，空表示不限制）";
            case AdminSystemViews.KEY_SENSITIVE_OP_REQUIRE_CONFIRM -> "敏感操作是否需要二次确认";
            default -> "安全策略";
        };
    }

    private static BizException invalid(String configKey, String expected, int actual) {
        return new BizException(ErrorCode.CONFIG_VALUE_INVALID,
                "配置值超出允许范围：" + configKey,
                Map.of("configKey", configKey, "expected", expected, "provided", String.valueOf(actual)));
    }

    private static int intOrDefault(String key, Map<String, String> values, int fallback) {
        Integer parsed = AdminSystemViews.parseIntOrNull(values.get(key));
        return parsed == null ? fallback : parsed;
    }

    private static boolean boolOrDefault(String key, Map<String, String> values, boolean fallback) {
        Boolean parsed = AdminSystemViews.parseBooleanOrNull(values.get(key));
        return parsed == null ? fallback : parsed;
    }

    private static List<String> listOf(String raw) {
        return AdminSystemViews.parseIpWhitelist(raw);
    }

    private String actorNameOf(Long adminId) {
        if (adminId == null) {
            return null;
        }
        AppUser admin = userMapper.findById(adminId);
        if (admin == null) {
            return null;
        }
        String displayName = admin.getDisplayName();
        return displayName != null && !displayName.isBlank() ? displayName : admin.getEmail();
    }
}
