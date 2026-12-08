package com.diewei.application.admin.system;

import com.diewei.application.admin.AdminAudit;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.PageQuery;
import com.diewei.domain.system.entity.AuditLog;
import com.diewei.domain.system.entity.SystemConfig;
import com.diewei.domain.system.entity.SystemConfigHistory;
import com.diewei.domain.system.mapper.SystemConfigHistoryMapper;
import com.diewei.domain.system.mapper.SystemConfigMapper;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.mapper.AppUserMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 系统配置读写（第 9 批，{@code /admin/system-config} 三个端点）。
 *
 * <p><b>写路径的三道闸按「先挡能挡的、再落库」的顺序排</b>：
 * 原因不足（2012）→ 不可编辑（2008）→ 值类型不符（2009）。
 * 顺序不是随意的：原因不足是「请求本身不合格」，与具体配置项无关；
 * 不可编辑与类型不符是「这一项不合格」。先报原因不足，管理员改完原因再提交时
 * 才会看到真正的值错误——反过来会让他改一遍原因、改一遍值，来回两趟。
 *
 * <p><b>每条变更都写 {@code system_config_history}</b>：那张表是 append-only
 * （库上有触发器禁止 UPDATE/DELETE），它存在的唯一目的就是「谁在什么时候
 * 把哪个配置从什么改成了什么」。所以只要有一项真的变了就必须留一行；
 * 值没变的项不写（否则每次全量提交都会堆出一批空变更，把真实变更埋掉）。
 *
 * <p><b>不新增配置项</b>：本端点只改已有键。{@code system_config} 的初始数据由
 * 迁移维护，允许后台凭空插入新键会让「哪些键是有效的」失去唯一定义——
 * 改错一个键名不会有任何报错，只会让配置静默失效。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminConfigService {

    /** 配置键的最大长度，与 {@code system_config.config_key varchar(128)} 一致。 */
    private static final int MAX_KEY_LENGTH = 128;

    /** 变更原因的最短长度，与契约 {@code reason} 的 minLength 一致。 */
    private static final int MIN_REASON_LENGTH = 5;

    /** 变更原因的最长长度，与 {@code system_config_history.change_reason varchar(512)} 一致。 */
    private static final int MAX_REASON_LENGTH = 512;

    private final SystemConfigMapper configMapper;
    private final SystemConfigHistoryMapper historyMapper;
    private final AdminAudit adminAudit;
    private final AppUserMapper userMapper;

    /** 校验 JSON 用；{@code application} 模块已经能用到 Jackson（{@code JsonSupport} 同源）。 */
    private static final ObjectMapper JSON = new ObjectMapper();

    // =========================================================================
    // 读
    // =========================================================================

    /**
     * 配置列表（{@code GET /admin/system-config}）。
     *
     * <p>{@code groupName} 为空表示全部组；非空则精确匹配。
     * {@code is_secret=TRUE} 的值由视图层遮成 {@code ***}（见
     * {@link AdminSystemViews.ConfigItemView#of}），service 不重复判断。
     *
     * <p>不用分页：配置项总量是几十条量级（迁移里 34 条），
     * 前端一次全量拿到再做本地筛选，比给一个「配置分页」的接口更省事。
     * 契约 {@code ConfigList} 也只有一个 {@code items}。
     */
    public AdminSystemViews.ConfigList list(String groupName) {
        String group = trimToNull(groupName);
        List<SystemConfig> rows = configMapper.listAll(group);
        List<AdminSystemViews.ConfigItemView> items = new ArrayList<>();
        if (rows != null) {
            for (SystemConfig row : rows) {
                items.add(AdminSystemViews.ConfigItemView.of(row));
            }
        }
        return new AdminSystemViews.ConfigList(items);
    }

    /**
     * 配置变更历史（{@code GET /admin/system-config/history}）。
     *
     * <p>返回值的 {@code oldValue}/{@code newValue} 对敏感键遮蔽：历史表里存的是
     * 明文（审计要能核出「改成了什么」），但下发时必须按主表的 {@code is_secret}
     * 决定遮不遮——否则历史页会成为绕过配置列表遮蔽读密钥的后门。
     */
    public AdminSystemViews.ConfigHistoryList history(String configKey,
                                                      Instant from,
                                                      Instant to,
                                                      Integer page,
                                                      Integer size) {
        PageQuery pq = PageQuery.of(page, size);
        String key = trimToNull(configKey);
        List<SystemConfigHistory> rows = historyMapper.listPage(key, from, to, pq.size(), pq.offset());
        long total = historyMapper.countPage(key, from, to);

        // 敏感标记一次批量取回，不在循环里逐行查库：一页最多 100 行，
        // 逐行查会把一次请求放大成 101 条 SQL。
        Set<String> secretKeys = secretKeysOf(rows);

        List<AdminSystemViews.ConfigHistoryItemView> items = new ArrayList<>();
        if (rows != null) {
            for (SystemConfigHistory row : rows) {
                items.add(AdminSystemViews.ConfigHistoryItemView.of(
                        row, secretKeys.contains(row.getConfigKey())));
            }
        }
        return AdminSystemViews.ConfigHistoryList.of(items, total, pq.page(), pq.size());
    }

    /**
     * 一页历史里出现的、当前被标记为敏感的配置键集合。
     *
     * <p>用「本页涉及的键」而不是「全表键」去查：只需一条 {@code IN} 查询，
     * 而全表查会把几十个键全部读进来再丢掉大部分。历史表里没有
     * {@code is_secret} 列（append-only，不随主表回填），所以要回主表拿当前标记。
     *
     * <p>已经不存在的键按「非敏感」处理：那条配置项已被删除，它的历史值
     * 不再构成新的泄露面，而遮掉反而让管理员无法核对「当初删掉的是什么」。
     */
    private Set<String> secretKeysOf(List<SystemConfigHistory> rows) {
        if (rows == null || rows.isEmpty()) {
            return Set.of();
        }
        Set<String> keys = new LinkedHashSet<>();
        for (SystemConfigHistory row : rows) {
            String key = trimToNull(row.getConfigKey());
            if (key != null) {
                keys.add(key);
            }
        }
        if (keys.isEmpty()) {
            return Set.of();
        }
        // listByKeys 要求调用方短路空集合（它的 SQL 用 foreach 拼 IN，空集合会拼出非法 SQL）。
        List<SystemConfig> configs = configMapper.listByKeys(keys);
        Set<String> secretKeys = new HashSet<>();
        if (configs != null) {
            for (SystemConfig config : configs) {
                if (Boolean.TRUE.equals(config.getIsSecret())) {
                    secretKeys.add(config.getConfigKey());
                }
            }
        }
        return secretKeys;
    }

    // =========================================================================
    // 写
    // =========================================================================

    /**
     * 批量更新配置（{@code PUT /admin/system-config}）。
     *
     * <p><b>整批要么全成、要么全不成</b>：一次提交里如果前三条写进去了、
     * 第四条的类型不对，前三条已经落库——这不是原子语义，也无法让调用方知道
     * 「哪些成功了」。故整个方法在一个事务里，任何一项不合法都在写库之前抛出。
     *
     * <p>返回值是更新后的<b>全量列表</b>（契约 {@code ConfigList}），
     * 让前端一次拿到最新状态而不必再发一次 GET；敏感项已遮成 {@code ***}。
     *
     * @param items  待改的配置项（键 + 新值）
     * @param reason 变更原因（≥5 字符，进 {@code system_config_history} 与审计）
     * @param adminId 发起操作的管理员 id
     */
    @Transactional
    public AdminSystemViews.ConfigList update(List<AdminSystemViews.ConfigPatchItemView> items,
                                              String reason,
                                              Long adminId) {
        String cleanReason = requireReason(reason);

        if (items == null || items.isEmpty()) {
            throw new BizException(ErrorCode.INVALID_PARAM, "items 不能为空",
                    Map.of("field", "items"));
        }

        // 第一轮：逐项校验（不可编辑、存在性、类型），全部通过后才动库。
        // 先校验后写是这里唯一能保证「要么全成」的做法——PG 的事务回滚虽然也能保证，
        // 但那样会在日志里留下一串被回滚的 UPDATE，排查时容易误判成「写成功了」。
        Map<String, String> pending = new LinkedHashMap<>();
        for (AdminSystemViews.ConfigPatchItemView item : items) {
            if (item == null) {
                continue;
            }
            String key = trimToNull(item.configKey());
            if (key == null) {
                throw new BizException(ErrorCode.INVALID_PARAM, "配置项缺少 configKey",
                        Map.of("field", "configKey"));
            }
            if (key.length() > MAX_KEY_LENGTH) {
                throw new BizException(ErrorCode.INVALID_PARAM,
                        "configKey 超过 " + MAX_KEY_LENGTH + " 个字符",
                        Map.of("configKey", key, "maxLength", MAX_KEY_LENGTH));
            }
            SystemConfig existing = configMapper.findByKey(key);
            if (existing == null) {
                // 不新增键：见类注释。报 1001 而不是 1004，因为这是「入参里有不存在的键」，
                // 不是「你要访问的资源不存在」——后者会让前端以为配置项被删了。
                throw new BizException(ErrorCode.INVALID_PARAM,
                        "未知的配置项：" + key + "（本接口不新增配置键，初始项由迁移维护）",
                        Map.of("configKey", key));
            }
            if (!Boolean.TRUE.equals(existing.getEditable())) {
                throw new BizException(ErrorCode.CONFIG_NOT_EDITABLE,
                        "配置项不可编辑：" + key,
                        Map.of("configKey", key));
            }
            validateValueType(existing, item.configValue());
            pending.put(key, item.configValue());
        }

        // 第二轮：写库 + 留历史。值没变的项不写历史（否则每次全量提交都堆空变更）。
        List<String> changedKeys = new ArrayList<>();
        for (Map.Entry<String, String> entry : pending.entrySet()) {
            String key = entry.getKey();
            String newValue = entry.getValue();
            SystemConfig existing = configMapper.findByKey(key);
            String oldValue = existing == null ? null : existing.getConfigValue();
            if (sameValue(oldValue, newValue)) {
                continue;
            }
            configMapper.updateValue(key, newValue);
            historyMapper.append(key, oldValue, newValue, adminId, cleanReason, null);
            changedKeys.add(key);
        }

        // 审计：一批更新记一条，明细里列出实际变更的键。
        // 一个键一条会把一次操作拆成十几条审计行，反而看不清「这是一次批量变更」。
        if (!changedKeys.isEmpty()) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("changedKeys", changedKeys);
            detail.put("changedCount", changedKeys.size());
            adminAudit.record(null, adminId, actorNameOf(adminId), "ADMIN_CONFIG_UPDATE",
                    "system_config", null, AuditLog.RESULT_SUCCESS,
                    cleanReason, detail);
        } else {
            log.info("配置更新：提交 {} 项但无值变化，未写历史", pending.size());
        }

        return list(null);
    }

    /**
     * 校验值与 {@code value_type} 是否相符，不符抛 2009。
     *
     * <p><b>为什么必须在写入前校验而不能「写进去再说」</b>：{@code config_value}
     * 是 TEXT 列，写什么都能进。而读取方（比如登录失败计数器）会直接
     * {@code Integer.parseInt(config_value)}——一个手滑写进去的 {@code "5次"}
     * 会让那条链路在下一次请求时抛 NumberFormatException，而非在保存时给出提示。
     * 校验点必须落在写入侧，这是唯一能指出「这个值不对」的位置。
     *
     * <p>NUMBER 用 {@code new BigDecimal(...)} 而不是 {@code Integer.parseInt}：
     * 配置里确实存在小数（比如某些比率阈值），按整数校验会把合法值挡掉。
     */
    private static void validateValueType(SystemConfig config, String value) {
        String key = config.getConfigKey();
        String type = config.getValueType() == null
                ? SystemConfig.TYPE_STRING
                : config.getValueType().trim().toUpperCase(Locale.ROOT);
        String raw = value == null ? "" : value;

        switch (type) {
            case SystemConfig.TYPE_NUMBER -> {
                if (raw.isBlank()) {
                    throw invalidValue(key, type, "不能为空", value);
                }
                try {
                    new java.math.BigDecimal(raw.trim());
                } catch (NumberFormatException e) {
                    throw invalidValue(key, type, "必须是数字", value);
                }
            }
            case SystemConfig.TYPE_BOOLEAN -> {
                String v = raw.trim().toLowerCase(Locale.ROOT);
                if (!"true".equals(v) && !"false".equals(v)) {
                    throw invalidValue(key, type, "只能是 true 或 false", value);
                }
            }
            case SystemConfig.TYPE_JSON -> {
                if (raw.isBlank()) {
                    throw invalidValue(key, type, "不能为空", value);
                }
                try {
                    JSON.readTree(raw);
                } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                    throw invalidValue(key, type, "不是合法 JSON：" + e.getOriginalMessage(), value);
                }
            }
            default -> {
                // STRING 型不做内容校验，但仍要挡住 null（config_value 是 NOT NULL）。
                if (value == null) {
                    throw invalidValue(key, type, "不能为 null", null);
                }
            }
        }
    }

    private static BizException invalidValue(String key, String type, String problem, String value) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("configKey", key);
        payload.put("valueType", type);
        payload.put("problem", problem);
        // 不回显原值：配置里可能有密钥类字符串，进错误响应体等于二次泄露。
        payload.put("provided", value == null ? null : "（已省略）");
        return new BizException(ErrorCode.CONFIG_VALUE_INVALID,
                "配置项 " + key + " 的值不合法（" + type + "）：" + problem, payload);
    }

    /** 通知 service 的方法都不该静默接受空原因。 */
    static String requireReason(String reason) {
        String trimmed = trimToNull(reason);
        if (trimmed == null || trimmed.length() < MIN_REASON_LENGTH) {
            throw new BizException(ErrorCode.REASON_REQUIRED,
                    "必须填写变更原因（至少 " + MIN_REASON_LENGTH + " 个字符），它会进配置变更历史与审计日志");
        }
        if (trimmed.length() > MAX_REASON_LENGTH) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "变更原因最多 " + MAX_REASON_LENGTH + " 个字符",
                    Map.of("maxLength", MAX_REASON_LENGTH));
        }
        return trimmed;
    }

    /** 值是否未变（null 与空串视为同一件事：都代表「没值」）。 */
    private static boolean sameValue(String oldValue, String newValue) {
        String a = oldValue == null ? "" : oldValue;
        String b = newValue == null ? "" : newValue;
        return a.equals(b);
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 审计里的操作人显示名：优先昵称，回退邮箱，查不到留空。
     *
     * <p>审计不能因为「取名失败」而失败（那会让一次成功的配置变更没有留痕），
     * 所以这里所有失败路径都返回 null，由 {@code AdminAudit} 决定是否写这一列。
     */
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
